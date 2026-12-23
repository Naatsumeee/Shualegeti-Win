package com.examhelper.shua

import com.examhelper.shua.data.db.AppDatabase
import com.examhelper.shua.data.generate.DesktopGenerateRunner
import com.examhelper.shua.data.importjob.DesktopImportRunner
import com.examhelper.shua.data.knowledge.DesktopAiPracticeRunner
import com.examhelper.shua.data.knowledge.DesktopKnowledgeBuilder
import com.examhelper.shua.data.llm.LlmClient
import com.examhelper.shua.data.ocr.OnnxRapidOcrEngine
import com.examhelper.shua.data.pdf.DesktopPdfExporter
import com.examhelper.shua.data.pomodoro.DesktopPomodoroController
import com.examhelper.shua.data.repo.AiPracticeRepository
import com.examhelper.shua.data.repo.BankRepository
import com.examhelper.shua.data.repo.KnowledgeRepository
import com.examhelper.shua.data.repo.LocalDataRepository
import com.examhelper.shua.data.repo.StudyRepository
import com.examhelper.shua.data.settings.SettingsStore
import com.examhelper.shua.data.storage.AppPaths
import com.examhelper.shua.data.storage.AppStorage
import com.examhelper.shua.data.storage.KbImageStore
import com.examhelper.shua.data.storage.QuestionImageStore
import com.examhelper.shua.data.storage.ThemeAssetStore
import java.io.Closeable
import java.io.File

class AppContainer(rootDir: File = AppPaths.defaultRootDir()) : Closeable {
    val paths: AppPaths = AppPaths(rootDir)
    val db: AppDatabase = AppDatabase.open(File(paths.rootDir, "shua.db"))
    val settings: SettingsStore = SettingsStore(paths.rootDir)
    val pomodoro: DesktopPomodoroController = DesktopPomodoroController(
        pomodoroDao = db.pomodoroDao(),
        settingsStore = settings
    )
    val storage: AppStorage = AppStorage(paths)
    val imageStore: QuestionImageStore = QuestionImageStore(storage)
    val kbImageStore: KbImageStore = KbImageStore(storage.kbImagesDir)
    val themeAssetStore: ThemeAssetStore = ThemeAssetStore(storage)
    val llmClient: LlmClient = LlmClient()
    val bankRepo: BankRepository = BankRepository(db, imageStore = imageStore)
    val studyRepo: StudyRepository = StudyRepository(db, bankRepo = bankRepo)
    val knowledgeRepo: KnowledgeRepository = KnowledgeRepository(db)
    val aiPracticeRepo: AiPracticeRepository = AiPracticeRepository(db)
    val pdfExporter: DesktopPdfExporter = DesktopPdfExporter()
    val localDataRepo: LocalDataRepository = LocalDataRepository(
        db = db,
        bankRepo = bankRepo,
        settingsStore = settings,
        imageStore = imageStore,
        themeAssetStore = themeAssetStore
    )

    private val ocrEngineLazy = lazy {
        OnnxRapidOcrEngine(settings.settings.value.rapidOcrConcurrency)
    }
    val ocrEngine: OnnxRapidOcrEngine by ocrEngineLazy

    private val importRunnerLazy = lazy {
        DesktopImportRunner(
            jobDao = db.importJobDao(),
            providerDao = db.providerDao(),
            aiUsageDao = db.aiUsageDao(),
            questionDao = db.questionDao(),
            storage = storage,
            imageStore = imageStore,
            bankRepo = bankRepo,
            settings = settings,
            llmClient = llmClient,
            ocrProviderFactory = { OnnxRapidOcrEngine(settings.settings.value.rapidOcrConcurrency) }
        )
    }
    val importRunner: DesktopImportRunner by importRunnerLazy

    private val generateRunnerLazy = lazy {
        DesktopGenerateRunner(
            jobDao = db.generateJobDao(),
            providerDao = db.providerDao(),
            aiUsageDao = db.aiUsageDao(),
            bankRepo = bankRepo,
            settings = settings,
            llmClient = llmClient
        )
    }
    val generateRunner: DesktopGenerateRunner by generateRunnerLazy

    private val knowledgeBuilderLazy = lazy {
        DesktopKnowledgeBuilder(
            db = db,
            knowledgeRepo = knowledgeRepo,
            llmClient = llmClient,
            settings = settings,
            storage = storage,
            ocrProviderFactory = { ocrEngine }
        )
    }
    val knowledgeBuilder: DesktopKnowledgeBuilder by knowledgeBuilderLazy

    private val aiPracticeRunnerLazy = lazy {
        DesktopAiPracticeRunner(
            db = db,
            bankRepo = bankRepo,
            knowledgeRepo = knowledgeRepo,
            llmClient = llmClient,
            storage = storage,
            ocrProviderFactory = { ocrEngine }
        )
    }
    val aiPracticeRunner: DesktopAiPracticeRunner by aiPracticeRunnerLazy

    override fun close() {
        runCatching { pomodoro.dispose() }
        runCatching { if (aiPracticeRunnerLazy.isInitialized()) aiPracticeRunner.close() }
        runCatching { if (knowledgeBuilderLazy.isInitialized()) knowledgeBuilder.close() }
        runCatching { if (importRunnerLazy.isInitialized()) importRunner.close() }
        runCatching { if (generateRunnerLazy.isInitialized()) generateRunner.close() }
        runCatching { if (ocrEngineLazy.isInitialized()) ocrEngine.close() }
        runCatching { db.close() }
    }
}
