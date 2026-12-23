package com.examhelper.shua.data.knowledge

import com.examhelper.shua.data.db.AiPracticeQuestion
import com.examhelper.shua.data.db.AiPracticeSession
import com.examhelper.shua.data.db.AppDatabase
import com.examhelper.shua.data.db.KnowledgeNode
import com.examhelper.shua.data.db.LlmProvider
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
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
import com.examhelper.shua.data.repo.BankRepository
import com.examhelper.shua.data.repo.KnowledgeRepository
import com.examhelper.shua.data.storage.AppStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import java.io.Closeable
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * 桌面端 AI 定制出题运行器：
 * - 从知识库子树或本地文档按 1-200 题分批并发命题；
 * - 立即创建独立 QuestionBank，逐批增量落库并实时更新会话进度；
 * - 支持取消并清理空题库，保留已生成题目。
 */
class DesktopAiPracticeRunner(
    private val db: AppDatabase,
    private val bankRepo: BankRepository,
    private val knowledgeRepo: KnowledgeRepository,
    private val llmClient: LlmClient,
    private val storage: AppStorage,
    private val ocrProviderFactory: () -> OcrProvider = { OnnxRapidOcrEngine() }
) : Closeable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val canceledSessions = ConcurrentHashMap.newKeySet<String>()
    private val closed = AtomicBoolean(false)

    fun start(
        sessionId: String,
        sourceFile: File? = null,
        docText: String? = null
    ): Boolean {
        if (closed.get() || sessionId.isBlank()) return false
        if (activeJobs.containsKey(sessionId)) return false
        canceledSessions.remove(sessionId)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runSession(sessionId, sourceFile, docText)
        }
        if (activeJobs.putIfAbsent(sessionId, job) != null) {
            job.cancel()
            return false
        }
        job.invokeOnCompletion { activeJobs.remove(sessionId, job) }
        job.start()
        return true
    }

    fun cancel(sessionId: String) {
        if (closed.get()) return
        canceledSessions += sessionId
        activeJobs[sessionId]?.cancel()
        scope.launch {
            val dao = db.aiPracticeDao()
            val questionDao = db.questionDao()
            val cur = dao.getSession(sessionId) ?: return@launch
            if (cur.status != "GENERATING") return@launch
            val bankId = cur.savedBankId
            val kept = bankId?.let { runCatching { questionDao.countByBank(it) }.getOrDefault(0) } ?: 0
            if (bankId != null && kept == 0) runCatching { bankRepo.deleteBank(bankId) }
            runCatching {
                dao.upsertSession(
                    cur.copy(
                        status = "CANCELED",
                        savedBankId = if (kept > 0) bankId else null,
                        totalCount = kept,
                        generatedCount = kept,
                        progressMessage = if (kept > 0) "已停止，保留已生成的 $kept 题" else "已取消生成"
                    )
                )
            }
        }
    }

    fun isRunning(sessionId: String): Boolean = activeJobs[sessionId]?.isActive == true

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        activeJobs.values.forEach { it.cancel() }
        scope.cancel()
    }

    private suspend fun runSession(
        sessionId: String,
        sourceFile: File?,
        docText: String?
    ) {
        val dao = db.aiPracticeDao()
        val bankDao = db.bankDao()
        val questionDao = db.questionDao()
        val session = dao.getSession(sessionId) ?: return
        var targetBankId: Long? = session.savedBankId

        suspend fun updateProgress(
            msg: String,
            generated: Int,
            doneBatches: Int,
            totalBatches: Int,
            kbId: Long? = null,
            kbName: String? = null,
            savedBankId: Long? = null
        ) {
            if (sessionId in canceledSessions) return
            val cur = dao.getSession(sessionId) ?: return
            if (cur.status == "CANCELED") return
            dao.upsertSession(
                cur.copy(
                    kbId = kbId ?: cur.kbId,
                    kbName = kbName ?: cur.kbName,
                    savedBankId = savedBankId ?: cur.savedBankId,
                    progressMessage = msg,
                    generatedCount = generated,
                    batchDone = doneBatches,
                    batchTotal = totalBatches
                )
            )
        }

        try {
            val provider = selectProvider()
                ?: return fail(sessionId, "尚未配置可用大模型，请到设置页添加并启用模型")
            val config = runCatching {
                JsonCodec.json.decodeFromString<AiPracticeConfig>(session.configJson)
            }.getOrDefault(AiPracticeConfig())

            val totalWanted = config.count.coerceIn(MIN_COUNT, MAX_COUNT)
            val batches = (totalWanted + BATCH_SIZE - 1) / BATCH_SIZE
            val taskId = "prac_${sessionId}_${UUID.randomUUID()}"
            var workingKbId = config.kbId ?: session.kbId
            var categoryName = session.kbName.ifBlank { "AI 定制出题" }
            var workingNodes: List<KnowledgeNode> = emptyList()
            var tempDocText: String? = null

            updateProgress("正在整理知识范围…", 0, 0, batches)

            if (config.sourceKind.equals("DOC", ignoreCase = true)) {
                val cacheFile = docCacheFile(sessionId)
                val extracted = when {
                    docText != null -> docText.also {
                        if (it.isNotBlank()) runCatching { cacheFile.writeText(it, Charsets.UTF_8) }
                    }
                    sourceFile != null -> {
                        if (!sourceFile.isFile) return fail(sessionId, "无法读取上传文档：${sourceFile.path}")
                        updateProgress("正在识别/读取文档文本…", 0, 0, batches)
                        val ingestor = DocumentIngestor(ocrProviderFactory())
                        ingestor.ingest(sourceFile) { p ->
                            try {
                                updateProgress(p.message, 0, 0, batches)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }.also {
                            if (it.isNotBlank()) runCatching { cacheFile.writeText(it, Charsets.UTF_8) }
                        }
                    }
                    cacheFile.isFile -> cacheFile.readText(Charsets.UTF_8)
                    else -> return fail(sessionId, "缺少上传文档来源，请重新选择文件")
                }
                if (extracted.isBlank()) return fail(sessionId, "文档未提取到有效文字")

                val docTitle = config.docFileName
                    ?.substringBeforeLast('.')
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: sourceFile?.nameWithoutExtension?.takeIf { it.isNotBlank() }
                    ?: "上传文档"
                categoryName = docTitle

                if (config.saveDocAsKb) {
                    updateProgress("正在从文档沉淀知识库节点…", 0, 0, batches)
                    val kbId = knowledgeRepo.createBuildingBase(
                        name = docTitle,
                        description = "出题时自动沉淀的知识库",
                        sourceBankId = null,
                        sourceFileName = config.docFileName ?: sourceFile?.name,
                        styleKey = config.styleKey,
                        customStylePrompt = config.customStylePrompt
                    )
                    File(storage.importsDir, "kb_source_$kbId.txt").apply {
                        parentFile?.mkdirs()
                        writeText(extracted, Charsets.UTF_8)
                    }
                    val chunks = ChunkPlanner.plan(extracted, 4200, overlapLines = 4).take(4)
                    if (chunks.isEmpty()) return fail(sessionId, "文档分块为空")
                    val styleInstruction = KnowledgeStyles.buildStyleInstruction(config.styleKey, config.customStylePrompt)
                    chunks.forEachIndexed { idx, chunk ->
                        ensureNotCanceled(sessionId)
                        updateProgress(
                            "正在沉淀知识库节点（${idx + 1}/${chunks.size} 段）…",
                            0,
                            0,
                            batches
                        )
                        val prompt = "知识库名称：$docTitle\n$styleInstruction\n\n当前分段：第 ${idx + 1}/${chunks.size} 段\n${chunk.text}"
                        val res = llmClient.chatWithUsage(
                            provider = provider,
                            systemPrompt = Prompts.KNOWLEDGE_BUILD_DEFAULT,
                            userPrompt = prompt,
                            jsonMode = true,
                            maxTokens = 4096,
                            reasoningEffort = ReasoningEffort.NONE,
                            usageContext = AiUsageContext(AiUsageCategory.KNOWLEDGE_BUILD, taskId)
                        )
                        val parsed = KnowledgeJsonParser.parseBatch(res.content)
                        knowledgeRepo.insertBatch(kbId, null, parsed)
                    }
                    val createdNodes = knowledgeRepo.nodesOf(kbId)
                    knowledgeRepo.getBase(kbId)?.let { base ->
                        knowledgeRepo.updateBaseMeta(
                            base.copy(
                                status = "READY",
                                nodeCount = createdNodes.size,
                                buildProgress = 1,
                                buildTotal = 1,
                                buildMessage = "已同步建库（${createdNodes.size} 节点）"
                            )
                        )
                    }
                    workingKbId = kbId
                    workingNodes = createdNodes
                } else {
                    tempDocText = extracted
                }
            } else {
                val kbId = workingKbId ?: return fail(sessionId, "缺少知识库来源，请重新选择知识库")
                val base = knowledgeRepo.getBase(kbId) ?: return fail(sessionId, "关联知识库不存在")
                categoryName = base.name
                val allNodes = knowledgeRepo.nodesOf(kbId)
                if (allNodes.isEmpty()) return fail(sessionId, "知识库暂无可用知识点")
                workingNodes = if (config.selectedNodeIds.isEmpty()) {
                    allNodes
                } else {
                    val expanded = KnowledgeRepository.collectSubtreeIds(allNodes, config.selectedNodeIds.toSet())
                    allNodes.filter { it.id in expanded }.ifEmpty { allNodes }
                }
            }

            val types = config.types.mapNotNull { runCatching { QuestionType.valueOf(it) }.getOrNull() }
                .ifEmpty { listOf(QuestionType.SINGLE, QuestionType.MULTIPLE, QuestionType.JUDGE) }
            val difficulty = runCatching { PracticeDifficulty.valueOf(config.difficulty) }
                .getOrDefault(PracticeDifficulty.MEDIUM)

            val now = System.currentTimeMillis()
            val stamp = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(now))
            val bankId = targetBankId ?: bankDao.insert(
                QuestionBank(
                    name = "${categoryName} · ${difficulty.label} ($stamp)",
                    sourceFileName = "AI智能出题",
                    questionCount = 0,
                    createdAt = now,
                    updatedAt = now,
                    aiCategory = categoryName,
                    aiKbId = workingKbId,
                    showOnHome = false
                )
            )
            targetBankId = bankId
            updateProgress(
                msg = "正在启动命题（共 $batches 批，目标 $totalWanted 题）…",
                generated = 0,
                doneBatches = 0,
                totalBatches = batches,
                kbId = workingKbId,
                kbName = categoryName,
                savedBankId = bankId
            )

            val docChunks = tempDocText?.let { ChunkPlanner.plan(it, 3600, overlapLines = 4) }.orEmpty()
            val allowedIds = workingNodes.map { it.id }.toSet()
            val fallbackTag = workingNodes.firstOrNull()?.title ?: categoryName
            val batchCounts = (0 until batches).map { idx ->
                min(BATCH_SIZE, totalWanted - idx * BATCH_SIZE)
            }

            val mutex = Mutex()
            val seenStemKeys = HashSet<String>()
            var insertedTotal = 0
            var completedBatches = 0
            var failedBatches = 0
            val firstError = AtomicReference<Throwable?>(null)
            val nodeGroups = if (workingNodes.size > 10) workingNodes.chunked(8) else listOf(workingNodes)

            suspend fun runBatch(b: Int, need: Int) {
                ensureNotCanceled(sessionId)
                val snapshotStems = mutex.withLock { seenStemKeys.take(24).toList() }
                val userPrompt = if (workingNodes.isNotEmpty()) {
                    val pickedNodes = nodeGroups[b % nodeGroups.size]
                    buildKbPracticePrompt(
                        pickedNodes,
                        need,
                        types,
                        difficulty,
                        snapshotStems,
                        config.practiceStylePrompt
                    )
                } else {
                    val chunk = docChunks.getOrNull(b % docChunks.size.coerceAtLeast(1))?.text
                        ?: tempDocText.orEmpty().take(3600)
                    buildDocPracticePrompt(
                        chunk,
                        need,
                        types,
                        difficulty,
                        snapshotStems,
                        config.practiceStylePrompt
                    )
                }

                try {
                    val batchDrafts = callWithRetry(provider, userPrompt, allowedIds, fallbackTag, taskId)
                    mutex.withLock {
                        ensureNotCanceled(sessionId)
                        val roomLeft = (totalWanted - insertedTotal).coerceAtLeast(0)
                        val fresh = batchDrafts.filter { d ->
                            val key = d.stem.trim().take(36)
                            key.isNotEmpty() && seenStemKeys.add(key)
                        }.take(roomLeft)

                        if (fresh.isNotEmpty()) {
                            val startOrder = questionDao.nextOrder(bankId)
                            val ts = System.currentTimeMillis()
                            val entities = fresh.mapIndexed { idx, d ->
                                Question(
                                    bankId = bankId,
                                    orderInBank = startOrder + idx,
                                    chapter = d.knowledgeTags.firstOrNull() ?: categoryName,
                                    type = d.type,
                                    subtype = d.subtype,
                                    stem = d.stem,
                                    optionsJson = if (d.options.isEmpty()) null else JsonCodec.encodeOptions(d.options),
                                    answer = d.answer,
                                    analysis = d.analysis,
                                    aiGenerated = true,
                                    deepSolved = d.analysis.isNotBlank(),
                                    createdAt = ts,
                                    knowledgeNodeIdsJson = if (d.knowledgeNodeIds.isEmpty()) null else JsonCodec.encodeIdList(d.knowledgeNodeIds),
                                    knowledgeTagsJson = JsonCodec.encodeStringList(d.knowledgeTags)
                                )
                            }
                            questionDao.insertAll(entities)
                            insertedTotal += entities.size
                            bankDao.getById(bankId)?.let { bank ->
                                bankDao.update(bank.copy(questionCount = insertedTotal, updatedAt = ts))
                            }
                        }
                        completedBatches++
                        val msg = "已完成 $completedBatches/$batches 批 · 已生成 $insertedTotal/$totalWanted 题"
                        updateProgress(msg, insertedTotal, completedBatches, batches)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    mutex.withLock {
                        failedBatches++
                        firstError.compareAndSet(null, e)
                        val msg = "第 ${b + 1} 批异常（已生成 $insertedTotal/$totalWanted 题）"
                        updateProgress(msg, insertedTotal, completedBatches, batches)
                    }
                }
            }

            if (batchCounts.isNotEmpty()) {
                runBatch(0, batchCounts.first())
                if (batchCounts.size > 1) {
                    val sem = Semaphore(min(MAX_CONCURRENCY, batchCounts.size - 1))
                    coroutineScope {
                        batchCounts.drop(1).mapIndexed { idx, need ->
                            async(Dispatchers.IO) {
                                sem.withPermit { runBatch(idx + 1, need) }
                            }
                        }.awaitAll()
                    }
                }
            }

            ensureNotCanceled(sessionId)
            if (insertedTotal == 0) {
                bankRepo.deleteBank(bankId)
                val reason = firstError.get()?.message ?: "AI 未能生成有效题目，请调整范围或更换模型重试"
                return fail(sessionId, reason, clearBankId = true)
            }

            val latestSession = dao.getSession(sessionId) ?: session
            val finishMsg = if (failedBatches > 0) {
                "出题完成：共 $insertedTotal 题（$failedBatches 批失败），已存入「AI出题 / $categoryName」"
            } else {
                "出题完成：共 $insertedTotal 题，已存入「AI出题 / $categoryName」"
            }
            dao.upsertSession(
                latestSession.copy(
                    kbId = workingKbId,
                    kbName = categoryName,
                    savedBankId = bankId,
                    status = "IN_PROGRESS",
                    totalCount = insertedTotal,
                    generatedCount = insertedTotal,
                    batchDone = batches,
                    batchTotal = batches,
                    progressMessage = finishMsg
                )
            )
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                runCatching {
                    val savedId = targetBankId
                    val keptCount = savedId?.let { questionDao.countByBank(it) } ?: 0
                    if (savedId != null && keptCount == 0) bankRepo.deleteBank(savedId)
                    dao.getSession(sessionId)?.let { cur ->
                        dao.upsertSession(
                            cur.copy(
                                status = "CANCELED",
                                savedBankId = if (keptCount > 0) savedId else null,
                                totalCount = keptCount,
                                generatedCount = keptCount,
                                progressMessage = if (keptCount > 0) "已停止，保留已生成的 $keptCount 题" else "已取消生成"
                            )
                        )
                    }
                }
            }
            throw e
        } catch (e: Exception) {
            val savedId = targetBankId
            val keptCount = savedId?.let { runCatching { questionDao.countByBank(it) }.getOrDefault(0) } ?: 0
            if (savedId != null && keptCount == 0) runCatching { bankRepo.deleteBank(savedId) }
            fail(
                sessionId,
                e.message ?: e.javaClass.simpleName,
                clearBankId = savedId != null && keptCount == 0
            )
        }
    }

    private suspend fun ensureNotCanceled(sessionId: String) {
        currentCoroutineContext().ensureActive()
        if (sessionId in canceledSessions) throw CancellationException("Session canceled")
        if (db.aiPracticeDao().getSession(sessionId)?.status == "CANCELED") {
            throw CancellationException("Session canceled")
        }
    }

    private suspend fun callWithRetry(
        provider: LlmProvider,
        userPrompt: String,
        allowedNodeIds: Set<Long>,
        fallbackTag: String,
        taskId: String
    ): List<AiPracticeJsonParser.GeneratedQuestionDraft> {
        val delays = longArrayOf(0L, 1200L, 2400L)
        var lastErr: Throwable? = null
        for (wait in delays) {
            if (wait > 0L) delay(wait)
            try {
                val res = llmClient.chatWithUsage(
                    provider = provider,
                    systemPrompt = Prompts.AI_PRACTICE_GENERATE_DEFAULT,
                    userPrompt = userPrompt,
                    jsonMode = true,
                    maxTokens = 4096,
                    reasoningEffort = ReasoningEffort.NONE,
                    usageContext = AiUsageContext(AiUsageCategory.AI_PRACTICE_GENERATE, taskId)
                )
                val parsed = AiPracticeJsonParser.parseQuestions(res.content, allowedNodeIds, fallbackTag)
                if (parsed.isNotEmpty()) return parsed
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
        throw lastErr ?: IllegalStateException("AI 出题失败")
    }

    private suspend fun selectProvider(): LlmProvider? {
        val dao = db.providerDao()
        return dao.getPrimary()?.takeIf { it.enabled } ?: dao.observeEnabled().first().firstOrNull()
    }

    private suspend fun fail(sessionId: String, message: String, clearBankId: Boolean = false) {
        val dao = db.aiPracticeDao()
        dao.getSession(sessionId)?.let { cur ->
            dao.upsertSession(
                cur.copy(
                    status = "FAILED",
                    savedBankId = if (clearBankId) null else cur.savedBankId,
                    progressMessage = message.take(160)
                )
            )
        }
    }

    private fun docCacheFile(sessionId: String): File {
        val safe = sessionId.replace(Regex("""[^0-9A-Za-z_-]"""), "_")
            .take(80)
            .ifBlank { sessionId.hashCode().toString() }
        return File(storage.importsDir, "ai_practice_source_$safe.txt")
    }

    internal fun buildKbPracticePrompt(
        nodes: List<KnowledgeNode>,
        count: Int,
        types: List<QuestionType>,
        difficulty: PracticeDifficulty,
        avoidStems: List<String>,
        practiceStylePrompt: String? = null
    ): String = buildString {
        append(formatPracticeStyleDirective(practiceStylePrompt))
        appendLine("允许题型：${types.joinToString(", ") { it.name }}")
        appendLine("目标难度：${difficulty.label}（${difficulty.desc}）")
        appendLine()
        appendLine("请围绕以下知识库节点命制题目，并在每题的 knowledgeNodeIds 中填入对应的数字 ID：")
        nodes.forEach { n ->
            appendLine("[节点ID=${n.id}] 标题：${n.title}")
            if (!n.summary.isNullOrBlank()) appendLine("摘要：${n.summary}")
            appendLine("内容：${n.contentMarkdown.take(500)}")
            appendLine()
        }
        appendLine("出题数量：精确 $count 道")
        if (avoidStems.isNotEmpty()) {
            appendLine("请避免与以下已出题干重复：${avoidStems.joinToString(" | ")}")
        }
    }

    internal fun buildDocPracticePrompt(
        docChunk: String,
        count: Int,
        types: List<QuestionType>,
        difficulty: PracticeDifficulty,
        avoidStems: List<String>,
        practiceStylePrompt: String? = null
    ): String = buildString {
        append(formatPracticeStyleDirective(practiceStylePrompt))
        appendLine("允许题型：${types.joinToString(", ") { it.name }}")
        appendLine("目标难度：${difficulty.label}（${difficulty.desc}）")
        appendLine()
        appendLine("请基于以下参考文档内容出题（knowledgeNodeIds 填 []，knowledgeTags 务必写明每题考查的核心知识点名称）：")
        appendLine(docChunk)
        appendLine()
        appendLine("出题数量：精确 $count 道")
        if (avoidStems.isNotEmpty()) {
            appendLine("请避免与以下已出题干重复：${avoidStems.joinToString(" | ")}")
        }
    }

    companion object {
        const val MIN_COUNT = 1
        const val MAX_COUNT = 200
        private const val BATCH_SIZE = 10
        private const val MAX_CONCURRENCY = 3
        private val NON_RETRYABLE_HTTP = setOf(400, 401, 403, 404)

        internal fun formatPracticeStyleDirective(practiceStylePrompt: String?): String {
            val trimmed = practiceStylePrompt?.trim().orEmpty()
            if (trimmed.isEmpty()) return ""
            return buildString {
                appendLine("【最高优先级 · 用户自定义出题风格要求】")
                appendLine("以下自定义风格具有最高执行权重。除必须遵守 JSON 输出格式与内容准确无误外，若常规题型/难度默认倾向与下列要求存在侧重差异，必须优先服从并严格落实用户的自定义风格：")
                appendLine(trimmed)
                appendLine()
            }
        }
    }
}
