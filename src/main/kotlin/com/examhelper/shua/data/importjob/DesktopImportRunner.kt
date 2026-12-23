package com.examhelper.shua.data.importjob

import com.examhelper.shua.data.db.AiUsageDao
import com.examhelper.shua.data.db.AiUsageRecord
import com.examhelper.shua.data.db.ImportJob
import com.examhelper.shua.data.db.ImportJobDao
import com.examhelper.shua.data.db.LlmProvider
import com.examhelper.shua.data.db.ProviderDao
import com.examhelper.shua.data.db.QuestionDao
import com.examhelper.shua.data.ingest.DocumentIngestor
import com.examhelper.shua.data.ingest.IngestFormatResolver
import com.examhelper.shua.data.llm.AiUsageCategory
import com.examhelper.shua.data.llm.ChatUsage
import com.examhelper.shua.data.llm.LlmClient
import com.examhelper.shua.data.llm.Prompts
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.ParsedLine
import com.examhelper.shua.data.model.ParsedQuestion
import com.examhelper.shua.data.model.toParsedQuestion
import com.examhelper.shua.data.ocr.OcrPageResult
import com.examhelper.shua.data.ocr.OcrProvider
import com.examhelper.shua.data.ocr.OnnxRapidOcrEngine
import com.examhelper.shua.data.ocr.PageLayout
import com.examhelper.shua.data.parse.AnswerBinder
import com.examhelper.shua.data.parse.ChunkPlanner
import com.examhelper.shua.data.parse.ChunkWorkResult
import com.examhelper.shua.data.parse.FailedChunk
import com.examhelper.shua.data.parse.IncompleteModelResponseException
import com.examhelper.shua.data.parse.LlmQuestionParser
import com.examhelper.shua.data.parse.OptionNormalizer
import com.examhelper.shua.data.parse.ParseReport
import com.examhelper.shua.data.parse.ParseReportBuilder
import com.examhelper.shua.data.parse.QuestionImageTokens
import com.examhelper.shua.data.parse.TextQuestionParser
import com.examhelper.shua.data.parse.runChunkScheduler
import com.examhelper.shua.data.repo.BankRepository
import com.examhelper.shua.data.settings.SettingsStore
import com.examhelper.shua.data.storage.AppStorage
import com.examhelper.shua.data.storage.QuestionImageStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.awt.image.BufferedImage
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class ImportOptions(
    val useLlm: Boolean = true,
    val extractImages: Boolean = false,
    val bankNameOverride: String = "",
    val targetBankId: Long? = null,
    val ocrConcurrency: Int = 1
)

data class ImportJobPreview(
    val job: ImportJob,
    val questions: List<ParsedQuestion>,
    val report: ParseReport?,
    val chapterCounts: List<Pair<String, Int>>
)

@Serializable
private data class JobMeta(
    val sourcePath: String? = null,
    val pageStart: Int = 1,
    val pageEnd: Int? = null,
    val useLlm: Boolean = true,
    val extractImages: Boolean = false,
    val ocrConcurrency: Int = 1,
    val ownedSource: Boolean = false
)

private class EmptyModelResultException : IllegalStateException("模型未返回题目")

private const val RAW_FILE = "raw.txt"
private const val RAW_PART_FILE = "raw.part"
private const val PROGRESS_FILE = "ocr.progress"
private const val PARSED_FILE = "parsed.jsonl"
private const val IMAGES_DIR = "images"
private const val META_FILE = "meta.json"
private const val MAX_RAW_TEXT_CHARS = 5_000_000
private val TERMINAL_STAGES = setOf("DONE", "READY", "FAILED", "CANCELED")
private val PAGE_MARKER = Regex("""\[\[PG:(\d+)]]""")

internal fun scanPdfSplitRanges(totalPages: Int): List<IntRange> =
    DocumentIngestor.computePdfPageSlices(totalPages)

private object UnusedOcrProvider : OcrProvider {
    override val concurrency: Int = 1
    override val displayLanes: Int = 1
    override suspend fun recognize(image: BufferedImage, detectOrientation: Boolean): OcrPageResult =
        error("该格式不需要 OCR")
    override suspend fun analyzeLayout(image: BufferedImage): PageLayout =
        error("该格式不需要 OCR")
}

