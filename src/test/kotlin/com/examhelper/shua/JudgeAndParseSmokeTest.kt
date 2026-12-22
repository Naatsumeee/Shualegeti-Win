package com.examhelper.shua

import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.QuestionOption
import com.examhelper.shua.data.parse.OptionNormalizer
import com.examhelper.shua.data.parse.TextQuestionParser
import com.examhelper.shua.data.repo.StudyRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JudgeAndParseSmokeTest {

    private fun question(
        type: QuestionType,
        options: List<QuestionOption>,
        answer: String?
    ) = Question(
        bankId = 1L,
        orderInBank = 0,
        type = type,
        stem = "测试题",
        optionsJson = if (options.isEmpty()) null else JsonCodec.encodeOptions(options),
        answer = answer
    )

    @Test
    fun singleChoiceMatchesByLetterAndByContent() {
        val q = question(
            QuestionType.SINGLE,
            listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
            "B"
        )
        assertTrue(StudyRepository.judgeAnswer(q, "B"))
        assertTrue(StudyRepository.judgeAnswer(q, "乙"))
        assertTrue(StudyRepository.judgeAnswer(q, "B. 乙"))
        assertFalse(StudyRepository.judgeAnswer(q, "A"))
    }

    @Test
    fun multipleChoiceIgnoresLetterOrder() {
        val q = question(
            QuestionType.MULTIPLE,
            listOf(
                QuestionOption("A", "甲"),
                QuestionOption("B", "乙"),
                QuestionOption("C", "丙"),
                QuestionOption("D", "丁")
            ),
            "AC"
        )
        assertTrue(StudyRepository.judgeAnswer(q, "CA"))
        assertTrue(StudyRepository.judgeAnswer(q, "A,C"))
        assertFalse(StudyRepository.judgeAnswer(q, "A"))
    }

    @Test
    fun judgeQuestionAcceptsSynonymousTruthValuesWithoutOptions() {
        val q = question(QuestionType.JUDGE, emptyList(), "对")
        assertTrue(StudyRepository.judgeAnswer(q, "正确"))
        assertTrue(StudyRepository.judgeAnswer(q, "√"))
        assertTrue(StudyRepository.judgeAnswer(q, "A"))
        assertFalse(StudyRepository.judgeAnswer(q, "错"))
        assertFalse(StudyRepository.judgeAnswer(q, "错误"))
    }

    @Test
    fun optionNormalizerMergesDuplicatesDropsEmptyAndRemapsAnswer() {
        val raw = listOf(
            QuestionOption("A", "甲"),
            QuestionOption("A", "甲"),
            QuestionOption("", "空键"),
            QuestionOption("C", "乙"),
            QuestionOption("D", "   ")
        )
        val (normalized, answer) = OptionNormalizer.normalize(raw, "C")
        assertEquals(listOf("A" to "甲", "B" to "乙"), normalized.map { it.key to it.text })
        assertEquals("B", answer)
    }

    @Test
    fun optionNormalizerJoinsSplitDuplicateOption() {
        val raw = listOf(
            QuestionOption("A", "血压"),
            QuestionOption("A", "持续升高"),
            QuestionOption("B", "正常")
        )
        val (normalized, answer) = OptionNormalizer.normalize(raw, "A")
        assertEquals("血压持续升高", normalized.first().text)
        assertEquals("A", answer)
    }

    @Test
    fun textQuestionParserHandlesSimpleNumberedQuestion() {
        val text = """
            1. 关于高血压的描述，正确的是（ ）
            A. 血压持续升高
            B. 血压持续降低
            C. 血压保持正常
            答案：A
            解析：高血压表现为血压持续升高。
        """.trimIndent()

        val parsed = TextQuestionParser.parse(text)
        assertEquals(1, parsed.size)
        val q = parsed.first()
        assertEquals(QuestionType.SINGLE, q.type)
        assertTrue(q.stem.contains("高血压"))
        assertEquals(listOf("A", "B", "C"), q.options.map { it.key })
        assertEquals("血压持续升高", q.options.first().text)
        assertEquals("A", q.answer)
        assertNotNull(q.analysis)
        assertTrue(q.analysis!!.contains("持续升高"))
    }
}