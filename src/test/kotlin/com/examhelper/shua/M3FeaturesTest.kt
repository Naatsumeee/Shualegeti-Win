package com.examhelper.shua

import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.WrongRecord
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.QuestionOption
import com.examhelper.shua.ui.exam.ExamChapterStat
import com.examhelper.shua.ui.exam.formatExamTime
import com.examhelper.shua.ui.exam.gradeExam
import com.examhelper.shua.ui.stats.buildHeatmapCells
import com.examhelper.shua.ui.wrongbook.WrongBookTab
import com.examhelper.shua.ui.wrongbook.filterWrongEntries
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class M3FeaturesTest {

    private val defaultOptions = listOf(
        QuestionOption("A", "选项A"),
        QuestionOption("B", "选项B"),
        QuestionOption("C", "选项C"),
        QuestionOption("D", "选项D")
    )

    private fun question(
        id: Long,
        bankId: Long = 1L,
        orderInBank: Int = id.toInt(),
        chapter: String? = "第一章",
        type: QuestionType = QuestionType.SINGLE,
        stem: String = "题目 $id",
        options: List<QuestionOption>? = defaultOptions,
        answer: String? = "A"
    ): Question = Question(
        id = id,
        bankId = bankId,
        orderInBank = orderInBank,
        chapter = chapter,
        type = type,
        stem = stem,
        optionsJson = options?.let { JsonCodec.encodeOptions(it) },
        answer = answer
    )

    private fun wrongRecord(
        questionId: Long,
        bankId: Long = 1L,
        mastered: Boolean = false,
        flagged: Boolean = false
    ): WrongRecord = WrongRecord(
        questionId = questionId,
        bankId = bankId,
        wrongCount = 1,
        mastered = mastered,
        flagged = flagged
    )

    // ---------- WrongBookView: filterWrongEntries ----------

    @Test
    fun filterWrongEntriesExcludesArchivedBanksAndMissingRows() {
        val banks = listOf(
            QuestionBank(id = 1L, name = "活动题库"),
            QuestionBank(id = 2L, name = "归档题库", archived = true),
            QuestionBank(id = 3L, name = "归档组子题库", groupId = 2L),
            QuestionBank(id = 9L, name = "活动题库组", isGroup = true),
            QuestionBank(id = 4L, name = "活动组子题库", groupId = 9L)
        )
        val questions = listOf(
            question(id = 1L, bankId = 1L),
            question(id = 2L, bankId = 2L),
            question(id = 3L, bankId = 3L),
            question(id = 4L, bankId = 4L, chapter = "第二章"),
            question(id = 5L, bankId = 1L),
            question(id = 6L, bankId = 1L),
            question(id = 7L, bankId = 4L, chapter = "第二章"),
            question(id = 8L, bankId = 77L)
        ).associateBy { it.id }
        val records = listOf(
            wrongRecord(1L, bankId = 1L),
            wrongRecord(2L, bankId = 2L),
            wrongRecord(3L, bankId = 3L),
            wrongRecord(4L, bankId = 4L, mastered = true, flagged = true),
            wrongRecord(999L, bankId = 1L),
            wrongRecord(5L, bankId = 1L, flagged = true),
            wrongRecord(8L, bankId = 77L),
            wrongRecord(6L, bankId = 1L, mastered = true),
            wrongRecord(7L, bankId = 4L)
        )

        val all = filterWrongEntries(records, questions, banks, WrongBookTab.ALL)
        assertEquals(listOf(1L, 4L, 5L, 6L, 7L), all.map { it.question.id })
        assertEquals(listOf(1L, 4L, 1L, 1L, 4L), all.map { it.bank.id })
        assertEquals(listOf(1L, 4L, 5L, 6L, 7L), all.map { it.record.questionId })

        val wrong = filterWrongEntries(records, questions, banks, WrongBookTab.WRONG)
        assertEquals(listOf(1L, 5L, 7L), wrong.map { it.question.id })

        val mastered = filterWrongEntries(records, questions, banks, WrongBookTab.MASTERED)
        assertEquals(listOf(4L, 6L), mastered.map { it.question.id })

        val flagged = filterWrongEntries(records, questions, banks, WrongBookTab.FLAGGED)
        assertEquals(listOf(4L, 5L), flagged.map { it.question.id })
    }

    @Test
    fun filterWrongEntriesRespectsSelectedBank() {
        val banks = listOf(
            QuestionBank(id = 1L, name = "活动题库"),
            QuestionBank(id = 2L, name = "归档题库", archived = true),
            QuestionBank(id = 3L, name = "归档组子题库", groupId = 2L),
            QuestionBank(id = 4L, name = "活动组子题库", groupId = 9L),
            QuestionBank(id = 9L, name = "活动题库组", isGroup = true)
        )
        val questions = listOf(
            question(id = 1L, bankId = 1L),
            question(id = 2L, bankId = 2L),
            question(id = 3L, bankId = 3L),
            question(id = 4L, bankId = 4L),
            question(id = 5L, bankId = 1L)
        ).associateBy { it.id }
        val records = listOf(
            wrongRecord(1L, bankId = 1L),
            wrongRecord(2L, bankId = 2L),
            wrongRecord(3L, bankId = 3L),
            wrongRecord(4L, bankId = 4L),
            wrongRecord(5L, bankId = 1L, mastered = true)
        )

        assertEquals(
            listOf(1L, 5L),
            filterWrongEntries(records, questions, banks, WrongBookTab.ALL, selectedBankId = 1L).map { it.question.id }
        )
        assertEquals(
            listOf(1L),
            filterWrongEntries(records, questions, banks, WrongBookTab.WRONG, selectedBankId = 1L).map { it.question.id }
        )
        assertEquals(
            listOf(4L),
            filterWrongEntries(records, questions, banks, WrongBookTab.ALL, selectedBankId = 4L).map { it.question.id }
        )
        assertTrue(filterWrongEntries(records, questions, banks, WrongBookTab.ALL, selectedBankId = 2L).isEmpty())
        assertTrue(filterWrongEntries(records, questions, banks, WrongBookTab.ALL, selectedBankId = 3L).isEmpty())
        assertTrue(filterWrongEntries(records, questions, banks, WrongBookTab.ALL, selectedBankId = 99L).isEmpty())
    }

    // ---------- StatsView: buildHeatmapCells ----------

    @Test
    fun buildHeatmapCellsMapsWeeksCountsLevelsAndFutureDays() {
        val today = LocalDate.of(2026, 12, 23) // 周三
        val heat = mapOf(
            "2026-12-13" to 99, // 范围外
            "2026-12-14" to 1,
            "2026-12-15" to 9,
            "2026-12-16" to 10,
            "2026-12-17" to 39,
            "2026-12-18" to 40,
            "2026-12-22" to -5,
            "2026-12-23" to 7,
            "2026-12-24" to 5, // 未来日期
            "2026-12-27" to 50 // 未来日期
        )

        val cells = buildHeatmapCells(heat, weeks = 2, today = today)
        assertEquals(14, cells.size)
        assertEquals("2026-12-14", cells.first().dayKey)
        assertEquals("2026-12-27", cells.last().dayKey)
        assertEquals((0 until 14).map { it / 7 }, cells.map { it.weekIndex })
        assertEquals((0 until 14).map { it % 7 }, cells.map { it.dayIndex })
        assertEquals(cells.map { it.dayKey }.sorted(), cells.map { it.dayKey })

        val byDay = cells.associateBy { it.dayKey }
        assertFalse("2026-12-13" in byDay)

        fun assertCell(dayKey: String, count: Int, level: Int, future: Boolean) {
            val cell = byDay.getValue(dayKey)
            assertEquals(count, cell.count, "count @ $dayKey")
            assertEquals(level, cell.level, "level @ $dayKey")
            assertEquals(future, cell.isFuture, "isFuture @ $dayKey")
        }

        assertCell("2026-12-14", count = 1, level = 1, future = false)
        assertCell("2026-12-15", count = 9, level = 1, future = false)
        assertCell("2026-12-16", count = 10, level = 2, future = false)
        assertCell("2026-12-17", count = 39, level = 2, future = false)
        assertCell("2026-12-18", count = 40, level = 3, future = false)
        assertCell("2026-12-19", count = 0, level = 0, future = false)
        assertCell("2026-12-20", count = 0, level = 0, future = false)
        assertCell("2026-12-21", count = 0, level = 0, future = false)
        assertCell("2026-12-22", count = 0, level = 0, future = false)
        assertCell("2026-12-23", count = 7, level = 1, future = false)
        assertCell("2026-12-24", count = 0, level = 0, future = true)
        assertCell("2026-12-27", count = 0, level = 0, future = true)

        assertEquals(1, byDay.getValue("2026-12-21").weekIndex)
        assertEquals(0, byDay.getValue("2026-12-21").dayIndex)
        assertEquals(1, byDay.getValue("2026-12-23").weekIndex)
        assertEquals(2, byDay.getValue("2026-12-23").dayIndex)
    }

    @Test
    fun buildHeatmapCellsClampsWeeksAndStartsOnMonday() {
        val today = LocalDate.of(2026, 12, 23)

        val oneWeek = buildHeatmapCells(emptyMap(), weeks = 1, today = today)
        assertEquals(7, oneWeek.size)
        assertEquals("2026-12-21", oneWeek.first().dayKey)
        assertEquals("2026-12-27", oneWeek.last().dayKey)
        assertFalse(oneWeek[2].isFuture)
        assertTrue(oneWeek[3].isFuture)

        val zeroClamped = buildHeatmapCells(emptyMap(), weeks = 0, today = today)
        assertEquals(7, zeroClamped.size)
        assertEquals("2026-12-21", zeroClamped.first().dayKey)

        val maxClamped = buildHeatmapCells(emptyMap(), weeks = 100, today = today)
        assertEquals(53 * 7, maxClamped.size)
        assertEquals("2025-12-22", maxClamped.first().dayKey)
        assertEquals("2026-12-27", maxClamped.last().dayKey)
    }

    // ---------- ExamView: gradeExam / formatExamTime ----------

    @Test
    fun gradeExamGradesMixedTypesAndBuildsChapterBreakdown() {
        val questions = listOf(
            question(id = 1L, chapter = "第一章", type = QuestionType.SINGLE, answer = "A"),
            question(id = 2L, chapter = "第一章", type = QuestionType.SINGLE, answer = "B"),
            question(id = 3L, chapter = "第二章", type = QuestionType.MULTIPLE, answer = "ABD"),
            question(id = 4L, chapter = "第二章", type = QuestionType.JUDGE, options = null, answer = "对"),
            question(id = 5L, chapter = "第二章", type = QuestionType.JUDGE, options = null, answer = "错"),
            question(id = 6L, chapter = null, type = QuestionType.FILL, options = null, answer = "青霉素"),
            question(id = 7L, chapter = "   ", type = QuestionType.SHORT_ANSWER, options = null, answer = "简述要点"),
            question(id = 8L, chapter = "第三章", type = QuestionType.TERM, options = null, answer = "名词解释"),
            question(id = 9L, chapter = "第一章", type = QuestionType.SINGLE, answer = null)
        )
        val answers = mapOf(
            1L to "A",
            2L to "A",
            3L to "ABD",
            4L to "A",
            5L to "A",
            6L to " 青霉素 ",
            8L to "   ",
            9L to "A"
        )

        val grade = gradeExam(questions, answers)

        assertEquals(9, grade.total)
        assertEquals(7, grade.answered)
        assertEquals(4, grade.correct)
        assertEquals(44, grade.accuracyPercent)
        assertEquals(questions.map { it.id }, grade.userAnswers.keys.toList())
        assertEquals("A", grade.userAnswers[1L])
        assertEquals("", grade.userAnswers[7L])
        assertEquals("", grade.userAnswers[8L])
        assertEquals("青霉素", grade.userAnswers[6L])
        assertEquals(listOf(2L, 5L, 7L, 8L, 9L), grade.wrongQuestions.map { it.id })
        assertEquals(
            mapOf(
                1L to true,
                2L to false,
                3L to true,
                4L to true,
                5L to false,
                6L to true,
                7L to false,
                8L to false,
                9L to false
            ),
            grade.correctById
        )
        assertEquals(
            listOf(
                ExamChapterStat("第一章", 3, 1),
                ExamChapterStat("第二章", 3, 2),
                ExamChapterStat("未分章", 2, 1),
                ExamChapterStat("第三章", 1, 0)
            ),
            grade.chapterStats
        )
        assertEquals(listOf(33, 67, 50, 0), grade.chapterStats.map { it.accuracy })
    }

    @Test
    fun gradeExamHandlesEmptyInputAndRoundsAccuracy() {
        val empty = gradeExam(emptyList(), emptyMap())
        assertEquals(0, empty.total)
        assertEquals(0, empty.answered)
        assertEquals(0, empty.correct)
        assertEquals(0, empty.accuracyPercent)
        assertTrue(empty.chapterStats.isEmpty())
        assertTrue(empty.wrongQuestions.isEmpty())
        assertTrue(empty.userAnswers.isEmpty())
        assertTrue(empty.correctById.isEmpty())

        val questions = listOf(
            question(id = 11L, chapter = "单选章", type = QuestionType.SINGLE, answer = "A"),
            question(id = 12L, chapter = "单选章", type = QuestionType.SINGLE, answer = "B"),
            question(id = 13L, chapter = "单选章", type = QuestionType.SINGLE, answer = "C")
        )
        val grade = gradeExam(questions, mapOf(11L to "A", 12L to "B"))
        assertEquals(3, grade.total)
        assertEquals(2, grade.answered)
        assertEquals(2, grade.correct)
        assertEquals(67, grade.accuracyPercent)
        assertEquals(listOf(ExamChapterStat("单选章", 3, 2)), grade.chapterStats)
        assertEquals(67, grade.chapterStats.single().accuracy)
        assertEquals(listOf(13L), grade.wrongQuestions.map { it.id })
        assertFalse(grade.correctById.getValue(13L))
        assertTrue(grade.correctById.getValue(11L))
        assertTrue(grade.correctById.getValue(12L))
    }

    @Test
    fun formatExamTimeFormatsMinutesAndHours() {
        assertEquals("00:00", formatExamTime(0L))
        assertEquals("00:00", formatExamTime(-5L))
        assertEquals("00:59", formatExamTime(59L))
        assertEquals("01:00", formatExamTime(60L))
        assertEquals("59:59", formatExamTime(3599L))
        assertEquals("1:00:00", formatExamTime(3600L))
        assertEquals("1:01:01", formatExamTime(3661L))
    }
}