class DesktopImportRunner(
    private val jobDao: ImportJobDao,
    private val providerDao: ProviderDao,
    private val aiUsageDao: AiUsageDao,
    private val questionDao: QuestionDao,
    private val storage: AppStorage,
    private val imageStore: QuestionImageStore,
    private val bankRepo: BankRepository,
    private val settings: SettingsStore,
    private val llmClient: LlmClient,
    private val ocrProviderFactory: () -> OcrProvider = { OnnxRapidOcrEngine() }
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queue = Channel<String>(Channel.UNLIMITED)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val queuedIds = ConcurrentHashMap.newKeySet<String>()
    private val canceled = ConcurrentHashMap.newKeySet<String>()
    private val jobWriteLock = Mutex()
    private val ioLock = Any()
    private val closed = AtomicBoolean(false)

    init {
        scope.launch {
            for (jobId in queue) {
                queuedIds.remove(jobId)
                if (closed.get()) break
                if (jobId in canceled) {
                    markCancelledIfActive(jobId)
                    continue
                }
                if (activeJobs.containsKey(jobId)) continue
                val job = scope.launch {
                    try {
                        runJob(jobId)
                    } catch (e: CancellationException) {
                        if (!closed.get()) {
                            withContext(NonCancellable) { markCancelledIfActive(jobId) }
                        }
                        throw e
                    } catch (e: Throwable) {
                        if (!closed.get()) {
                            withContext(NonCancellable) {
                                markFailed(jobId, e.message ?: e.javaClass.simpleName)
                            }
                        }
                    }
                }
                activeJobs[jobId] = job
                try {
                    job.join()
                } finally {
                    activeJobs.remove(jobId, job)
                }
            }
        }
    }

    suspend fun enqueueFiles(files: List<File>, options: ImportOptions): List<String> {
        val ids = mutableListOf<String>()
        for (file in files) {
            val bankName = options.bankNameOverride.trim().ifBlank {
                file.nameWithoutExtension.ifBlank { "导入题库" }
            }
            val splitRanges = if (file.isFile && file.extension.equals("pdf", ignoreCase = true)) {
                runCatching { DocumentIngestor.inspectPdfScan(file) }.getOrNull()
                    ?.takeIf { it.isLargeScan }
                    ?.let { scanPdfSplitRanges(it.totalPages) }
                    ?.takeIf { it.size > 1 }
            } else {
                null
            }
            if (splitRanges == null) {
                ids += enqueueOne(
                    source = file,
                    sourceName = file.name,
                    bankName = bankName,
                    options = options,
                    pageStart = 1,
                    pageEnd = null,
                    ownedSource = false
                )
            } else {
                splitRanges.forEach { range ->
                    ids += enqueueOne(
                        source = file,
                        sourceName = file.name,
                        bankName = bankName,
                        options = options,
                        pageStart = range.first,
                        pageEnd = range.last,
                        ownedSource = false
                    )
                }
            }
        }
        return ids
    }

    suspend fun enqueueText(name: String, text: String, options: ImportOptions): String {
        val jobId = UUID.randomUUID().toString()
        val dir = jobDir(jobId).also { storage.ensureDir(it) }
        val cleanName = name.trim()
        val ext = if (cleanName.endsWith(".md", ignoreCase = true) || text.trimStart().startsWith("#")) "md" else "txt"
        val source = File(dir, "source.$ext")
        source.writeText(text, Charsets.UTF_8)
        val bankName = options.bankNameOverride.trim().ifBlank { cleanName.ifBlank { "粘贴导入" } }
        writeMeta(
            dir,
            JobMeta(
                sourcePath = source.absolutePath,
                pageStart = 1,
                pageEnd = null,
                useLlm = options.useLlm,
                extractImages = options.extractImages,
                ocrConcurrency = options.ocrConcurrency.coerceIn(1, 4),
                ownedSource = true
            )
        )
        jobDao.upsert(
            ImportJob(
                id = jobId,
                bankName = bankName,
                sourceName = cleanName.ifBlank { source.name },
                targetBankId = options.targetBankId,
                stage = "QUEUED",
                message = "等待导入",
                extractImages = options.extractImages
            )
        )
        queuedIds += jobId
        queue.trySend(jobId)
        return jobId
    }

    suspend fun loadJobPreview(jobId: String): ImportJobPreview {
        val job = jobDao.getById(jobId) ?: error("导入任务不存在：$jobId")
        val parsed = job.parsedPath?.let(::File)?.takeIf { it.isFile }
            ?: File(jobDir(jobId), PARSED_FILE)
        val questions = if (parsed.isFile) {
            JsonCodec.readParsedLines(parsed).map { it.toParsedQuestion() }
        } else {
            emptyList()
        }
        val report = job.parseReportJson?.let { ParseReport.decode(it) }
        val chapterCounts = questions
            .groupingBy { it.chapter?.trim()?.takeIf { chapter -> chapter.isNotEmpty() } ?: "未分章" }
            .eachCount()
            .entries
            .map { it.key to it.value }
        return ImportJobPreview(job, questions, report, chapterCounts)
    }

    suspend fun commitJob(
        jobId: String,
        bankName: String,
        targetBankId: Long? = null,
        selectedQuestions: List<ParsedQuestion>? = null
    ): Long {
        val job = jobDao.getById(jobId) ?: error("导入任务不存在：$jobId")
        val questions = (selectedQuestions ?: loadJobPreview(jobId).questions)
            .map { normalizeForCommit(it) }
        val dir = jobDir(jobId)
        imageStore.promoteStagedImages(File(dir, IMAGES_DIR), questions.flatMap { it.images })
        val target = targetBankId ?: job.targetBankId
        val resolvedBankId = if (target != null) {
            if (questions.isNotEmpty()) bankRepo.appendQuestions(target, questions)
            target
        } else {
            bankRepo.createBank(
                name = bankName.trim().ifBlank { job.bankName },
                sourceFileName = job.sourceName,
                parsed = questions
            )
        }
        val count = questionDao.countByBank(resolvedBankId)
        updateJob(jobId, allowTerminal = true) {
            it.copy(stage = "DONE", message = "已导入 $count 题", errorMessage = null)
        }
        return resolvedBankId
    }

    fun resumeJob(jobId: String) {
        if (closed.get()) return
        scope.launch {
            val job = runCatching { jobDao.getById(jobId) }.getOrNull() ?: return@launch
            if (job.stage == "DONE" || job.stage == "READY") return@launch
            if (activeJobs.containsKey(jobId) || !queuedIds.add(jobId)) return@launch
            canceled.remove(jobId)
            updateJob(jobId, allowTerminal = true) {
                if (it.stage == "DONE" || it.stage == "READY") it
                else it.copy(stage = "QUEUED", message = "等待恢复导入", errorMessage = null)
            }
            queue.trySend(jobId)
        }
    }

    fun cancelJob(jobId: String) {
        canceled += jobId
        queuedIds.remove(jobId)
        activeJobs[jobId]?.cancel()
        if (!closed.get()) {
            scope.launch { markCancelledIfActive(jobId) }
        }
    }

    suspend fun deleteJob(jobId: String) {
        canceled += jobId
        queuedIds.remove(jobId)
        activeJobs[jobId]?.let { job ->
            job.cancel()
            job.join()
        }
        activeJobs.remove(jobId)
        val dir = jobDir(jobId)
        val meta = readMeta(dir)
        jobDao.delete(jobId)
        runCatching { dir.deleteRecursively() }
        if (meta?.ownedSource == true) {
            meta.sourcePath?.let { runCatching { File(it).delete() } }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        activeJobs.values.forEach { it.cancel() }
        queue.close()
        scope.cancel()
    }

    private suspend fun enqueueOne(
        source: File,
        sourceName: String,
        bankName: String,
        options: ImportOptions,
        pageStart: Int,
        pageEnd: Int?,
        ownedSource: Boolean
    ): String {
        val jobId = UUID.randomUUID().toString()
        val dir = jobDir(jobId).also { storage.ensureDir(it) }
        writeMeta(
            dir,
            JobMeta(
                sourcePath = source.absolutePath,
                pageStart = pageStart.coerceAtLeast(1),
                pageEnd = pageEnd,
                useLlm = options.useLlm,
                extractImages = options.extractImages,
                ocrConcurrency = options.ocrConcurrency.coerceIn(1, 4),
                ownedSource = ownedSource
            )
        )
        jobDao.upsert(
            ImportJob(
                id = jobId,
                bankName = bankName,
                sourceName = sourceName,
                targetBankId = options.targetBankId,
                stage = "QUEUED",
                message = if (pageEnd != null) "等待导入（第 $pageStart-$pageEnd 页）" else "等待导入",
                extractImages = options.extractImages
            )
        )
        queuedIds += jobId
        queue.trySend(jobId)
        return jobId
    }

    private suspend fun runJob(jobId: String) {
        val current = jobDao.getById(jobId) ?: return
        if (current.stage == "DONE" || current.stage == "READY") return
        val dir = jobDir(jobId)
        storage.ensureDir(dir)
        val meta = readMeta(dir) ?: throw IllegalStateException("缺少导入任务配置")
        if (isCanceled(jobId)) {
            markCancelledIfActive(jobId)
            return
        }
        updateJob(jobId) {
            it.copy(
                stage = "INGEST",
                message = "正在识别文件内容",
                totalUnits = 0,
                doneUnits = 0,
                errorMessage = null
            )
        }
        val raw = File(dir, RAW_FILE)
        val text = ensureRawText(jobId, dir, meta)
        if (isCanceled(jobId)) {
            markCancelledIfActive(jobId)
            return
        }
        parseText(jobId, dir, meta, text, raw)
    }

    private suspend fun ensureRawText(jobId: String, dir: File, meta: JobMeta): String {
        val raw = File(dir, RAW_FILE)
        if (raw.isFile) return raw.readText(Charsets.UTF_8)
        val sourcePath = meta.sourcePath ?: throw IllegalStateException("缺少文件来源")
        val source = File(sourcePath)
        if (!source.isFile) throw IllegalArgumentException("无法读取文件：${source.name}")
        val rawPart = File(dir, RAW_PART_FILE)
        val progressFile = File(dir, PROGRESS_FILE)
        val lazyOcr = LazyOcrProvider(meta.ocrConcurrency)
        val engine = if (needsOcr(source)) lazyOcr else UnusedOcrProvider
        try {
            val ingestor = DocumentIngestor(engine).apply {
                pageStart = meta.pageStart.coerceAtLeast(1)
                pageEnd = meta.pageEnd
                extractImages = meta.extractImages
                imageOutputDir = if (meta.extractImages) File(dir, IMAGES_DIR).also { storage.ensureDir(it) } else null
            }
            val donePages = runCatching { progressFile.readText().trim().toInt() }.getOrDefault(0)
            if (donePages >= ingestor.pageStart && rawPart.isFile) {
                ingestor.resumeFrom = donePages + 1
                ingestor.resumePrefix = rawPart.readText(Charsets.UTF_8)
            } else {
                runCatching { rawPart.delete() }
                runCatching { progressFile.delete() }
            }
            ingestor.onPageDelta = { page, delta ->
                synchronized(ioLock) {
                    runCatching {
                        if (delta.isNotEmpty()) rawPart.appendText(delta, Charsets.UTF_8)
                        progressFile.writeText(page.toString(), Charsets.UTF_8)
                    }
                }
            }
            val text = ingestor.ingest(source) { progress ->
                updateJob(jobId) {
                    it.copy(
                        stage = "INGEST",
                        message = progress.message,
                        totalUnits = progress.total,
                        doneUnits = progress.current
                    )
                }
            }
            if (text.length > MAX_RAW_TEXT_CHARS) {
                throw IllegalArgumentException("文本过长（${text.length} 字符），请拆分后再导入")
            }
            raw.writeText(text, Charsets.UTF_8)
            runCatching { rawPart.delete() }
            runCatching { progressFile.delete() }
            return text
        } finally {
            lazyOcr.closeOwned()
        }
    }

    // __IMPORT_RUNNER_CONTINUE__
    private suspend fun parseText(
        jobId: String,
        dir: File,
        meta: JobMeta,
        text: String,
        raw: File
    ) {
        val parsed = File(dir, PARSED_FILE)
        if (!meta.useLlm) {
            runOfflineParse(jobId, text, raw, parsed)
            return
        }
        val provider = resolveProvider()
        if (provider == null) {
            runOfflineParse(
                jobId = jobId,
                text = text,
                raw = raw,
                parsed = parsed,
                fallbackNotice = "未配置 AI 模型，已自动切换为离线正则解析"
            )
            return
        }
        val chunkList = ChunkPlanner.plan(text, LlmQuestionParser.CHUNK_SIZE)
        if (chunkList.isEmpty()) {
            runOfflineParse(jobId, text, raw, parsed)
            return
        }
        val existingLines = if (parsed.isFile) JsonCodec.readParsedLines(parsed) else emptyList()
        val doneChunks = existingLines.map { it.chunkIndex }.toSet()
        if (!parsed.isFile) runCatching { parsed.writeText("", Charsets.UTF_8) }
        val pending = chunkList.indices.filter { it !in doneChunks }
        val existingJob = runCatching { jobDao.getById(jobId) }.getOrNull()
        val baseHit = existingJob?.cacheHitTokens ?: 0L
        val baseMiss = existingJob?.cacheMissTokens ?: 0L
        val baseOut = existingJob?.outputTokens ?: 0L
        val settingsNow = settings.settings.first()
        val parser = LlmQuestionParser(
            llmClient = llmClient,
            systemPrompt = settingsNow.customParsePrompt.ifBlank { Prompts.PARSE_DEFAULT },
            usageTaskId = "import:$jobId"
        )
        updateJob(jobId) {
            it.copy(
                stage = "PARSE",
                message = "AI 解析（${provider.name}）",
                totalUnits = chunkList.size,
                doneUnits = doneChunks.size,
                rawTextPath = raw.absolutePath,
                parsedPath = parsed.absolutePath,
                errorMessage = null
            )
        }
        var okCount = doneChunks.size
        var failCount = 0
        var parsedSoFar = existingLines.size
        val failedChunks = mutableListOf<FailedChunk>()
        runChunkScheduler(
            indices = pending,
            concurrency = settingsNow.parseConcurrency.coerceIn(1, 8),
            warmupRequired = doneChunks.isEmpty(),
            parse = { index ->
                currentCoroutineContext().ensureActive()
                if (isCanceled(jobId)) throw CancellationException("导入已取消")
                val chunk = chunkList[index]
                parseChunkWithRetry(parser, provider, chunk.text).fold(
                    onSuccess = { dtoList ->
                        if (dtoList.isEmpty()) {
                            ChunkWorkResult(index, null, "模型未返回题目")
                        } else {
                            ChunkWorkResult(
                                index,
                                dtoList.mapIndexed { i, dto ->
                                    val bound = QuestionImageTokens.cleanAndBind(
                                        ParsedQuestion(
                                            stem = dto.stem,
                                            sharedStem = dto.sharedStem,
                                            options = dto.options.toMutableList(),
                                            analysis = dto.analysis,
                                            images = dto.images.distinct().toMutableList()
                                        )
                                    )
                                    ParsedLine(
                                        chunkIndex = index,
                                        indexInChunk = i,
                                        chapter = ChunkPlanner.resolveChapter(chunk.section, dto.chapter),
                                        type = LlmQuestionParser.mapType(dto.type).name,
                                        subtype = dto.subtype,
                                        stem = bound.stem,
                                        number = dto.number ?: AnswerBinder.leadingNumberOf(bound.stem),
                                        sharedStem = bound.sharedStem,
                                        sharedOptions = dto.sharedOptions,
                                        options = bound.options,
                                        answer = dto.answer,
                                        analysis = bound.analysis,
                                        page = dto.page,
                                        images = bound.images
                                    )
                                }
                            )
                        }
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        if (error is EmptyModelResultException || error is IncompleteModelResponseException) {
                            val offline = runCatching { TextQuestionParser.parse(chunk.text) }
                                .getOrDefault(emptyList())
                            if (offline.isNotEmpty()) {
                                ChunkWorkResult(index, offlineLines(index, offline))
                            } else {
                                ChunkWorkResult(index, null, "模型未返回题目，离线兜底也未识别到题目")
                            }
                        } else {
                            ChunkWorkResult(index, null, error.message ?: "解析失败")
                        }
                    }
                )
            },
            onResult = { result ->
                val lines = result.lines
                if (lines.isNullOrEmpty()) {
                    val chunk = chunkList.getOrNull(result.index)
                    val pages = chunk?.let { chunkPages(text, it) }.orEmpty()
                    failedChunks += FailedChunk(
                        chunkIndex = result.index,
                        pageFrom = pages.firstOrNull(),
                        pageTo = pages.lastOrNull(),
                        reason = result.error ?: "该段未解析出题目"
                    )
                    failCount++
                } else {
                    parsed.appendText(JsonCodec.encodeParsedLines(lines), Charsets.UTF_8)
                    parsedSoFar += lines.size
                    okCount++
                }
                val completed = okCount + failCount
                updateJob(jobId) {
                    val usage = parser.snapshotUsage()
                    it.copy(
                        doneUnits = completed,
                        parsedCount = parsedSoFar,
                        cacheHitTokens = baseHit + usage.normalizedCacheHit().toLong(),
                        cacheMissTokens = baseMiss + usage.cacheMissTokens.toLong(),
                        outputTokens = baseOut + usage.completionTokens.toLong(),
                        message = "AI 解析 ${provider.name}：已处理 $completed/${chunkList.size} 段" +
                            " · 成功 $okCount 段 · 失败 $failCount 段"
                    )
                }
            }
        )
        val usage = parser.snapshotUsage()
        val hit = usage.normalizedCacheHit().toLong()
        val miss = if (usage.cacheMissTokens > 0) usage.cacheMissTokens.toLong()
        else (usage.promptTokens - hit).coerceAtLeast(0).toLong()
        val out = usage.completionTokens.toLong()
        recordImportUsage(jobId, provider, usage)

        if (isCanceled(jobId)) {
            markCancelledIfActive(jobId)
            return
        }
        var finalLines = JsonCodec.readParsedLines(parsed)
        if (okCount == 0) {
            val report = ParseReportBuilder.build(chunkList, text, finalLines, failedChunks)
            val detail = failedChunks.firstOrNull()?.reason
                ?.take(240)
                ?.takeIf { it.isNotBlank() }
                ?: "模型返回不可解析内容"
            updateJob(jobId) {
                it.copy(
                    stage = "FAILED",
                    errorMessage = "AI 解析全部失败（$detail）",
                    parseReportJson = report.encode(),
                    message = "AI 解析失败：成功 0 段 · 失败 $failCount 段",
                    rawTextPath = raw.absolutePath,
                    parsedPath = parsed.absolutePath,
                    cacheHitTokens = baseHit + hit,
                    cacheMissTokens = baseMiss + miss,
                    outputTokens = baseOut + out
                )
            }
            return
        }
        if (okCount > 0) {
            val after = LlmQuestionParser.finalizeLines(finalLines, text)
            if (after.size != finalLines.size || after.indices.any { after[it] != finalLines[it] }) {
                runCatching {
                    parsed.writeText(
                        if (after.isEmpty()) "" else JsonCodec.encodeParsedLines(after),
                        Charsets.UTF_8
                    )
                }
            }
            finalLines = after
        }
        val report = ParseReportBuilder.build(chunkList, text, finalLines, failedChunks)
        updateJob(jobId) {
            it.copy(
                stage = "READY",
                totalUnits = chunkList.size.coerceAtLeast(1),
                doneUnits = (okCount + failCount).coerceAtMost(chunkList.size).coerceAtLeast(1),
                parsedCount = finalLines.size,
                rawTextPath = raw.absolutePath,
                parsedPath = parsed.absolutePath,
                parseReportJson = report.encode(),
                cacheHitTokens = baseHit + hit,
                cacheMissTokens = baseMiss + miss,
                outputTokens = baseOut + out,
                message = "解析完成：成功 $okCount 段 · 失败 $failCount 段 · ${finalLines.size} 题",
                errorMessage = null,
                streamTail = null
            )
        }
    }

    private suspend fun runOfflineParse(
        jobId: String,
        text: String,
        raw: File,
        parsed: File,
        fallbackNotice: String? = null
    ) {
        val chunkList = ChunkPlanner.plan(text, TextQuestionParser.OFFLINE_CHUNK_SIZE, overlapLines = 18)
        val chunkCount = chunkList.size
        val totalUnits = chunkCount + if (chunkCount > 1) 1 else 0
        val prefix = fallbackNotice?.let { "$it · " }.orEmpty()
        updateJob(jobId) {
            it.copy(
                stage = "PARSE",
                message = if (chunkCount > 1) "${prefix}离线解析中（$chunkCount 段）" else "${prefix}离线解析中",
                totalUnits = totalUnits.coerceAtLeast(1),
                doneUnits = 0,
                rawTextPath = raw.absolutePath,
                parsedPath = parsed.absolutePath,
                errorMessage = null
            )
        }
        val questions = if (chunkCount <= 1) {
            TextQuestionParser.parse(text)
        } else {
            val merged = mutableListOf<ParsedQuestion>()
            chunkList.forEachIndexed { i, chunk ->
                currentCoroutineContext().ensureActive()
                if (isCanceled(jobId)) throw CancellationException("导入已取消")
                merged += TextQuestionParser.parseLongChunk(chunk)
                updateJob(jobId) {
                    it.copy(
                        stage = "PARSE",
                        message = "${prefix}离线解析：已生成 ${i + 1}/$chunkCount 段",
                        totalUnits = totalUnits,
                        doneUnits = i + 1
                    )
                }
                yield()
            }
            updateJob(jobId) {
                it.copy(
                    stage = "PARSE",
                    message = "${prefix}离线解析：正在合并、去重并回填答案…",
                    totalUnits = totalUnits,
                    doneUnits = chunkCount
                )
            }
            TextQuestionParser.mergeLongResults(merged, text)
        }
        val lines = questions.mapIndexed { i, q -> offlineLine(0, i, q) }
        parsed.writeText(if (lines.isEmpty()) "" else JsonCodec.encodeParsedLines(lines), Charsets.UTF_8)
        val report = ParseReportBuilder.build(chunkList, text, lines, emptyList())
        updateJob(jobId) {
            it.copy(
                stage = "READY",
                totalUnits = totalUnits.coerceAtLeast(1),
                doneUnits = totalUnits.coerceAtLeast(1),
                parsedCount = lines.size,
                rawTextPath = raw.absolutePath,
                parsedPath = parsed.absolutePath,
                parseReportJson = report.encode(),
                message = when {
                    lines.isEmpty() && fallbackNotice != null ->
                        "未配置 AI 模型，已自动切换离线解析，但未识别到题目"
                    lines.isEmpty() -> "未识别到题目，可舍弃或确认导入"
                    fallbackNotice != null -> "未配置 AI 模型，已自动使用离线正则解析完成"
                    else -> "离线解析完成：${lines.size} 题"
                },
                errorMessage = null,
                streamTail = null
            )
        }
    }

    private suspend fun resolveProvider(): LlmProvider? {
        val primary = runCatching { providerDao.getPrimary() }.getOrNull()
        if (primary != null && primary.enabled) return primary
        return runCatching { providerDao.observeEnabled().first().firstOrNull() }.getOrNull()
    }

    private suspend fun parseChunkWithRetry(
        parser: LlmQuestionParser,
        provider: LlmProvider,
        chunk: String
    ): Result<List<LlmQuestionParser.QuestionDto>> {
        val waits = longArrayOf(0L, 1200L, 3000L)
        var lastError: Throwable? = null
        for (wait in waits) {
            if (wait > 0) delay(wait)
            currentCoroutineContext().ensureActive()
            val result = runCatching { parser.parseChunkText(provider, chunk) }
            val list = result.getOrNull()
            if (!list.isNullOrEmpty()) return Result.success(list)
            if (list != null) return Result.failure(EmptyModelResultException())
            val error = result.exceptionOrNull() ?: IllegalStateException("模型未返回题目")
            if (error is CancellationException) throw error
            lastError = error
            val msg = error.message.orEmpty()
            if (msg.contains("HTTP 401") || msg.contains("HTTP 403") ||
                msg.contains("HTTP 400") || msg.contains("Insufficient Balance") ||
                msg.contains("Unauthorized") || msg.contains("Authentication")
            ) {
                return Result.failure(error)
            }
        }
        return Result.failure(lastError ?: IllegalStateException("模型未返回题目"))
    }

    private suspend fun recordImportUsage(jobId: String, provider: LlmProvider, usage: ChatUsage) {
        val hit = usage.normalizedCacheHit().toLong()
        val miss = if (usage.cacheMissTokens > 0) usage.cacheMissTokens.toLong()
        else (usage.promptTokens - hit).coerceAtLeast(0).toLong()
        if (hit + miss + usage.completionTokens == 0L) return
        runCatching {
            aiUsageDao.insert(
                AiUsageRecord(
                    callId = UUID.randomUUID().toString(),
                    taskId = "import:$jobId",
                    providerId = provider.id,
                    providerName = provider.name,
                    model = provider.model,
                    category = AiUsageCategory.IMPORT_PARSE.name,
                    cacheHitTokens = hit,
                    cacheMissTokens = miss,
                    outputTokens = usage.completionTokens.toLong()
                )
            )
        }
    }

    private fun normalizeForCommit(question: ParsedQuestion): ParsedQuestion {
        val bound = QuestionImageTokens.cleanAndBind(question)
        val (options, answer) = OptionNormalizer.normalize(bound.options, bound.answer)
        return bound.copy(options = options.toMutableList(), answer = answer)
    }

    private fun offlineLines(chunkIndex: Int, questions: List<ParsedQuestion>): List<ParsedLine> =
        questions.mapIndexed { i, q -> offlineLine(chunkIndex, i, q) }

    private fun offlineLine(chunkIndex: Int, indexInChunk: Int, q: ParsedQuestion): ParsedLine =
        ParsedLine(
            chunkIndex = chunkIndex,
            indexInChunk = indexInChunk,
            chapter = q.chapter,
            type = q.type.name,
            subtype = q.subtype,
            number = q.sourceNumber,
            stem = q.stem,
            sharedStem = q.sharedStem,
            sharedOptions = q.sharedOptions,
            options = q.options,
            answer = q.answer,
            analysis = q.analysis,
            page = q.sourcePage,
            images = q.images
        )

    private fun chunkPages(rawText: String, chunk: ChunkPlanner.Chunk): List<Int> {
        val rawLines = rawText.lines()
        if (rawLines.isEmpty()) return emptyList()
        val from = chunk.startLine.coerceIn(0, rawLines.lastIndex)
        val to = chunk.endLine.coerceIn(from, rawLines.lastIndex)
        return rawLines.subList(from, to + 1)
            .flatMap { line -> PAGE_MARKER.findAll(line).mapNotNull { it.groupValues[1].toIntOrNull() } }
            .distinct()
            .sorted()
    }

    private suspend fun updateJob(
        jobId: String,
        allowTerminal: Boolean = false,
        mutate: (ImportJob) -> ImportJob
    ) {
        jobWriteLock.withLock {
            runCatching {
                val current = jobDao.getById(jobId) ?: return@runCatching
                if (!allowTerminal && current.stage in TERMINAL_STAGES) return@runCatching
                jobDao.upsert(mutate(current).copy(updatedAt = System.currentTimeMillis()))
            }
        }
    }

    private suspend fun markCancelledIfActive(jobId: String) {
        updateJob(jobId) {
            it.copy(
                stage = "CANCELED",
                message = "已取消（进度已保存，可继续）",
                streamTail = null
            )
        }
    }

    private suspend fun markFailed(jobId: String, message: String) {
        updateJob(jobId) {
            it.copy(
                stage = "FAILED",
                message = message,
                errorMessage = message,
                streamTail = null
            )
        }
    }

    private fun isCanceled(jobId: String): Boolean = jobId in canceled

    private fun jobDir(jobId: String): File = File(storage.importsDir, jobId)

    private fun writeMeta(dir: File, meta: JobMeta) {
        File(dir, META_FILE).writeText(JsonCodec.json.encodeToString(meta), Charsets.UTF_8)
    }

    private fun readMeta(dir: File): JobMeta? = runCatching {
        val file = File(dir, META_FILE)
        if (!file.isFile) null
        else JsonCodec.json.decodeFromString<JobMeta>(file.readText(Charsets.UTF_8))
    }.getOrNull()

    private fun needsOcr(file: File): Boolean {
        val format = IngestFormatResolver.fromMetadata(file.name, null)
        if (format != null) {
            return format == IngestFormatResolver.Format.PDF || format == IngestFormatResolver.Format.IMAGE
        }
        val prefix = runCatching {
            file.inputStream().use { input ->
                val buffer = ByteArray(24)
                val read = input.read(buffer)
                if (read <= 0) ByteArray(0) else buffer.copyOf(read)
            }
        }.getOrDefault(ByteArray(0))
        val magic = IngestFormatResolver.fromMagic(prefix)
        return magic == IngestFormatResolver.Format.PDF || magic == IngestFormatResolver.Format.IMAGE
    }

    private inner class LazyOcrProvider(lanes: Int) : OcrProvider, Closeable {
        override val concurrency: Int = lanes.coerceIn(1, 4)
        override val displayLanes: Int = concurrency

        @Volatile
        private var delegate: OcrProvider? = null
        private val lock = Any()

        private fun engine(): OcrProvider = delegate ?: synchronized(lock) {
            delegate ?: ocrProviderFactory().also { delegate = it }
        }

        override suspend fun recognize(image: BufferedImage, detectOrientation: Boolean): OcrPageResult =
            engine().recognize(image, detectOrientation)

        override suspend fun analyzeLayout(image: BufferedImage): PageLayout =
            engine().analyzeLayout(image)

        fun closeOwned() {
            val active = synchronized(lock) {
                delegate.also { delegate = null }
            } ?: return
            runCatching { (active as? Closeable)?.close() }
        }

        override fun close() = closeOwned()
    }
}
