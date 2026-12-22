package com.examhelper.shua

import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.QuestionOption
import com.examhelper.shua.ui.study.StudyController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StudyControllerTest {
    private lateinit var tempDir: File
    private lateinit var container: AppContainer
    private var now: Long = 1_700_000_000_000L

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("shua-study-controller-test").toFile()
        container = AppContainer(tempDir)
    }

    @AfterTest
    fun tearDown() {
        runCatching { container.close() }
        tempDir.deleteRecursively()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.newController(): StudyController = StudyController(
        bankRepo = container.bankRepo,
        studyRepo = container.studyRepo,
        settingsStore = container.settings,
        llmClient = container.llmClient,
        providerDao = container.db.providerDao(),
        recordDao = container.db.recordDao(),
        dispatcher = UnconfinedTestDispatcher(testScheduler),
        clock = { now }
    )

    private suspend fun TestScope.awaitTrue(
        message: String,
        timeoutMs: Long = 5_000L,
        condition: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            testScheduler.runCurrent()
            if (condition()) return
            if (System.currentTimeMillis() >= deadline) break
            Thread.sleep(5)
        }
        testScheduler.runCurrent()
        assertTrue(condition(), "等待超时：$message")
    }

    private fun choiceOptions(): String = JsonCodec.encodeOptions(
        listOf(
            QuestionOption("A", "甲"),
            QuestionOption("B", "乙"),
            QuestionOption("C", "丙"),
            QuestionOption("D", "丁")
        )
    )

    private suspend fun insertQuestion(
        bankId: Long,
        order: Int,
        type: QuestionType = QuestionType.SINGLE,
        stem: String = "题干 $order",
        optionsJson: String? = choiceOptions(),
        answer: String? = "A"
    ): Long = container.db.questionDao().insertAll(
        listOf(
            com.examhelper.shua.data.db.Question(
                bankId = bankId,
                orderInBank = order,
                type = type,
                stem = stem,
                optionsJson = optionsJson,
                answer = answer,
                createdAt = now + order
            )
        )
    ).single()

    private suspend fun createBank(name: String = "测试题库"): Long =
        container.db.bankDao().insert(QuestionBank(name = name, updatedAt = now))

    private suspend fun TestScope.awaitSession(bankId: Long, controller: StudyController) {
        awaitTrue("会话加载完成") {
            val s = controller.state.value
            !s.loading && s.bankId == bankId && s.session != null
        }
    }

    @Test
    fun loadSessionPopulatesQueueFromBankQuestions() = runTest {
        val bankId = createBank("内科学")
        val q0 = insertQuestion(bankId, 0, stem = "第一题")
        val q1 = insertQuestion(bankId, 1, stem = "第二题")
        val q2 = insertQuestion(bankId, 2, stem = "第三题")
        val controller = newController()
        try {
            controller.loadSession(bankId, StudyMode.STANDARD)
            awaitSession(bankId, controller)

            val state = controller.state.value
            assertEquals("内科学", state.bankName)
            assertEquals(StudyMode.STANDARD, state.mode)
            assertEquals(listOf(q0, q1, q2), state.queueQuestionIds)
            assertEquals(q0, state.session?.question?.id)
            assertEquals(3, state.session?.total)
            assertEquals(1, state.session?.indexInQueue)
            assertEquals(3, controller.sessionQueue.size)
            assertEquals(0, controller.currentCursor)
            assertFalse(state.answered)
            assertFalse(state.revealed)
            assertTrue(state.answeredQuestionIds.isEmpty())
            assertEquals("未配置模型", state.askModelName)
        } finally {
            controller.dispose()
        }
    }
    @Test
    fun selectOptionAndSubmitAnswerHandleCorrectWrongAndNoReferenceAnswer() = runTest {
        val bankId = createBank("作答测试")
        val qCorrect = insertQuestion(bankId, 0, stem = "单选-答对", answer = "B")
        val qWrong = insertQuestion(bankId, 1, stem = "单选-答错", answer = "B")
        val qNoRef = insertQuestion(bankId, 2, stem = "单选-无参考答案", answer = null)
        val qMulti = insertQuestion(bankId, 3, type = QuestionType.MULTIPLE, stem = "多选", answer = "AC")
        val controller = newController()
        try {
            controller.loadSession(bankId, StudyMode.STANDARD)
            awaitSession(bankId, controller)

            // 单选答对：selectOption 立即判分
            controller.selectOption("B")
            var state = controller.state.value
            assertTrue(state.answered)
            assertEquals(true, state.correct)
            assertEquals(setOf("B"), state.selected)
            assertTrue(state.revealed)
            assertEquals(setOf(qCorrect), state.correctQuestionIds)
            assertTrue(state.wrongQuestionIds.isEmpty())
            assertEquals(1, state.correctStreak)
            assertEquals(0, state.roundWrongCount)

            controller.next()
            assertEquals(qWrong, controller.state.value.session?.question?.id)

            // 单选答错：小写输入规范化，记入本轮错题
            controller.selectOption("a")
            state = controller.state.value
            assertTrue(state.answered)
            assertEquals(false, state.correct)
            assertEquals(0, state.correctStreak)
            assertEquals(1, state.roundWrongCount)
            assertEquals(setOf(qWrong), state.wrongQuestionIds)
            awaitTrue("错题记录写入") { container.db.recordDao().getWrong(qWrong) != null }
            assertNotNull(container.db.recordDao().latestAttempt(qWrong))

            controller.next()
            assertEquals(qNoRef, controller.state.value.session?.question?.id)

            // 无参考答案：允许作答，但不判对错、不计错题、correctKnown=false
            controller.selectOption("A")
            state = controller.state.value
            assertTrue(state.answered)
            assertNull(state.correct)
            assertTrue(state.revealed)
            assertEquals(1, state.roundWrongCount)
            assertEquals(setOf(qCorrect), state.correctQuestionIds)
            assertEquals(setOf(qWrong), state.wrongQuestionIds)
            assertEquals(setOf(qCorrect, qWrong, qNoRef), state.answeredQuestionIds)
            awaitTrue("无参考答案记录落库") { container.db.recordDao().latestAttempt(qNoRef) != null }
            val noRefAttempt = container.db.recordDao().latestAttempt(qNoRef)
            assertNotNull(noRefAttempt)
            assertFalse(noRefAttempt.correctKnown)
            assertFalse(noRefAttempt.correct)
            assertEquals("A", noRefAttempt.userAnswer)
            assertNull(container.db.recordDao().getWrong(qNoRef))

            controller.next()
            assertEquals(qMulti, controller.state.value.session?.question?.id)

            // 多选：selectOption 只切换选项，submitAnswer 才提交
            controller.selectOption("A")
            controller.selectOption("C")
            assertFalse(controller.state.value.answered)
            assertEquals(setOf("A", "C"), controller.state.value.selected)
            controller.submitAnswer()
            state = controller.state.value
            assertTrue(state.answered)
            assertEquals(true, state.correct)
            assertEquals(setOf(qCorrect, qMulti), state.correctQuestionIds)
            awaitTrue("多选作答落库") { container.db.recordDao().latestAttempt(qMulti) != null }
            val multiAttempt = container.db.recordDao().latestAttempt(qMulti)
            assertNotNull(multiAttempt)
            assertEquals("AC", multiAttempt.userAnswer)
            assertTrue(multiAttempt.correct)
            assertTrue(multiAttempt.correctKnown)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun nextPrevSeekNavigateAndRespectAnswerGate() = runTest {
        val bankId = createBank("导航测试")
        val ids = (0 until 4).map { insertQuestion(bankId, it, stem = "导航题$it") }
        val controller = newController()
        try {
            controller.loadSession(bankId, StudyMode.STANDARD)
            awaitSession(bankId, controller)

            assertEquals(ids[0], controller.state.value.session?.question?.id)
            assertEquals(1, controller.state.value.session?.indexInQueue)

            controller.next()
            assertEquals(ids[1], controller.state.value.session?.question?.id)
            assertEquals(2, controller.state.value.session?.indexInQueue)
            assertEquals(1, controller.currentCursor)

            controller.prev()
            assertEquals(ids[0], controller.state.value.session?.question?.id)
            assertEquals(0, controller.currentCursor)
            // 已在首题，prev 不越界
            controller.prev()
            assertEquals(0, controller.currentCursor)
            assertEquals(ids[0], controller.state.value.session?.question?.id)

            controller.seek(3)
            assertEquals(ids[3], controller.state.value.session?.question?.id)
            assertEquals(3, controller.currentCursor)
            assertEquals(4, controller.state.value.session?.indexInQueue)

            // 未作答时 next 不会越过最后一题进入完成页
            controller.next()
            assertEquals(ids[3], controller.state.value.session?.question?.id)
            assertFalse(controller.state.value.session?.finished == true)

            // seek 越界自动收敛
            controller.seek(99)
            assertEquals(ids[3], controller.state.value.session?.question?.id)
            controller.seek(-5)
            assertEquals(ids[0], controller.state.value.session?.question?.id)
            assertEquals(0, controller.currentCursor)

            // 跳回末题并作答后，next 进入完成页
            controller.seek(3)
            controller.selectOption("A")
            assertTrue(controller.state.value.answered)
            controller.next()
            val finished = controller.state.value.session
            assertNotNull(finished)
            assertTrue(finished.finished)
            assertNull(finished.question)
            assertEquals(4, finished.doneCount)
            assertEquals(5, finished.indexInQueue)
            assertEquals(4, finished.total)

            // prev 可从完成页回到末题
            controller.prev()
            assertEquals(ids[3], controller.state.value.session?.question?.id)
            assertEquals(3, controller.currentCursor)
            assertFalse(controller.state.value.session?.finished == true)
        } finally {
            controller.dispose()
        }
    }
    @Test
    fun brushRoundWrongStartsFilteredSubSession() = runTest {
        val bankId = createBank("错题重刷")
        val ids = (0 until 3).map { insertQuestion(bankId, it, stem = "重刷题$it") }
        val controller = newController()
        try {
            controller.loadSession(bankId, StudyMode.STANDARD)
            awaitSession(bankId, controller)

            // 第 1 题答错，第 2 题答对，第 3 题答错
            controller.selectOption("B")
            assertEquals(false, controller.state.value.correct)
            controller.next()
            controller.selectOption("A")
            assertEquals(true, controller.state.value.correct)
            controller.next()
            controller.selectOption("C")
            assertEquals(false, controller.state.value.correct)

            assertEquals(2, controller.state.value.roundWrongCount)
            assertFalse(controller.state.value.roundWrongOnly)
            awaitTrue("错题记录写入") {
                container.db.recordDao().getWrong(ids[0]) != null &&
                    container.db.recordDao().getWrong(ids[2]) != null
            }

            controller.brushRoundWrong()
            awaitTrue("进入错题重刷子会话") {
                val s = controller.state.value
                s.roundWrongOnly &&
                    s.queueQuestionIds == listOf(ids[0], ids[2]) &&
                    s.session?.question?.id == ids[0]
            }
            val brushed = controller.state.value
            assertTrue(brushed.roundWrongOnly)
            assertEquals(listOf(ids[0], ids[2]), brushed.queueQuestionIds)
            assertEquals(0, brushed.roundWrongCount)
            assertFalse(brushed.answered)
            assertNull(brushed.correct)
            assertEquals(2, brushed.session?.total)
            assertEquals(ids[0], brushed.session?.question?.id)

            // 子会话中答对第一题
            controller.selectOption("A")
            assertTrue(controller.state.value.answered)
            assertEquals(true, controller.state.value.correct)
            controller.next()
            assertEquals(ids[2], controller.state.value.session?.question?.id)

            // 子会话中再次答错：重新计入本轮错题，且仍处于「只刷错题」状态
            controller.selectOption("B")
            assertEquals(false, controller.state.value.correct)
            assertEquals(1, controller.state.value.roundWrongCount)
            assertTrue(controller.state.value.roundWrongOnly)
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun toggleFavoriteAndKillUpdateStateAndPersist() = runTest {
        val bankId = createBank("收藏与斩题")
        val qId = insertQuestion(bankId, 0, stem = "收藏题")
        val controller = newController()
        try {
            controller.loadSession(bankId, StudyMode.STANDARD)
            awaitSession(bankId, controller)
            assertFalse(controller.state.value.favorite)
            assertFalse(controller.state.value.killed)

            controller.toggleFavorite()
            awaitTrue("收藏生效") { controller.state.value.favorite }
            assertTrue(container.studyRepo.isFavorite(qId))
            assertFalse(container.studyRepo.isKilled(qId))

            controller.toggleFavorite()
            awaitTrue("取消收藏生效") { !controller.state.value.favorite }
            assertFalse(container.studyRepo.isFavorite(qId))

            controller.toggleKill()
            awaitTrue("斩题生效") { controller.state.value.killed }
            assertTrue(container.studyRepo.isKilled(qId))
            assertEquals(listOf(qId), container.db.recordDao().killedIds())

            controller.toggleKill()
            awaitTrue("恢复斩题生效") { !controller.state.value.killed }
            assertFalse(container.studyRepo.isKilled(qId))
            assertTrue(container.db.recordDao().killedIds().isEmpty())
        } finally {
            controller.dispose()
        }
    }
    @Test
    fun notesAddEditDeletePersistWithTimestamps() = runTest {
        val bankId = createBank("笔记测试")
        val qId = insertQuestion(bankId, 0, stem = "笔记题")
        val controller = newController()
        try {
            controller.loadSession(bankId, StudyMode.STANDARD)
            awaitSession(bankId, controller)
            controller.pause()

            now = 1_700_000_100_000L
            controller.addNote(qId, "  第一条笔记  ")
            var state = controller.state.value
            assertEquals(1, state.notes.size)
            val first = state.notes.single()
            assertEquals("第一条笔记", first.content)
            assertEquals(now, first.createdAt)
            assertEquals("笔记已保存", state.toast)
            controller.clearToast()
            assertNull(controller.state.value.toast)

            // 空白内容不产生笔记
            controller.addNote(qId, "   ")
            assertEquals(1, controller.state.value.notes.size)

            now = 1_700_000_160_000L
            controller.addNote(qId, "第二条笔记")
            assertEquals(2, controller.state.value.notes.size)
            assertEquals(listOf("第一条笔记", "第二条笔记"), controller.state.value.notes.map { it.content })
            assertEquals(now, controller.state.value.notes[1].createdAt)
            val secondId = controller.state.value.notes[1].id

            awaitTrue("笔记落库") {
                JsonCodec.decodeNotes(container.db.questionDao().getById(qId)?.notesJson).size == 2
            }

            // 编辑：内容更新，时间戳保持
            now = 1_700_000_220_000L
            controller.updateNote(qId, first.id, "第一条笔记（修订）")
            state = controller.state.value
            assertEquals(2, state.notes.size)
            val edited = state.notes.first { it.id == first.id }
            assertEquals("第一条笔记（修订）", edited.content)
            assertEquals(first.createdAt, edited.createdAt)
            assertEquals("笔记已更新", state.toast)
            awaitTrue("笔记编辑落库") {
                val persisted = JsonCodec.decodeNotes(container.db.questionDao().getById(qId)?.notesJson)
                persisted.size == 2 && persisted.any { it.id == first.id && it.content == "第一条笔记（修订）" }
            }

            // 删除
            controller.deleteNote(qId, secondId)
            state = controller.state.value
            assertEquals(1, state.notes.size)
            assertEquals(first.id, state.notes.single().id)
            assertEquals("笔记已删除", state.toast)
            awaitTrue("笔记删除落库") {
                val persisted = JsonCodec.decodeNotes(container.db.questionDao().getById(qId)?.notesJson)
                persisted.size == 1 && persisted.single().id == first.id
            }
        } finally {
            controller.dispose()
        }
    }

    @Test
    fun streakMilestonesAndShieldProtectLongStreak() = runTest {
        val bankId = createBank("连对与护盾")
        val ids = (0 until 12).map { insertQuestion(bankId, it, stem = "连对题$it") }
        val controller = newController()
        try {
            controller.loadSession(bankId, StudyMode.STANDARD)
            awaitSession(bankId, controller)
            assertTrue(controller.state.value.streakRewardEnabled)

            // 前 10 题全对：第 3 / 5 / 10 题触发里程碑，第 10 题后护盾就绪
            for (i in 0 until 10) {
                assertEquals(ids[i], controller.state.value.session?.question?.id, "第 ${i + 1} 题题号")
                controller.selectOption("A")
                val state = controller.state.value
                assertTrue(state.answered, "第 ${i + 1} 题应已作答")
                assertEquals(true, state.correct, "第 ${i + 1} 题应判对")
                val streak = i + 1
                assertEquals(streak, state.correctStreak)
                val expectedMilestone = when {
                    streak == 3 -> 3
                    streak % 5 == 0 -> streak
                    else -> null
                }
                assertEquals(expectedMilestone, state.streakMilestone, "第 $streak 题连对里程碑")
                assertFalse(state.streakPaused)
                assertEquals(streak >= StudyController.STREAK_GRACE_THRESHOLD, state.streakShieldReady)
                controller.next()
            }
            assertEquals(10, StudyController.STREAK_GRACE_THRESHOLD)

            // 第 11 题答错：护盾生效，连对暂停而不是清零
            assertEquals(ids[10], controller.state.value.session?.question?.id)
            controller.selectOption("B")
            val paused = controller.state.value
            assertEquals(false, paused.correct)
            assertEquals(0, paused.correctStreak)
            assertTrue(paused.streakPaused)
            assertFalse(paused.streakShieldReady)
            assertNull(paused.streakMilestone)
            assertEquals(1, paused.roundWrongCount)

            // 第 12 题答对：从暂停处续上（10 + 1），护盾需要重新蓄满
            controller.next()
            assertEquals(ids[11], controller.state.value.session?.question?.id)
            controller.selectOption("A")
            val resumed = controller.state.value
            assertEquals(true, resumed.correct)
            assertEquals(11, resumed.correctStreak)
            assertFalse(resumed.streakPaused)
            assertFalse(resumed.streakShieldReady)

            awaitTrue("作答记录全部落库") { container.db.recordDao().attemptsByBank(bankId).size == 12 }
            val attempts = container.db.recordDao().attemptsByBank(bankId)
            assertEquals(11, attempts.count { it.correct && it.correctKnown })
            assertEquals(1, attempts.count { !it.correct && it.correctKnown })
        } finally {
            controller.dispose()
        }
    }
}