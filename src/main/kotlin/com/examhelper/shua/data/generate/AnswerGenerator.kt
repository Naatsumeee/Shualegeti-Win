package com.examhelper.shua.data.generate

import com.examhelper.shua.data.db.LlmProvider
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.llm.AiUsageCategory
import com.examhelper.shua.data.llm.AiUsageContext
import com.examhelper.shua.data.llm.ChatUsage
import com.examhelper.shua.data.llm.LlmClient
import com.examhelper.shua.data.llm.Prompts
import com.examhelper.shua.data.llm.ReasoningEffort
import com.examhelper.shua.data.model.DissentEntry
import com.examhelper.shua.data.model.JudgeOptions
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.parse.LlmQuestionParser
import com.examhelper.shua.data.repo.StudyRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

data class AggregatedVerdict(
    val answer: String? = null,
    val analysis: String? = null,
    val confidence: Int? = null,
    val agreement: String? = null,
    val dissents: List<DissentEntry> = emptyList()
)

data class ProviderUsage(
    val provider: LlmProvider,
    val usage: ChatUsage
)

data class GenerationOutcome(
    val verdicts: List<AggregatedVerdict>,
    val usages: List<ProviderUsage>
)

class UsageAcc {
    var hit: Long = 0L
        private set
    var miss: Long = 0L
        private set
    var out: Long = 0L
        private set

    fun add(usage: ChatUsage) {
        val h = usage.normalizedCacheHit().toLong()
        hit += h
        miss += if (usage.cacheMissTokens > 0) usage.cacheMissTokens.toLong()
        else (usage.promptTokens - h).coerceAtLeast(0).toLong()
        out += usage.completionTokens.toLong()
    }
}

