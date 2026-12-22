package com.examhelper.shua

import com.examhelper.shua.data.db.AiPracticeQuestion
import com.examhelper.shua.data.db.AiPracticeSession
import com.examhelper.shua.data.db.AiUsageRecord
import com.examhelper.shua.data.db.AppDatabase
import com.examhelper.shua.data.db.AttemptRecord
import com.examhelper.shua.data.db.BalanceSnapshot
import com.examhelper.shua.data.db.FavoriteRecord
import com.examhelper.shua.data.db.GenerateJob
import com.examhelper.shua.data.db.ImportJob
import com.examhelper.shua.data.db.KillRecord
import com.examhelper.shua.data.db.KnowledgeBase
import com.examhelper.shua.data.db.KnowledgeLink
import com.examhelper.shua.data.db.KnowledgeNode
import com.examhelper.shua.data.db.KnowledgeStylePreset
import com.examhelper.shua.data.db.LlmProvider
import com.examhelper.shua.data.db.PomodoroSession
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.StudyDailyDuration
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.db.StudyProgress
import com.examhelper.shua.data.db.WrongRecord
import androidx.room.useWriterConnection
import com.examhelper.shua.data.db.withTransaction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AppDatabaseTest {
    private lateinit var tempDir: File
    private lateinit var db: AppDatabase

    private val expectedTables = setOf(
        "banks", "questions", "study_progress", "attempt_records", "wrong_records",
        "favorites", "kill_records", "llm_providers", "import_jobs", "generate_jobs",
        "balance_snapshots", "ai_usage_records", "study_daily_durations",
        "knowledge_bases", "knowledge_nodes", "knowledge_links", "knowledge_style_presets",
        "ai_practice_sessions", "ai_practice_questions", "pomodoro_sessions"
    )

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("shua-db-test").toFile()
        db = AppDatabase.open(File(tempDir, "test.db"))
    }

    @AfterTest
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun createsAllTwentyV25Tables() = runTest {
        val tables = db.useWriterConnection { transactor ->
            transactor.usePrepared("SELECT name FROM sqlite_master WHERE type = 'table'") { statement ->
                buildList {
                    while (statement.step()) add(statement.getText(0))
                }
            }
        }
        val userTables = tables.filterNot {
            it.startsWith("sqlite_") || it == "android_metadata" || it == "room_master_table"
        }.toSet()
        assertEquals(expectedTables, userTables)
    }

    @Test
    fun crudAndFlowQueriesWorkAcrossAllDaos() = runTest {
        val now = 1_700_000_000_000L
        val bankId = db.bankDao().insert(
            QuestionBank(
                name = "内科学",
                sourceFileName = "internal.txt",
                pinned = true,
                note = "测试题库",
                accentColor = 0xFFD97757,
                sortOrder = 3,
                updatedAt = now
            )
        )
        assertEquals("内科学", db.bankDao().observeAll().first().single().name)

        val questionIds = db.questionDao().insertAll(
            listOf(
                Question(
                    bankId = bankId,
                    orderInBank = 0,
                    chapter = "第一章",
                    type = QuestionType.SINGLE,
                    stem = "题干一",
                    optionsJson = """[{"key":"A","text":"甲"},{"key":"B","text":"乙"}]""",
                    answer = "B",
                    createdAt = now
                ),
                Question(
                    bankId = bankId,
                    orderInBank = 1,
                    type = QuestionType.JUDGE,
                    stem = "题干二",
                    answer = "A"
                )
            )
        )
        assertEquals(2, db.questionDao().getByBank(bankId).size)
        assertEquals(2, db.questionDao().observeByBank(bankId).first().size)
        assertEquals(2, db.questionDao().observeCountsByBank().first().single().cnt)

        db.progressDao().upsert(
            StudyProgress(
                bankId = bankId,
                mode = StudyMode.SEQUENTIAL,
                currentIndex = 2,
                updatedAt = now
            )
        )
        assertEquals(2, db.progressDao().get(bankId, StudyMode.SEQUENTIAL)?.currentIndex)
        assertEquals(2, db.progressDao().observe(bankId, StudyMode.SEQUENTIAL).first()?.currentIndex)

        db.recordDao().insertAttempt(
            AttemptRecord(
                bankId = bankId,
                questionId = questionIds[0],
                mode = StudyMode.SEQUENTIAL,
                userAnswer = "B",
                correct = true,
                durationMs = 1200L,
                answeredAt = now,
                correctKnown = true
            )
        )
        assertEquals(1, db.recordDao().observeTotalAttempts().first())
        assertEquals(1, db.recordDao().allAttempts().size)

        db.recordDao().upsertWrong(WrongRecord(questionId = questionIds[1], bankId = bankId, flagged = true, lastWrongAt = now))
        assertEquals(questionIds[1], db.recordDao().observeWrongBook().first().single().questionId)
        assertEquals(questionIds[1], db.recordDao().observeFlaggedWrong().first().single().questionId)
        db.recordDao().setFlagged(questionIds[1], false)
        db.recordDao().markMastered(questionIds[1])
        assertEquals(questionIds[1], db.recordDao().observeMasteredWrong().first().single().questionId)

        db.recordDao().addFavorite(FavoriteRecord(questionId = questionIds[0], bankId = bankId, createdAt = now))
        assertEquals(questionIds[0], db.recordDao().observeFavorites().first().single().questionId)
        assertNotNull(db.recordDao().getFavorite(questionIds[0]))
        db.recordDao().removeFavorite(questionIds[0])
        assertTrue(db.recordDao().observeFavorites().first().isEmpty())

        db.recordDao().addKill(KillRecord(questionId = questionIds[0], bankId = bankId, killedAt = now))
        assertEquals(questionIds[0], db.recordDao().observeKills().first().single().questionId)
        assertNotNull(db.recordDao().getKill(questionIds[0]))
        db.recordDao().removeKill(questionIds[0])
        assertTrue(db.recordDao().observeKills().first().isEmpty())

        val providerId = db.providerDao().insert(
            LlmProvider(
                name = "DeepSeek",
                baseUrl = "https://api.deepseek.com/v1",
                apiKey = "sk-test",
                model = "deepseek-chat",
                isPrimary = true,
                createdAt = now
            )
        )
        assertEquals(providerId, db.providerDao().getPrimary()?.id)
        assertEquals(1, db.providerDao().observeAll().first().size)
        assertEquals(1, db.providerDao().observeEnabled().first().size)

        db.importJobDao().upsert(ImportJob(id = "job-1", bankName = "内科学", sourceName = "a.pdf", createdAt = now, updatedAt = now))
        assertEquals("内科学", db.importJobDao().getById("job-1")?.bankName)
        assertEquals("job-1", db.importJobDao().observeAll().first().single().id)

        db.generateJobDao().upsert(GenerateJob(bankId = bankId, total = 2, updatedAt = now))
        assertEquals(2, db.generateJobDao().get(bankId)?.total)
        assertEquals(bankId, db.generateJobDao().observe(bankId).first()?.bankId)

        db.balanceSnapshotDao().insert(BalanceSnapshot(providerId = providerId, amount = 12.5, sampledAt = now))
        assertEquals(12.5, db.balanceSnapshotDao().latest(providerId)?.amount)
        assertEquals(1, db.balanceSnapshotDao().since(providerId, now - 1).size)

        db.aiUsageDao().insert(
            AiUsageRecord(
                callId = "call-1", taskId = "task-1", providerId = providerId,
                providerName = "DeepSeek", model = "deepseek-chat", category = "OTHER",
                cacheHitTokens = 10, cacheMissTokens = 20, outputTokens = 30, createdAt = now
            )
        )
        assertEquals("call-1", db.aiUsageDao().since(now - 1).single().callId)

        db.recordDao().upsertDailyDuration(StudyDailyDuration("2026-12-23", 60_000L, now))
        assertEquals(60_000L, db.recordDao().observeDayDurationMs("2026-12-23").first())
        assertEquals(60_000L, db.recordDao().allDailyDurations().single().durationMs)

        val kbId = db.knowledgeDao().insertBase(
            KnowledgeBase(name = "循环系统", sourceBankId = bankId, nodeCount = 1, createdAt = now, updatedAt = now)
        )
        val nodeId = db.knowledgeDao().insertNode(
            KnowledgeNode(kbId = kbId, orderIndex = 0, title = "心力衰竭", contentMarkdown = "内容", updatedAt = now)
        )
        val childNodeId = db.knowledgeDao().insertNode(
            KnowledgeNode(kbId = kbId, parentId = nodeId, orderIndex = 1, title = "左心衰", updatedAt = now)
        )
        db.knowledgeDao().insertLink(
            KnowledgeLink(kbId = kbId, fromNodeId = nodeId, toNodeId = childNodeId, relationLabel = "包含", weight = 0.8f)
        )
        db.knowledgeDao().insertStylePreset(KnowledgeStylePreset(name = "考前速记", prompt = "精简", createdAt = now))
        assertEquals(kbId, db.knowledgeDao().observeAllBases().first().single().id)
        assertEquals(2, db.knowledgeDao().observeNodes(kbId).first().size)
        assertEquals(nodeId, db.knowledgeDao().observeNodes(kbId).first()[1].parentId)
        assertEquals(1, db.knowledgeDao().observeLinks(kbId).first().size)
        assertEquals("考前速记", db.knowledgeDao().observeStylePresets().first().single().name)

        db.aiPracticeDao().upsertSession(
            AiPracticeSession(
                id = "session-1", kbId = kbId, kbName = "循环系统", title = "练习",
                totalCount = 1, createdAt = now
            )
        )
        db.aiPracticeDao().insertQuestions(
            listOf(
                AiPracticeQuestion(
                    sessionId = "session-1", orderIndex = 0, type = QuestionType.SINGLE,
                    stem = "练习题", answer = "A"
                )
            )
        )
        assertEquals("session-1", db.aiPracticeDao().observeAllSessions().first().single().id)
        assertEquals("练习题", db.aiPracticeDao().observeQuestions("session-1").first().single().stem)

        db.pomodoroDao().insert(
            PomodoroSession(
                dayKey = "2026-12-23", startedAt = now, endedAt = now + 1_500_000L,
                focusMinutes = 25, plannedMinutes = 25, completed = true
            )
        )
        assertEquals(25, db.pomodoroDao().observeAll().first().single().focusMinutes)
    }

    @Test
    fun withTransactionCommitsAndRollsBack() = runTest {
        val now = 1_700_000_000_000L
        val bankId = db.bankDao().insert(QuestionBank(name = "原始名称", updatedAt = now))

        db.withTransaction {
            db.bankDao().rename(bankId, "已提交", now + 1)
        }
        assertEquals("已提交", db.bankDao().getById(bankId)?.name)

        val failure = runCatching {
            db.withTransaction {
                db.bankDao().rename(bankId, "应回滚", now + 2)
                error("rollback")
            }
        }
        assertTrue(failure.isFailure)
        assertEquals("已提交", db.bankDao().getById(bankId)?.name)
    }
}
