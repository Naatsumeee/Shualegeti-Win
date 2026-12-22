package com.examhelper.shua

import com.examhelper.shua.data.db.AiPracticeQuestion
import com.examhelper.shua.data.db.AiPracticeSession
import com.examhelper.shua.data.db.AppDatabase
import com.examhelper.shua.data.db.AttemptRecord
import com.examhelper.shua.data.db.FavoriteRecord
import com.examhelper.shua.data.db.KillRecord
import com.examhelper.shua.data.db.KnowledgeBase
import com.examhelper.shua.data.db.KnowledgeLink
import com.examhelper.shua.data.db.KnowledgeNode
import com.examhelper.shua.data.db.KnowledgeStylePreset
import com.examhelper.shua.data.db.PomodoroSession
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.StudyDailyDuration
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.db.WrongRecord
import com.examhelper.shua.data.export.ShuaArchive
import com.examhelper.shua.data.model.ChatTurn
import com.examhelper.shua.data.model.DissentEntry
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.QuestionNote
import com.examhelper.shua.data.model.QuestionOption
import com.examhelper.shua.data.repo.BankRepository
import com.examhelper.shua.data.repo.LocalDataRepository
import com.examhelper.shua.data.settings.SettingsStore
import com.examhelper.shua.data.storage.AppPaths
import com.examhelper.shua.data.storage.AppStorage
import com.examhelper.shua.data.storage.QuestionImageStore
import com.examhelper.shua.data.storage.ThemeAssetStore
import com.examhelper.shua.ui.theme.CustomThemeConfig
import com.examhelper.shua.ui.theme.UiStyle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ShuaArchiveRoundTripTest {
    private lateinit var tempDir: File
    private lateinit var source: TestEnv
    private lateinit var target: TestEnv

    private class TestEnv(root: File) : Closeable {
        val paths = AppPaths(root)
        val db = AppDatabase.open(File(root, "shua.db"))
        val settings = SettingsStore(root)
        val storage = AppStorage(paths)
        val imageStore = QuestionImageStore(storage)
        val themeAssetStore = ThemeAssetStore(storage)
        val bankRepo = BankRepository(db, imageStore = imageStore)
        val localRepo = LocalDataRepository(
            db = db,
            bankRepo = bankRepo,
            settingsStore = settings,
            imageStore = imageStore,
            themeAssetStore = themeAssetStore
        )

        override fun close() = db.close()
    }

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("shua-archive-test").toFile()
        source = TestEnv(File(tempDir, "source").apply { mkdirs() })
        target = TestEnv(File(tempDir, "target").apply { mkdirs() })
    }

    @AfterTest
    fun tearDown() {
        source.close()
        target.close()
        tempDir.deleteRecursively()
    }

    @Test
    fun exportAndRestoreShuaPackageIsLossless() = runTest {
        val imageName = "qimg_roundtrip.jpg"
        val imageBytes = ByteArray(1024) { (it % 251).toByte() }
        assertEquals(imageName, source.imageStore.saveBytes(imageBytes, "jpg", preferredName = imageName))

        val bgBytes = ByteArray(1536) { (it % 199 + 1).toByte() }
        val fontBytes = byteArrayOf(0, 1, 0, 0) + ByteArray(1024) { (it % 127).toByte() }
        assertEquals("bg_roundtrip.jpg", source.themeAssetStore.saveRawBackgroundBytes(bgBytes, "bg_roundtrip.jpg"))
        assertEquals("font_roundtrip.ttf", source.themeAssetStore.saveRawFontBytes(fontBytes, "font_roundtrip.ttf"))

        val groupId = source.db.bankDao().insert(
            QuestionBank(
                name = "内科题库组",
                isGroup = true,
                note = "组备注",
                sortOrder = 0,
                updatedAt = 100L
            )
        )
        val bankId = source.db.bankDao().insert(
            QuestionBank(
                name = "内科学",
                sourceFileName = "内科学.pdf",
                questionCount = 2,
                pinned = true,
                archived = false,
                groupId = groupId,
                accentColor = 0xFF3377AA,
                note = "重点题库",
                sortOrder = 2,
                aiCategory = "循环系统",
                showOnHome = true,
                updatedAt = 200L
            )
        )

        val notes = listOf(
            QuestionNote(id = "note-2", content = "第二条笔记", createdAt = 20L),
            QuestionNote(id = "note-1", content = "第一条笔记", createdAt = 10L)
        )
        val chat = listOf(
            ChatTurn(role = "user", text = "为什么选 B？", createdAt = 30L),
            ChatTurn(role = "assistant", text = "因为 B 最符合题意。", createdAt = 40L)
        )
        val dissent = listOf(DissentEntry(provider = "部一", answer = "A", analysis = "不同意见", selfConfidence = 70))
        val options = listOf(
            QuestionOption("A", "选项甲"),
            QuestionOption("B", "选项乙"),
            QuestionOption("C", "选项丙")
        )
        val questionIds = source.db.questionDao().insertAll(
            listOf(
                Question(
                    bankId = bankId,
                    orderInBank = 0,
                    chapter = "第一章 循环",
                    type = QuestionType.SINGLE,
                    subtype = "A1",
                    stem = "题干一：最可能的诊断是？",
                    sharedStem = "共用题干",
                    sharedOptionsJson = JsonCodec.encodeOptions(listOf(QuestionOption("A", "共用甲"))),
                    sourcePage = 12,
                    optionsJson = JsonCodec.encodeOptions(options),
                    answer = "B",
                    originalAnswer = "A",
                    aiAnswer = "B",
                    answerVerified = true,
                    deepSolved = true,
                    minimalSolved = false,
                    analysis = "详细解析",
                    aiGenerated = true,
                    confidence = 93,
                    agreement = "3/4 部一致",
                    dissentJson = JsonCodec.encodeDissent(dissent),
                    askChatJson = JsonCodec.encodeChat(chat),
                    notesJson = JsonCodec.encodeNotes(notes),
                    knowledgeTagsJson = JsonCodec.encodeStringList(listOf("心力衰竭", "诊断")),
                    imagesJson = JsonCodec.encodeImages(listOf(imageName)),
                    createdAt = 300L
                ),
                Question(
                    bankId = bankId,
                    orderInBank = 1,
                    chapter = "第一章 循环",
                    type = QuestionType.MULTIPLE,
                    stem = "题干二：下列说法正确的有？",
                    optionsJson = JsonCodec.encodeOptions(options),
                    answer = "AC",
                    analysis = "多选解析",
                    createdAt = 301L
                )
            )
        )

        source.db.recordDao().insertAttempts(
            listOf(
                AttemptRecord(
                    bankId = bankId,
                    questionId = questionIds[0],
                    mode = StudyMode.SEQUENTIAL,
                    userAnswer = "B",
                    correct = true,
                    selfRated = false,
                    runId = null,
                    durationMs = 1500L,
                    answeredAt = 1000L,
                    correctKnown = false
                ),
                AttemptRecord(
                    bankId = bankId,
                    questionId = questionIds[1],
                    mode = StudyMode.EXAM,
                    userAnswer = "A",
                    correct = false,
                    selfRated = true,
                    runId = "exam-run-1",
                    durationMs = 3200L,
                    answeredAt = 2000L,
                    correctKnown = true
                )
            )
        )
        source.db.recordDao().insertWrongs(
            listOf(
                WrongRecord(questionId = questionIds[0], bankId = bankId, wrongCount = 1, mastered = true, flagged = false, rebrushFailed = false, lastWrongAt = 1100L),
                WrongRecord(questionId = questionIds[1], bankId = bankId, wrongCount = 3, mastered = false, flagged = true, rebrushFailed = true, lastWrongAt = 2100L)
            )
        )
        source.db.recordDao().insertFavorites(
            listOf(
                FavoriteRecord(questionId = questionIds[0], bankId = bankId, createdAt = 1200L),
                FavoriteRecord(questionId = questionIds[1], bankId = bankId, createdAt = 2200L)
            )
        )
        source.db.recordDao().insertKills(
            listOf(KillRecord(questionId = questionIds[1], bankId = bankId, killedAt = 2300L))
        )
        source.db.recordDao().insertDailyDurations(
            listOf(
                StudyDailyDuration("2026-12-22", 120_000L, 5000L),
                StudyDailyDuration("2026-12-23", 240_000L, 6000L)
            )
        )
        source.db.pomodoroDao().insertAll(
            listOf(
                PomodoroSession(dayKey = "2026-12-22", startedAt = 7000L, endedAt = 8500L, focusMinutes = 25, plannedMinutes = 25, completed = true, enhancedMode = false),
                PomodoroSession(dayKey = "2026-12-23", startedAt = 9000L, endedAt = 9300L, focusMinutes = 5, plannedMinutes = 25, completed = false, enhancedMode = true)
            )
        )

        val kbId = source.db.knowledgeDao().insertBase(
            KnowledgeBase(
                name = "循环系统知识库",
                description = "心衰知识",
                sourceBankId = bankId,
                sourceFileName = "内科学.pdf",
                styleKey = "EXAM_CRAM",
                customStylePrompt = "只保留考点",
                nodeCount = 2,
                status = "READY",
                createdAt = 4000L,
                updatedAt = 4100L
            )
        )
        source.db.bankDao().setAiKbId(bankId, kbId, 4200L)
        val rootNodeId = source.db.knowledgeDao().insertNode(
            KnowledgeNode(
                kbId = kbId,
                parentId = null,
                orderIndex = 0,
                title = "心力衰竭",
                summary = "概述",
                contentMarkdown = "# 心力衰竭",
                keywordsJson = JsonCodec.encodeStringList(listOf("心衰", "HF")),
                sourceQuestionIdsJson = JsonCodec.encodeIdList(listOf(questionIds[0])),
                masteryCorrect = 3,
                masteryTotal = 5,
                lastPracticedAt = 4300L,
                updatedAt = 4400L
            )
        )
        val childNodeId = source.db.knowledgeDao().insertNode(
            KnowledgeNode(
                kbId = kbId,
                parentId = rootNodeId,
                orderIndex = 1,
                title = "左心衰",
                contentMarkdown = "左心衰内容",
                updatedAt = 4500L
            )
        )
        source.db.knowledgeDao().insertLink(
            KnowledgeLink(kbId = kbId, fromNodeId = rootNodeId, toNodeId = childNodeId, relationLabel = "包含", weight = 0.75f)
        )
        source.db.knowledgeDao().insertStylePreset(KnowledgeStylePreset(name = "考前速记", prompt = "精简版", createdAt = 4600L))
        source.db.questionDao().updateKnowledgeNodeIds(questionIds[0], JsonCodec.encodeIdList(listOf(rootNodeId)))

        source.db.aiPracticeDao().upsertSession(
            AiPracticeSession(
                id = "session-roundtrip",
                kbId = kbId,
                kbName = "循环系统知识库",
                title = "循环系统练习",
                mode = "INSTANT",
                difficulty = "HARD",
                configJson = """{"count":1}""",
                status = "COMPLETED",
                totalCount = 1,
                answeredCount = 1,
                correctCount = 1,
                durationMs = 5000L,
                savedBankId = bankId,
                createdAt = 4700L,
                completedAt = 4800L
            )
        )
        source.db.aiPracticeDao().insertQuestions(
            listOf(
                AiPracticeQuestion(
                    sessionId = "session-roundtrip",
                    orderIndex = 0,
                    type = QuestionType.SINGLE,
                    subtype = "A2",
                    stem = "AI 练习题",
                    optionsJson = JsonCodec.encodeOptions(options),
                    answer = "A",
                    analysis = "练习解析",
                    difficulty = "HARD",
                    knowledgeNodeIdsJson = JsonCodec.encodeIdList(listOf(rootNodeId)),
                    knowledgeTagsJson = JsonCodec.encodeStringList(listOf("心力衰竭")),
                    userAnswer = "A",
                    correct = true,
                    durationMs = 800L,
                    answeredAt = 4900L
                )
            )
        )

        val customTheme = CustomThemeConfig(
            id = "theme_roundtrip",
            name = "回环主题",
            baseStyle = UiStyle.OXFORD_STUDY.id,
            primaryHex = "#1F6F5C",
            canvasHex = "#F5F0E6",
            surfaceHex = "#FFFDF7",
            inkHex = "#20251F",
            verdantHex = "#2E7D32",
            errorHex = "#B3261E",
            amberHex = "#B26A00",
            borderHex = "#D8CDB9",
            cardRadiusDp = 14f,
            titleFontMode = CustomThemeConfig.FONT_CUSTOM,
            bodyFontMode = CustomThemeConfig.FONT_SANS,
            customFontFile = "font_roundtrip.ttf",
            backgroundImageFile = "bg_roundtrip.jpg",
            backgroundAlpha = 0.35f
        ).clamped()
        val savedTheme = customTheme.copy(
            id = "theme_saved",
            name = "已保存主题",
            customFontFile = null,
            backgroundImageFile = "bg_roundtrip.jpg"
        ).clamped()
        source.settings.setUiStyle(UiStyle.OXFORD_STUDY)
        source.settings.setDarkMode(true)
        source.settings.setCustomThemeEnabled(true)
        source.settings.setCustomTheme(customTheme)
        source.settings.saveCustomThemePreset(savedTheme)

        val bytes = source.localRepo.exportShua()
        val entries = ShuaArchive.read(bytes)
        assertTrue(entries.containsKey("images/$imageName"))
        assertTrue(entries.containsKey("theme.json"))
        assertTrue(entries.containsKey("knowledge.json"))
        assertTrue(entries.containsKey("theme_assets/bg/bg_roundtrip.jpg"))
        assertTrue(entries.containsKey("theme_assets/font/font_roundtrip.ttf"))

        val preview = target.localRepo.inspectShuaPackageBytes(bytes)
        assertEquals(2, preview.banks)
        assertEquals(2, preview.questions)
        assertEquals(2, preview.attempts)
        assertEquals(2, preview.wrong)
        assertEquals(2, preview.favorites)
        assertEquals(1, preview.kills)

        val summary = target.localRepo.restoreShua(bytes)
        assertEquals(2, summary.banks)
        assertEquals(2, summary.questions)
        assertEquals(2, summary.attempts)
        assertEquals(2, summary.wrong)
        assertEquals(2, summary.favorites)
        assertEquals(1, summary.kills)

        val restoredBanks = target.db.bankDao().observeAll().first()
        val restoredGroup = restoredBanks.single { it.name == "内科题库组" }
        val restoredBank = restoredBanks.single { it.name == "内科学" }
        assertTrue(restoredGroup.isGroup)
        assertEquals("组备注", restoredGroup.note)
        assertEquals(restoredGroup.id, restoredBank.groupId)
        assertEquals("内科学.pdf", restoredBank.sourceFileName)
        assertTrue(restoredBank.pinned)
        assertEquals(0xFF3377AA, restoredBank.accentColor)
        assertEquals("重点题库", restoredBank.note)
        assertEquals(2, restoredBank.sortOrder)
        assertEquals("循环系统", restoredBank.aiCategory)
        assertTrue(restoredBank.showOnHome)

        val restoredQuestions = target.db.questionDao().getByBank(restoredBank.id)
        assertEquals(2, restoredQuestions.size)
        val q1 = restoredQuestions.single { it.stem == "题干一：最可能的诊断是？" }
        val q2 = restoredQuestions.single { it.stem == "题干二：下列说法正确的有？" }
        assertEquals(QuestionType.SINGLE, q1.type)
        assertEquals("A1", q1.subtype)
        assertEquals("第一章 循环", q1.chapter)
        assertEquals("共用题干", q1.sharedStem)
        assertEquals(listOf(QuestionOption("A", "共用甲")), JsonCodec.decodeOptions(q1.sharedOptionsJson))
        assertEquals(12, q1.sourcePage)
        assertEquals(options, JsonCodec.decodeOptions(q1.optionsJson))
        assertEquals("B", q1.answer)
        assertEquals("A", q1.originalAnswer)
        assertEquals("B", q1.aiAnswer)
        assertTrue(q1.answerVerified)
        assertTrue(q1.deepSolved)
        assertEquals("详细解析", q1.analysis)
        assertTrue(q1.aiGenerated)
        assertEquals(93, q1.confidence)
        assertEquals("3/4 部一致", q1.agreement)
        assertEquals(dissent, JsonCodec.decodeDissent(q1.dissentJson))
        assertEquals(chat, JsonCodec.decodeChat(q1.askChatJson))
        assertEquals(notes.sortedBy { it.createdAt }, JsonCodec.decodeNotes(q1.notesJson))
        assertEquals(listOf("心力衰竭", "诊断"), JsonCodec.decodeStringList(q1.knowledgeTagsJson))
        assertEquals(listOf(imageName), JsonCodec.decodeImages(q1.imagesJson))
        assertEquals(QuestionType.MULTIPLE, q2.type)
        assertEquals("AC", q2.answer)

        val restoredImage = target.imageStore.resolveFile(imageName)
        assertNotNull(restoredImage)
        assertContentEquals(imageBytes, restoredImage.readBytes())

        val restoredAttempts = target.db.recordDao().allAttempts()
        assertEquals(2, restoredAttempts.size)
        val attempt1 = restoredAttempts.single { it.questionId == q1.id }
        val attempt2 = restoredAttempts.single { it.questionId == q2.id }
        assertEquals("B", attempt1.userAnswer)
        assertTrue(attempt1.correct)
        assertEquals(false, attempt1.correctKnown)
        assertEquals(1500L, attempt1.durationMs)
        assertEquals(1000L, attempt1.answeredAt)
        assertEquals("A", attempt2.userAnswer)
        assertEquals(false, attempt2.correct)
        assertTrue(attempt2.correctKnown)
        assertTrue(attempt2.selfRated)
        assertEquals(StudyMode.EXAM, attempt2.mode)
        assertEquals("exam-run-1", attempt2.runId)
        assertEquals(3200L, attempt2.durationMs)

        val restoredWrong = target.db.recordDao().allWrong()
        assertEquals(2, restoredWrong.size)
        val wrong2 = restoredWrong.single { it.questionId == q2.id }
        assertEquals(3, wrong2.wrongCount)
        assertTrue(wrong2.flagged)
        assertTrue(wrong2.rebrushFailed)
        assertEquals(2100L, wrong2.lastWrongAt)
        assertTrue(restoredWrong.single { it.questionId == q1.id }.mastered)

        assertEquals(listOf(q1.id, q2.id), target.db.recordDao().allFavorites().map { it.questionId })
        assertEquals(listOf(q2.id), target.db.recordDao().allKills().map { it.questionId })

        assertEquals(
            mapOf("2026-12-22" to 120_000L, "2026-12-23" to 240_000L),
            target.db.recordDao().allDailyDurations().associate { it.dayKey to it.durationMs }
        )
        val restoredPomodoros = target.db.pomodoroDao().allSessions()
        assertEquals(2, restoredPomodoros.size)
        val p1 = restoredPomodoros.single { it.dayKey == "2026-12-22" }
        val p2 = restoredPomodoros.single { it.dayKey == "2026-12-23" }
        assertEquals(25, p1.focusMinutes)
        assertTrue(p1.completed)
        assertEquals(5, p2.focusMinutes)
        assertEquals(false, p2.completed)
        assertTrue(p2.enhancedMode)
        assertEquals(7000L, p1.startedAt)
        assertEquals(9300L, p2.endedAt)

        val restoredKb = target.db.knowledgeDao().allBases().single()
        assertEquals("循环系统知识库", restoredKb.name)
        assertEquals(restoredBank.id, restoredKb.sourceBankId)
        assertEquals(restoredKb.id, target.db.bankDao().getById(restoredBank.id)?.aiKbId)
        assertEquals(2, restoredKb.nodeCount)
        val restoredNodes = target.db.knowledgeDao().nodesOf(restoredKb.id)
        val rootNode = restoredNodes.single { it.title == "心力衰竭" }
        val childNode = restoredNodes.single { it.title == "左心衰" }
        assertEquals(null, rootNode.parentId)
        assertEquals(rootNode.id, childNode.parentId)
        assertEquals(listOf("心衰", "HF"), JsonCodec.decodeStringList(rootNode.keywordsJson))
        assertEquals(listOf(q1.id), JsonCodec.decodeIdList(rootNode.sourceQuestionIdsJson))
        assertEquals(3, rootNode.masteryCorrect)
        assertEquals(5, rootNode.masteryTotal)
        assertEquals(listOf(rootNode.id), JsonCodec.decodeIdList(q1.knowledgeNodeIdsJson))
        val link = target.db.knowledgeDao().linksOf(restoredKb.id).single()
        assertEquals(rootNode.id, link.fromNodeId)
        assertEquals(childNode.id, link.toNodeId)
        assertEquals("包含", link.relationLabel)
        assertEquals(0.75f, link.weight)
        assertEquals("考前速记", target.db.knowledgeDao().allStylePresets().single().name)

        val restoredSession = target.db.aiPracticeDao().allSessions().single()
        assertEquals("session-roundtrip", restoredSession.id)
        assertEquals(restoredKb.id, restoredSession.kbId)
        assertEquals(restoredBank.id, restoredSession.savedBankId)
        assertEquals("循环系统练习", restoredSession.title)
        assertEquals("HARD", restoredSession.difficulty)
        assertEquals(5000L, restoredSession.durationMs)
        val restoredPracticeQ = target.db.aiPracticeDao().questionsOf("session-roundtrip").single()
        assertEquals("AI 练习题", restoredPracticeQ.stem)
        assertEquals(listOf(rootNode.id), JsonCodec.decodeIdList(restoredPracticeQ.knowledgeNodeIdsJson))
        assertEquals(listOf("心力衰竭"), JsonCodec.decodeStringList(restoredPracticeQ.knowledgeTagsJson))
        assertTrue(restoredPracticeQ.correct == true)
        assertEquals(800L, restoredPracticeQ.durationMs)

        val restoredSettings = target.settings.settings.value
        assertEquals(UiStyle.OXFORD_STUDY, restoredSettings.uiStyle)
        assertEquals(true, restoredSettings.darkMode)
        assertTrue(restoredSettings.customThemeEnabled)
        assertEquals(customTheme, restoredSettings.customTheme)
        assertEquals(listOf(savedTheme), restoredSettings.savedCustomThemes)
        assertContentEquals(bgBytes, target.themeAssetStore.resolveBackgroundFile("bg_roundtrip.jpg")?.readBytes())
        val restoredFont = target.themeAssetStore.resolveFontFile("font_roundtrip.ttf")
        assertNotNull(restoredFont)
        assertContentEquals(fontBytes, restoredFont.readBytes())
        assertTrue(ThemeAssetStore.hasValidFontHeader(restoredFont.readBytes()))
    }
}