class AnswerGenerator(
    private val llmClient: LlmClient,
    private val systemPrompt: String = Prompts.ANSWER_DEFAULT,
    private val reasoningEffort: ReasoningEffort? = null,
    private val usageTaskId: String = "generate:${UUID.randomUUID()}"
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private data class RawResult(
        val answer: String?,
        val analysis: String?,
        val confidence: Int?
    )

    private data class ProviderAnswer(
        val provider: LlmProvider,
        val results: Map<Int, RawResult>,
        val usage: ChatUsage
    )

    suspend fun aggregateBatch(
        batch: List<Question>,
        primary: LlmProvider,
        others: List<LlmProvider> = emptyList()
    ): GenerationOutcome = coroutineScope {
        if (batch.isEmpty()) return@coroutineScope GenerationOutcome(emptyList(), emptyList())

        val userPrompt = buildBatchPrompt(batch)
        val secondaryPrompt = if (
            systemPrompt == Prompts.ANSWER_DEFAULT || systemPrompt == Prompts.ANSWER_MINIMAL
        ) {
            Prompts.ANSWER_SECONDARY
        } else {
            systemPrompt
        }

        val primaryCall = async { safeCall { call(primary, systemPrompt, userPrompt) } }
        val otherCalls = others
            .filter { it.id != primary.id }
            .map { provider -> async { safeCall { call(provider, secondaryPrompt, userPrompt) } } }
        val primaryAnswer = primaryCall.await()
        val otherAnswers = otherCalls.awaitAll().filterNotNull()
        val answers = listOfNotNull(primaryAnswer) + otherAnswers
        val usages = answers.map { ProviderUsage(it.provider, it.usage) }
        val base = primaryAnswer?.takeIf { it.results.isNotEmpty() }
            ?: otherAnswers.firstOrNull { it.results.isNotEmpty() }
        if (base == null) {
            return@coroutineScope GenerationOutcome(
                verdicts = List(batch.size) { AggregatedVerdict() },
                usages = usages
            )
        }

        val verdicts = batch.mapIndexed { index, question ->
            val key = index + 1
            val voters = answers.mapNotNull { answer ->
                answer.results[key]?.let { raw ->
                    val normalized = normalizeAnswer(raw.answer, question.type)
                    if (normalized == null) null else Triple(answer.provider, raw, normalized)
                }
            }
            val chosen = voters.firstOrNull { it.first.id == base.provider.id } ?: voters.firstOrNull()
            if (chosen == null) {
                AggregatedVerdict()
            } else {
                val chosenAnswer = chosen.third
                val dissents = voters
                    .filter { it.first.id != chosen.first.id && !answersMatch(chosenAnswer, it.third, question.type) }
                    .map { (provider, raw, answer) ->
                        DissentEntry(
                            provider = provider.name,
                            answer = answer,
                            analysis = raw.analysis,
                            selfConfidence = raw.confidence
                        )
                    }
                val agreeCount = voters.count { answersMatch(chosenAnswer, it.third, question.type) }
                AggregatedVerdict(
                    answer = chosenAnswer,
                    analysis = chosen.second.analysis?.trim()?.takeIf { it.isNotEmpty() }
                        ?: voters.firstNotNullOfOrNull { it.second.analysis?.trim()?.takeIf { text -> text.isNotEmpty() } },
                    confidence = chosen.second.confidence,
                    agreement = if (voters.size >= 2) "$agreeCount/${voters.size} 部一致" else null,
                    dissents = dissents
                )
            }
        }
        GenerationOutcome(verdicts, usages)
    }

    private suspend fun safeCall(block: suspend () -> ProviderAnswer): ProviderAnswer? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    private suspend fun call(
        provider: LlmProvider,
        prompt: String,
        userPrompt: String
    ): ProviderAnswer {
        val result = llmClient.chatWithUsage(
            provider = provider,
            systemPrompt = prompt,
            userPrompt = userPrompt,
            jsonMode = true,
            temperature = provider.temperature.toDouble(),
            maxTokens = MAX_TOKENS,
            reasoningEffort = reasoningEffort,
            usageContext = AiUsageContext(AiUsageCategory.ANSWER_GENERATE, usageTaskId)
        )
        return ProviderAnswer(provider, parseResults(result.content), result.usage)
    }

    private fun parseResults(content: String): Map<Int, RawResult> {
        val cleaned = LlmQuestionParser.stripCodeFence(content)
        val start = cleaned.indexOfFirst { it == '{' || it == '[' }
        val end = maxOf(cleaned.lastIndexOf('}'), cleaned.lastIndexOf(']'))
        if (start < 0 || end <= start) return emptyMap()
        val element = runCatching { json.parseToJsonElement(cleaned.substring(start, end + 1)) }.getOrNull()
            ?: return emptyMap()
        val array = when (element) {
            is JsonArray -> element
            is JsonObject -> (element["results"] as? JsonArray) ?: (element["questions"] as? JsonArray)
            else -> null
        } ?: return emptyMap()
        val out = LinkedHashMap<Int, RawResult>()
        array.forEachIndexed { index, item ->
            val obj = item as? JsonObject ?: return@forEachIndexed
            val number = (obj["i"] ?: obj["index"] ?: obj["number"])
                ?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: (index + 1)
            out[number] = RawResult(
                answer = obj["answer"]?.jsonPrimitive?.contentOrNull,
                analysis = obj["analysis"]?.jsonPrimitive?.contentOrNull,
                confidence = obj["confidence"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
            )
        }
        return out
    }

    private fun buildBatchPrompt(batch: List<Question>): String = buildString {
        appendLine("请逐题作答以下 ${batch.size} 道题：")
        appendLine()
        batch.forEachIndexed { index, question ->
            appendLine("【${index + 1}】题型：${typeLabel(question.type, question.subtype)}")
            question.sharedStem?.trim()?.takeIf { it.isNotEmpty() }?.let { appendLine("共用题干：$it") }
            val sharedOptions = JsonCodec.decodeOptions(question.sharedOptionsJson)
            if (sharedOptions.isNotEmpty()) {
                appendLine("共用选项：")
                sharedOptions.forEach { appendLine("${it.key}. ${it.text}") }
            }
            appendLine("题干：${question.stem}")
            val options = JsonCodec.decodeOptions(question.optionsJson)
            if (options.isNotEmpty()) {
                appendLine("选项：")
                options.forEach { appendLine("${it.key}. ${it.text}") }
            }
            appendLine()
        }
    }

    private fun typeLabel(type: QuestionType, subtype: String?): String {
        val base = when (type) {
            QuestionType.SINGLE -> "单选题"
            QuestionType.MULTIPLE -> "多选题"
            QuestionType.JUDGE -> "判断题"
            QuestionType.FILL -> "填空题"
            QuestionType.SHORT_ANSWER -> "简答题"
            QuestionType.TERM -> "名词解释"
        }
        return if (subtype.isNullOrBlank()) base else "$base/$subtype"
    }

    private fun normalizeAnswer(raw: String?, type: QuestionType): String? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when (type) {
            QuestionType.JUDGE -> JudgeOptions.letterFor(text) ?: text
            QuestionType.SINGLE -> {
                val letters = Regex("[A-Za-z]").findAll(text).map { it.value.uppercase() }.joinToString("")
                letters.take(1).ifEmpty { text }
            }
            QuestionType.MULTIPLE -> {
                val leading = Regex("^[A-Za-z\\s,，、]+").find(text)?.value.orEmpty()
                val letters = leading.filter { it in 'A'..'Z' || it in 'a'..'z' }.uppercase()
                letters.ifEmpty { text.uppercase() }
            }
            else -> text
        }
    }

    companion object {
        const val BATCH_SIZE = 8
        const val PRIMARY_TIMEOUT_MS = 180_000L
        const val MAX_TOKENS = 8192

        fun answersMatch(first: String?, second: String?, type: QuestionType): Boolean {
            val left = first?.trim().orEmpty()
            val right = second?.trim().orEmpty()
            if (left.isEmpty() || right.isEmpty()) return false
            if (type == QuestionType.JUDGE) {
                val leftLetter = JudgeOptions.letterFor(left)
                val rightLetter = JudgeOptions.letterFor(right)
                if (leftLetter != null && rightLetter != null) return leftLetter == rightLetter
            }
            if (StudyRepository.normalizeText(left) == StudyRepository.normalizeText(right)) return true
            return when (type) {
                QuestionType.SINGLE, QuestionType.MULTIPLE, QuestionType.JUDGE -> {
                    val leftLetters = left.uppercase().filter { it in 'A'..'Z' }.toSet()
                    val rightLetters = right.uppercase().filter { it in 'A'..'Z' }.toSet()
                    leftLetters.isNotEmpty() && leftLetters == rightLetters
                }
                else -> false
            }
        }
    }
}
