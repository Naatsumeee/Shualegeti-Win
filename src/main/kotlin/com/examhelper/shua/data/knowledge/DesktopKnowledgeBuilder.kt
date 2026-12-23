package com.examhelper.shua.data.knowledge

import com.examhelper.shua.data.db.AppDatabase
import com.examhelper.shua.data.db.KnowledgeBase
import com.examhelper.shua.data.db.LlmProvider
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.ingest.DocumentIngestor
import com.examhelper.shua.data.llm.AiUsageCategory
import com.examhelper.shua.data.llm.AiUsageContext
import com.examhelper.shua.data.llm.LlmClient
import com.examhelper.shua.data.llm.LlmException
import com.examhelper.shua.data.llm.Prompts
import com.examhelper.shua.data.llm.ReasoningEffort
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.ocr.OnnxRapidOcrEngine
import com.examhelper.shua.data.ocr.OcrProvider
import com.examhelper.shua.data.parse.ChunkPlanner
import com.examhelper.shua.data.repo.KnowledgeRepository
import com.examhelper.shua.data.settings.SettingsStore
import com.examhelper.shua.data.storage.AppStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

data class KnowledgeBuildProgress(
    val kbId: Long,
    val status: String,
    val done: Int,
    val total: Int,
    val message: String
)

@Serializable
private data class KnowledgeBuildCheckpoint(
    val doneBatchKeys: List<String> = emptyList(),
    val chapterRootIds: Map<String, Long> = emptyMap()
)

/**
 * 桌面端知识库提炼器：
 * - 支持源题库与本地文档两种构建入口；
 * - 多批并发、逐批落盘断点，取消或重启后可从已完成批次继续；
 * - 通过 [progress] 暴露实时进度，不依赖 Android WorkManager / Context。
 */
