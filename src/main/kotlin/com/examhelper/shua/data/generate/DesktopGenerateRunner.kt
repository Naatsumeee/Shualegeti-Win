package com.examhelper.shua.data.generate

import com.examhelper.shua.data.db.AiUsageDao
import com.examhelper.shua.data.db.AiUsageRecord
import com.examhelper.shua.data.db.GenerateJob
import com.examhelper.shua.data.db.GenerateJobDao
import com.examhelper.shua.data.db.LlmProvider
import com.examhelper.shua.data.db.ProviderDao
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.llm.AiUsageCategory
import com.examhelper.shua.data.llm.LlmClient
import com.examhelper.shua.data.llm.Prompts
import com.examhelper.shua.data.llm.ReasoningEffort
import com.examhelper.shua.data.model.JudgeOptions
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.repo.BankRepository
import com.examhelper.shua.data.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class GenerateMode { MISSING_ONLY, MINIMAL, REGENERATE_ALL }

class DesktopGenerateRunner(
    private val jobDao: GenerateJobDao,
    private val providerDao: ProviderDao,
    private val aiUsageDao: AiUsageDao,
    private val bankRepo: BankRepository,
    private val settings: SettingsStore,
    private val llmClient: LlmClient
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val closed = AtomicBoolean(false)

    fun start(
        bankId: Long,
        mode: GenerateMode = GenerateMode.MISSING_ONLY,
        sanShengLiuBu: Boolean = false
    ) {
        if (closed.get() || bankId <= 0L) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            runGenerate(bankId, mode, sanShengLiuBu)
        }
        if (activeJobs.putIfAbsent(bankId, job) != null) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { activeJobs.remove(bankId, job) }
        job.start()
    }

    fun cancel(bankId: Long) {
        activeJobs[bankId]?.cancel()
        if (!closed.get()) {
            scope.launch { markCanceledIfRunning(bankId) }
        }
    }

    fun isRunning(bankId: Long): Boolean = activeJobs[bankId]?.isActive == true

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        activeJobs.values.forEach { it.cancel() }
        scope.cancel()
    }

    private suspend fun runGenerate(
        bankId: Long,
        mode: GenerateMode,
        sanShengLiuBu: Boolean
    ) {
        val existing = runCatching { jobDao.get(bankId) }.getOrNull()
        val baseHit = existing?.cacheHitTokens ?: 0L
        val baseMiss = existing?.cacheMissTokens ?: 0L
        val baseOut = existing?.outputTokens ?: 0L
        val usage = UsageAcc()

        try {
            val providers = providerDao.observeEnabled().first()
            if (providers.isEmpty()) {
                withContext(NonCancellable) {
                    if (!closed.get()) {
                        jobDao.upsert(
                            (existing ?: GenerateJob(bankId = bankId)).copy(
                                stage = "FAILED",
                                errorMessage = "未配置可用模型",
                                message = "未配置可用模型",
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                }
                return
            }

            val primary = providers.firstOrNull { it.isPrimary } ?: providers.first()
            val others = if (sanShengLiuBu && providers.size >= 2) {
                providers.filter { it.id != primary.id }
            } else {
                emptyList()
            }
            val settingsNow = settings.settings.first()
            val prompt = settingsNow.customAnswerPrompt.ifBlank {
                if (mode == GenerateMode.MINIMAL) Prompts.ANSWER_MINIMAL else Prompts.ANSWER_DEFAULT
            }
            val effort = if (mode == GenerateMode.MINIMAL) ReasoningEffort.NONE else settingsNow.reasoningEffort
            val usageTaskId = "generate:$bankId:${System.currentTimeMillis()}"
            val generator = AnswerGenerator(llmClient, prompt, effort, usageTaskId)

            val all = bankRepo.getQuestions(bankId)
            val targets = when (mode) {
                GenerateMode.REGENERATE_ALL -> all
                GenerateMode.MISSING_ONLY, GenerateMode.MINIMAL ->
                    all.filter { it.answer.isNullOrBlank() || it.analysis.isNullOrBlank() }
            }
            if (targets.isEmpty()) {
                jobDao.upsert(
                    (existing ?: GenerateJob(bankId = bankId)).copy(
                        stage = "DONE",
                        forceAll = mode == GenerateMode.REGENERATE_ALL,
                        total = 0,
                        done = 0,
                        ok = 0,
                        fail = 0,
                        message = "没有需要生成的题目",
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                return
            }

            jobDao.upsert(
                (existing ?: GenerateJob(bankId = bankId)).copy(
                    stage = "RUNNING",
                    forceAll = mode == GenerateMode.REGENERATE_ALL,
                    total = targets.size,
                    done = 0,
                    ok = 0,
                    fail = 0,
                    cacheHitTokens = baseHit,
                    cacheMissTokens = baseMiss,
                    outputTokens = baseOut,
                    message = "AI 生成中：${generatorLabel(primary.name, others.size)}",
                    errorMessage = null,
                    updatedAt = System.currentTimeMillis()
                )
            )

            var done = 0
            var ok = 0
            var fail = 0
            targets.chunked(AnswerGenerator.BATCH_SIZE).forEach { batch ->
                currentCoroutineContext().ensureActive()
                if (jobDao.get(bankId)?.stage == "CANCELED") throw CancellationException("用户已取消生成")
                val outcome = try {
                    withTimeoutOrNull(AnswerGenerator.PRIMARY_TIMEOUT_MS + 20_000L) {
                        generator.aggregateBatch(batch, primary, others)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (outcome != null) {
                    recordUsages(usageTaskId, outcome.usages, usage)
                    batch.forEachIndexed { index, question ->
                        val verdict = outcome.verdicts.getOrNull(index)
                        if (verdict?.answer != null) {
                            applyVerdict(question, verdict, mode)
                            ok++
                        } else {
                            fail++
                        }
                        done++
                    }
                } else {
                    batch.forEach {
                        fail++
                        done++
                    }
                }
                val current = jobDao.get(bankId) ?: GenerateJob(bankId = bankId)
                if (current.stage == "CANCELED") throw CancellationException("用户已取消生成")
                val hitText = Cost.hitRateOrNull(usage.hit, usage.miss)?.let { " · 命中 $it%" }.orEmpty()
                jobDao.upsert(
                    current.copy(
                        stage = "RUNNING",
                        forceAll = mode == GenerateMode.REGENERATE_ALL,
                        total = targets.size,
                        done = done,
                        ok = ok,
                        fail = fail,
                        cacheHitTokens = baseHit + usage.hit,
                        cacheMissTokens = baseMiss + usage.miss,
                        outputTokens = baseOut + usage.out,
                        message = "已完成 $done/${targets.size} 题$hitText",
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }

            currentCoroutineContext().ensureActive()
            val current = jobDao.get(bankId) ?: GenerateJob(bankId = bankId)
            if (current.stage == "CANCELED") throw CancellationException("用户已取消生成")
            val costYuan = Cost.yuan(usage.hit, usage.miss, usage.out, primary.model)
            val hitRateText = Cost.hitRateOrNull(usage.hit, usage.miss)
                ?.let { " · 缓存命中 $it%" }
                ?: " · 缓存命中 —（首轮无缓存可命中）"
            jobDao.upsert(
                current.copy(
                    stage = "DONE",
                    forceAll = mode == GenerateMode.REGENERATE_ALL,
                    total = targets.size,
                    done = done,
                    ok = ok,
                    fail = fail,
                    cacheHitTokens = baseHit + usage.hit,
                    cacheMissTokens = baseMiss + usage.miss,
                    outputTokens = baseOut + usage.out,
                    message = "完成：成功 $ok，失败 $fail$hitRateText" +
                        costYuan?.let { " · 参考成本 ${Cost.format(it)} 元" }.orEmpty(),
                    errorMessage = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
        } catch (e: CancellationException) {
            if (!closed.get()) {
                withContext(NonCancellable) { markCanceled(bankId, baseHit, baseMiss, baseOut, usage) }
            }
            throw e
        } catch (e: Exception) {
            if (!closed.get()) {
                withContext(NonCancellable) { markFailed(bankId, e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    private suspend fun recordUsages(taskId: String, usages: List<ProviderUsage>, acc: UsageAcc) {
        usages.forEach { item ->
            val usage = item.usage
            acc.add(usage)
            val hit = usage.normalizedCacheHit().toLong()
            val miss = if (usage.cacheMissTokens > 0) usage.cacheMissTokens.toLong()
            else (usage.promptTokens - hit).coerceAtLeast(0).toLong()
            if (hit == 0L && miss == 0L && usage.completionTokens == 0) return@forEach
            runCatching {
                aiUsageDao.insert(
                    AiUsageRecord(
                        callId = UUID.randomUUID().toString(),
                        taskId = taskId,
                        providerId = item.provider.id,
                        providerName = item.provider.name,
                        model = item.provider.model,
                        category = AiUsageCategory.ANSWER_GENERATE.name,
                        cacheHitTokens = hit,
                        cacheMissTokens = miss,
                        outputTokens = usage.completionTokens.toLong()
                    )
                )
            }
        }
    }

    private suspend fun applyVerdict(question: Question, verdict: AggregatedVerdict, mode: GenerateMode) {
        val rawAnswer = verdict.answer?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val aiAnswer = if (question.type == QuestionType.JUDGE) {
            JudgeOptions.letterFor(rawAnswer) ?: rawAnswer
        } else {
            rawAnswer
        }
        val bankAnswer = question.answer?.trim()?.takeIf { it.isNotEmpty() }
        val match = bankAnswer != null && AnswerGenerator.answersMatch(bankAnswer, aiAnswer, question.type)
        bankRepo.updateQuestion(
            question.copy(
                answer = bankAnswer ?: aiAnswer,
                aiAnswer = aiAnswer,
                answerVerified = match,
                analysis = verdict.analysis?.trim()?.takeIf { it.isNotEmpty() } ?: question.analysis,
                aiGenerated = true,
                minimalSolved = mode == GenerateMode.MINIMAL,
                confidence = verdict.confidence,
                agreement = verdict.agreement,
                originalAnswer = if (bankAnswer != null && !match) bankAnswer else null,
                dissentJson = verdict.dissents.takeIf { it.isNotEmpty() }?.let(JsonCodec::encodeDissent)
            )
        )
    }

    private suspend fun markCanceledIfRunning(bankId: Long) {
        val current = runCatching { jobDao.get(bankId) }.getOrNull() ?: return
        if (current.stage == "RUNNING") {
            jobDao.upsert(
                current.copy(
                    stage = "CANCELED",
                    message = "已取消（进度已保留）",
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    private suspend fun markCanceled(
        bankId: Long,
        baseHit: Long,
        baseMiss: Long,
        baseOut: Long,
        usage: UsageAcc
    ) {
        val current = runCatching { jobDao.get(bankId) }.getOrNull() ?: GenerateJob(bankId = bankId)
        if (current.stage == "DONE") return
        jobDao.upsert(
            current.copy(
                stage = "CANCELED",
                cacheHitTokens = baseHit + usage.hit,
                cacheMissTokens = baseMiss + usage.miss,
                outputTokens = baseOut + usage.out,
                message = "已取消（进度已保留）",
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private suspend fun markFailed(bankId: Long, message: String) {
        val current = runCatching { jobDao.get(bankId) }.getOrNull() ?: GenerateJob(bankId = bankId)
        if (current.stage == "CANCELED" || current.stage == "DONE") return
        jobDao.upsert(
            current.copy(
                stage = "FAILED",
                errorMessage = message,
                message = message,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private fun generatorLabel(primary: String, others: Int): String =
        if (others > 0) "$primary +${others}部交叉验证" else primary
}