class DesktopKnowledgeBuilder(
    private val db: AppDatabase,
    private val knowledgeRepo: KnowledgeRepository,
    private val llmClient: LlmClient,
    private val settings: SettingsStore,
    private val storage: AppStorage,
    private val ocrProviderFactory: () -> OcrProvider = { OnnxRapidOcrEngine() }
) : Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val canceledIds = ConcurrentHashMap.newKeySet<Long>()
    private val writeLock = Mutex()
    private val closed = AtomicBoolean(false)

    private val _progress = MutableStateFlow<Map<Long, KnowledgeBuildProgress>>(emptyMap())
    val progress: StateFlow<Map<Long, KnowledgeBuildProgress>> = _progress.asStateFlow()

    /**
     * 启动或继续一次知识库提炼。
     * `rebuild = false` 时自动读取断点；文件来源在首次提炼后会缓存文本供继续使用。
     */
    fun start(
        kbId: Long,
        sourceFile: File? = null,
        rawText: String? = null,
        rebuild: Boolean = false,
        concurrency: Int? = null
    ): Boolean {
        if (closed.get() || kbId <= 0L) return false
        if (activeJobs.containsKey(kbId)) return false
        canceledIds.remove(kbId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            buildInternal(kbId, sourceFile, rawText, rebuild, concurrency)
        }
        if (activeJobs.putIfAbsent(kbId, job) != null) {
            job.cancel()
            return false
        }
        job.invokeOnCompletion { activeJobs.remove(kbId, job) }
        job.start()
        return true
    }

    fun cancel(kbId: Long) {
        if (closed.get()) return
        canceledIds += kbId
        activeJobs[kbId]?.cancel()
        scope.launch {
            val dao = db.knowledgeDao()
            val cur = dao.getBase(kbId) ?: return@launch
            if (cur.status != "BUILDING") return@launch
            val cp = loadCheckpoint(checkpointFile(kbId))
            val done = maxOf(cur.buildProgress, cp.doneBatchKeys.size)
            val next = cur.copy(
                status = "CANCELED",
                buildProgress = done,
                buildMessage = if (cur.buildTotal > 0) "已停止（已完成 $done/${cur.buildTotal}，可随时继续）" else "已停止提炼",
                updatedAt = System.currentTimeMillis()
            )
            runCatching { dao.updateBase(next) }
            publish(next)
        }
    }

    fun isRunning(kbId: Long): Boolean = activeJobs[kbId]?.isActive == true

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        activeJobs.values.forEach { it.cancel() }
        scope.cancel()
    }

    private suspend fun buildInternal(
        kbId: Long,
        sourceFile: File?,
        rawText: String?,
        rebuild: Boolean,
        concurrency: Int?
    ) {
        val dao = db.knowledgeDao()
        val kb = dao.getBase(kbId) ?: run {
            publishState(kbId, "FAILED", 0, 0, "知识库不存在")
            return
        }
        val cpFile = checkpointFile(kbId)
        try {
            if (!rebuild && kb.status == "READY" && dao.countNodes(kbId) > 0 && !cpFile.isFile) {
                error("知识库已就绪；如需重新提炼，请选择重建")
            }
            val provider = selectProvider()
                ?: error("尚未配置可用大模型，请到设置页添加并启用模型")

            if (rebuild) {
                knowledgeRepo.clearContentForRebuild(kbId)
                cpFile.delete()
                if (rawText != null || sourceFile != null) {
                    sourceCacheFile(kbId).delete()
                }
            }

            val styleInstruction = KnowledgeStyles.buildStyleInstruction(kb.styleKey, kb.customStylePrompt)
            val taskId = "kb_${kbId}_${UUID.randomUUID()}"
            val effectiveConcurrency = (concurrency ?: settings.settings.value.parseConcurrency).coerceIn(1, 8)

            if (kb.sourceBankId != null) {
                buildFromBank(kb, provider, styleInstruction, effectiveConcurrency, taskId, cpFile)
            } else {
                buildFromDocument(
                    kb = kb,
                    provider = provider,
                    styleInstruction = styleInstruction,
                    concurrency = effectiveConcurrency,
                    taskId = taskId,
                    cpFile = cpFile,
                    sourceFile = sourceFile,
                    rawText = rawText,
                    rebuild = rebuild
                )
            }

            ensureNotCanceled(kbId)

            val allNodes = dao.nodesOf(kbId)
            if (allNodes.size in 4..140) {
                val cur = dao.getBase(kbId) ?: kb
                val total = cur.buildTotal.coerceAtLeast(1)
                updateProgress(kbId, total, total, "正在建立知识点关联网络…")
                runCatching { extractCrossLinks(kbId, provider, taskId) }
            }

            cpFile.delete()
            val finalNodes = dao.nodesOf(kbId)
            val finalKb = dao.getBase(kbId) ?: kb
            if (finalKb.status != "CANCELED") {
                val total = finalKb.buildTotal.coerceAtLeast(1)
                val ready = finalKb.copy(
                    status = "READY",
                    nodeCount = finalNodes.size,
                    buildProgress = total,
                    buildTotal = total,
                    buildMessage = "提炼完成：${finalNodes.size} 个知识点",
                    updatedAt = System.currentTimeMillis()
                )
                dao.updateBase(ready)
                publish(ready)
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                runCatching {
                    val cp = loadCheckpoint(cpFile)
                    dao.getBase(kbId)?.let { cur ->
                        val done = maxOf(cur.buildProgress, cp.doneBatchKeys.size)
                        val next = cur.copy(
                            status = "CANCELED",
                            buildProgress = done,
                            buildMessage = if (cur.buildTotal > 0) "已停止（已完成 $done/${cur.buildTotal}，可随时继续）" else "已停止提炼",
                            updatedAt = System.currentTimeMillis()
                        )
                        dao.updateBase(next)
                        publish(next)
                    }
                }
            }
            throw e
        } catch (e: Exception) {
            if (!closed.get()) {
                withContext(NonCancellable) {
                    runCatching {
                        val cur = dao.getBase(kbId) ?: return@runCatching
                        if (cur.status != "CANCELED") {
                            val next = cur.copy(
                                status = "FAILED",
                                buildMessage = (e.message ?: e.javaClass.simpleName).take(180),
                                updatedAt = System.currentTimeMillis()
                            )
                            dao.updateBase(next)
                            publish(next)
                        }
                    }
                }
            }
        }
    }

    private suspend fun buildFromBank(
        kb: KnowledgeBase,
        provider: LlmProvider,
        styleInstruction: String,
        concurrency: Int,
        taskId: String,
        cpFile: File
    ) {
        val bankId = kb.sourceBankId ?: return
        val questions = db.questionDao().getByBank(bankId)
        if (questions.isEmpty()) error("源题库暂无题目，无法建立知识库")

        val chapterGroups = linkedMapOf<String, MutableList<Question>>()
        questions.forEach { q ->
            val chapter = q.chapter?.trim()?.takeIf { it.isNotEmpty() } ?: "综合考点"
            chapterGroups.getOrPut(chapter) { mutableListOf() }.add(q)
        }

        data class BankBatch(val key: String, val chapter: String, val items: List<Question>)

        val batches = mutableListOf<BankBatch>()
        chapterGroups.entries.forEachIndexed { chapterIndex, (chapter, list) ->
            list.chunked(30).forEachIndexed { idx, sub ->
                batches += BankBatch(key = "b_${chapterIndex}_$idx", chapter = chapter, items = sub)
            }
        }

        val total = batches.size
        val nodeCap = recommendedNodeCap(total)
        val checkpoint = loadCheckpoint(cpFile)
        val doneKeys = checkpoint.doneBatchKeys.toMutableSet()
        val chapterRootIds = checkpoint.chapterRootIds.toMutableMap()
        val pending = batches.filter { it.key !in doneKeys }

        var done = doneKeys.size
        val successBatches = AtomicInteger(doneKeys.size)
        val lastError = AtomicReference<Throwable?>(null)
        updateProgress(kb.id, done, total, "正在并发提炼 $done/$total 批（$concurrency 路）…")
        if (pending.isEmpty()) return

        suspend fun processOne(batch: BankBatch) {
            ensureNotCanceled(kb.id)
            val prompt = buildBankBatchPrompt(kb.name, batch.chapter, batch.items, styleInstruction, nodeCap)
            val parsed = callWithRetry(provider, prompt, taskId, kb.id)
            ensureNotCanceled(kb.id)
            writeLock.withLock {
                ensureNotCanceled(kb.id)
                val existingRootId = chapterRootIds[batch.chapter]
                val targetParentId = if (existingRootId != null) {
                    existingRootId
                } else if ((chapterGroups[batch.chapter]?.size ?: 0) > 30) {
                    val rootBatch = KnowledgeJsonParser.ParsedKnowledgeBatch(
                        nodes = listOf(
                            KnowledgeJsonParser.NodeDraft(
                                tempId = "ch_${batch.chapter.hashCode()}",
                                parentTempId = null,
                                title = batch.chapter,
                                summary = "${batch.chapter}核心知识点汇总",
                                contentMarkdown = "本章节由源题库「${batch.chapter}」共 ${chapterGroups[batch.chapter]?.size ?: 0} 道题目提炼汇总。",
                                keywords = emptyList(),
                                sourceQuestionIds = emptyList()
                            )
                        ),
                        links = emptyList()
                    )
                    val inserted = knowledgeRepo.insertBatch(kb.id, null, rootBatch)
                    val rid = inserted.values.firstOrNull()
                    if (rid != null) {
                        chapterRootIds[batch.chapter] = rid
                        saveCheckpoint(
                            cpFile,
                            KnowledgeBuildCheckpoint(doneKeys.toList(), chapterRootIds.toMap())
                        )
                    }
                    rid
                } else {
                    null
                }

                knowledgeRepo.insertBatch(kb.id, targetParentId, parsed)
                doneKeys += batch.key
                successBatches.incrementAndGet()
                done = doneKeys.size
                saveCheckpoint(
                    cpFile,
                    KnowledgeBuildCheckpoint(doneKeys.toList(), chapterRootIds.toMap())
                )
                updateProgress(kb.id, done, total, "已完成 $done/$total 批（$concurrency 路并发）…")
            }
        }

        val toRunParallel = if (pending.size <= 1 || concurrency <= 1) {
            pending
        } else {
            runCatching { processOne(pending.first()) }.onFailure {
                if (it is CancellationException) throw it
                lastError.compareAndSet(null, it)
            }
            pending.drop(1)
        }

        if (toRunParallel.isNotEmpty()) {
            val sem = Semaphore(concurrency)
            coroutineScope {
                toRunParallel.map { batch ->
                    launch {
                        sem.withPermit {
                            runCatching { processOne(batch) }.onFailure {
                                if (it is CancellationException) throw it
                                lastError.compareAndSet(null, it)
                            }
                        }
                    }
                }.forEach { it.join() }
            }
        }

        if (successBatches.get() == 0) {
            error(lastError.get()?.message ?: "所有批次均提炼失败，请检查模型配置或网络")
        }
    }

    private suspend fun buildFromDocument(
        kb: KnowledgeBase,
        provider: LlmProvider,
        styleInstruction: String,
        concurrency: Int,
        taskId: String,
        cpFile: File,
        sourceFile: File?,
        rawText: String?,
        rebuild: Boolean
    ) {
        val cacheFile = sourceCacheFile(kb.id)

        suspend fun ingestSource(file: File): String {
            if (!file.isFile) error("无法读取源文档：${file.path}")
            updateProgress(kb.id, 0, 0, "正在识别/读取文档文本…")
            val ingestor = DocumentIngestor(ocrProviderFactory())
            return ingestor.ingest(file) { p ->
                updateProgress(kb.id, p.current.coerceAtLeast(0), p.total.coerceAtLeast(0), p.message)
            }
        }

        val text = when {
            rawText != null -> rawText.also {
                if (it.isNotBlank()) runCatching { cacheFile.writeText(it, Charsets.UTF_8) }
            }
            sourceFile != null && (rebuild || !cacheFile.isFile) -> ingestSource(sourceFile).also {
                if (it.isNotBlank()) runCatching { cacheFile.writeText(it, Charsets.UTF_8) }
            }
            cacheFile.isFile -> cacheFile.readText(Charsets.UTF_8)
            sourceFile != null -> ingestSource(sourceFile).also {
                if (it.isNotBlank()) runCatching { cacheFile.writeText(it, Charsets.UTF_8) }
            }
            else -> error("缺少源文档内容，请重新选择文件")
        }

        if (text.isBlank()) error("文档未提取到有效文字内容")
        val chunks = ChunkPlanner.plan(text, 4800, overlapLines = 6)
        if (chunks.isEmpty()) error("文档分块为空")

        val total = chunks.size
        val nodeCap = recommendedNodeCap(total)
        val checkpoint = loadCheckpoint(cpFile)
        val doneKeys = checkpoint.doneBatchKeys.toMutableSet()
        val pending = chunks.mapIndexed { idx, chunk -> "d_$idx" to chunk }
            .filter { it.first !in doneKeys }

        var done = doneKeys.size
        val successChunks = AtomicInteger(doneKeys.size)
        val lastError = AtomicReference<Throwable?>(null)
        updateProgress(kb.id, done, total, "正在并发提炼 $done/$total 段（$concurrency 路）…")
        if (pending.isEmpty()) return

        suspend fun processChunk(key: String, chunk: ChunkPlanner.Chunk) {
            ensureNotCanceled(kb.id)
            val prompt = buildDocChunkPrompt(
                kb.name,
                chunk.index + 1,
                total,
                chunk.section,
                chunk.text,
                styleInstruction,
                nodeCap
            )
            val parsed = callWithRetry(provider, prompt, taskId, kb.id)
            ensureNotCanceled(kb.id)
            writeLock.withLock {
                ensureNotCanceled(kb.id)
                knowledgeRepo.insertBatch(kb.id, null, parsed)
                doneKeys += key
                successChunks.incrementAndGet()
                done = doneKeys.size
                saveCheckpoint(cpFile, KnowledgeBuildCheckpoint(doneKeys.toList()))
                updateProgress(kb.id, done, total, "已完成 $done/$total 段（$concurrency 路并发）…")
            }
        }

        val toRunParallel = if (pending.size <= 1 || concurrency <= 1) {
            pending
        } else {
            val first = pending.first()
            runCatching { processChunk(first.first, first.second) }.onFailure {
                if (it is CancellationException) throw it
                lastError.compareAndSet(null, it)
            }
            pending.drop(1)
        }

        if (toRunParallel.isNotEmpty()) {
            val sem = Semaphore(concurrency)
            coroutineScope {
                toRunParallel.map { (key, chunk) ->
                    launch {
                        sem.withPermit {
                            runCatching { processChunk(key, chunk) }.onFailure {
                                if (it is CancellationException) throw it
                                lastError.compareAndSet(null, it)
                            }
                        }
                    }
                }.forEach { it.join() }
            }
        }

        if (successChunks.get() == 0) {
            error(lastError.get()?.message ?: "文档知识提炼全部失败")
        }
    }

    private suspend fun ensureNotCanceled(kbId: Long) {
        currentCoroutineContext().ensureActive()
        if (kbId in canceledIds) throw CancellationException("User canceled")
        val status = db.knowledgeDao().getBase(kbId)?.status
        if (status == "CANCELED") throw CancellationException("User canceled")
    }

    private suspend fun extractCrossLinks(kbId: Long, provider: LlmProvider, taskId: String) {
        val nodes = db.knowledgeDao().nodesOf(kbId)
        if (nodes.size < 4) return
        val catalog = nodes.take(120).joinToString("\n") { n ->
            val summary = n.summary?.take(45).orEmpty()
            "${n.id} | ${n.title} | $summary"
        }
        val res = llmClient.chatWithUsage(
            provider = provider,
            systemPrompt = Prompts.KNOWLEDGE_CROSS_LINK_DEFAULT,
            userPrompt = "以下是知识库节点列表（id | 标题 | 摘要）：\n$catalog",
            jsonMode = true,
            maxTokens = 2048,
            reasoningEffort = ReasoningEffort.NONE,
            usageContext = AiUsageContext(AiUsageCategory.KNOWLEDGE_BUILD, taskId)
        )
        val validIds = nodes.map { it.id }.toSet()
        val drafts = KnowledgeJsonParser.parseCrossLinks(res.content, validIds)
        knowledgeRepo.replaceCrossLinks(kbId, drafts)
    }

    private suspend fun callWithRetry(
        provider: LlmProvider,
        userPrompt: String,
        taskId: String,
        kbId: Long
    ): KnowledgeJsonParser.ParsedKnowledgeBatch {
        val delays = longArrayOf(0L, 1200L, 2600L)
        var lastErr: Throwable? = null
        for (wait in delays) {
            if (wait > 0L) delay(wait)
            ensureNotCanceled(kbId)
            try {
                val res = llmClient.chatWithUsage(
                    provider = provider,
                    systemPrompt = Prompts.KNOWLEDGE_BUILD_DEFAULT,
                    userPrompt = userPrompt,
                    jsonMode = true,
                    maxTokens = 4096,
                    reasoningEffort = ReasoningEffort.NONE,
                    usageContext = AiUsageContext(AiUsageCategory.KNOWLEDGE_BUILD, taskId)
                )
                return KnowledgeJsonParser.parseBatch(res.content)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = e
                if (e is LlmException) {
                    val code = e.httpCode
                    val message = e.message.orEmpty()
                    if ((code != null && code in NON_RETRYABLE_HTTP) ||
                        listOf("400", "401", "403", "404").any { message.contains("HTTP $it") }
                    ) {
                        break
                    }
                }
            }
        }
        throw lastErr ?: IllegalStateException("知识库提炼请求失败")
    }

    private suspend fun selectProvider(): LlmProvider? {
        val dao = db.providerDao()
        return dao.getPrimary()?.takeIf { it.enabled } ?: dao.observeEnabled().first().firstOrNull()
    }

    private suspend fun updateProgress(kbId: Long, done: Int, total: Int, message: String) {
        if (kbId in canceledIds) return
        val dao = db.knowledgeDao()
        val cur = dao.getBase(kbId) ?: return
        if (cur.status == "CANCELED") return
        val next = cur.copy(
            status = "BUILDING",
            buildProgress = done,
            buildTotal = total,
            buildMessage = message,
            updatedAt = System.currentTimeMillis()
        )
        dao.updateBase(next)
        publish(next)
    }

    private fun publishState(kbId: Long, status: String, done: Int, total: Int, message: String) {
        _progress.update { current ->
            current + (kbId to KnowledgeBuildProgress(kbId, status, done, total, message))
        }
    }

    private fun publish(kb: KnowledgeBase) {
        publishState(
            kbId = kb.id,
            status = kb.status,
            done = kb.buildProgress,
            total = kb.buildTotal,
            message = kb.buildMessage.orEmpty()
        )
    }

    private fun checkpointFile(kbId: Long): File = File(storage.importsDir, "kb_build_$kbId.checkpoint.json")

    private fun sourceCacheFile(kbId: Long): File = File(storage.importsDir, "kb_source_$kbId.txt")

    private fun loadCheckpoint(file: File): KnowledgeBuildCheckpoint =
        runCatching {
            if (!file.isFile) KnowledgeBuildCheckpoint()
            else JsonCodec.json.decodeFromString<KnowledgeBuildCheckpoint>(file.readText(Charsets.UTF_8))
        }.getOrDefault(KnowledgeBuildCheckpoint())

    private fun saveCheckpoint(file: File, checkpoint: KnowledgeBuildCheckpoint) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(JsonCodec.json.encodeToString(checkpoint), Charsets.UTF_8)
        }
    }

    internal fun buildBankBatchPrompt(
        kbName: String,
        chapter: String,
        items: List<Question>,
        styleInstruction: String,
        nodeCap: Int
    ): String {
        val sb = StringBuilder()
        sb.appendLine("知识库名称：$kbName")
        sb.appendLine("节点规模控制：本批请高度合并同类考点，输出总节点数控制在 2~$nodeCap 个（宁精勿碎）。")
        sb.appendLine(styleInstruction)
        sb.appendLine()
        sb.appendLine("当前章节：$chapter")
        sb.appendLine("请基于以下题目提炼本章节的结构化知识点：")
        items.forEach { q ->
            sb.appendLine("- 题目ID=${q.id} [${q.type.name}${q.subtype?.let { "/$it" } ?: ""}]")
            if (!q.sharedStem.isNullOrBlank()) sb.appendLine("  共用材料：${q.sharedStem.take(180)}")
            sb.appendLine("  题干：${q.stem}")
            val opts = JsonCodec.decodeOptions(q.optionsJson)
            if (opts.isNotEmpty()) {
                sb.appendLine("  选项：${opts.joinToString(" | ") { "${it.key}.${it.text}" }}")
            }
            if (!q.answer.isNullOrBlank()) sb.appendLine("  答案：${q.answer}")
            if (!q.analysis.isNullOrBlank()) sb.appendLine("  原解析：${q.analysis.take(200)}")
        }
        return sb.toString()
    }

    internal fun buildDocChunkPrompt(
        kbName: String,
        chunkIndex: Int,
        totalChunks: Int,
        section: String?,
        chunkText: String,
        styleInstruction: String,
        nodeCap: Int
    ): String = buildString {
        appendLine("知识库名称：$kbName")
        appendLine("节点规模控制：本段请高度浓缩合并，输出总节点数控制在 2~$nodeCap 个（宁精勿碎）。")
        appendLine(styleInstruction)
        appendLine()
        appendLine("当前分段：第 $chunkIndex/$totalChunks 段")
        if (!section.isNullOrBlank()) appendLine("所属章节上下文：$section")
        appendLine("请把以下学习资料提炼为树状知识点并标出概念关联边：")
        appendLine(chunkText)
    }

    companion object {
        private val NON_RETRYABLE_HTTP = setOf(400, 401, 403, 404)

        /** 根据总批数估算每批建议生成的合并节点上限，从源头控制大规模题库的图谱密度。 */
        internal fun recommendedNodeCap(totalBatches: Int): Int = when {
            totalBatches >= 18 -> 3
            totalBatches >= 10 -> 4
            totalBatches >= 5 -> 5
            else -> 7
        }
    }
}
