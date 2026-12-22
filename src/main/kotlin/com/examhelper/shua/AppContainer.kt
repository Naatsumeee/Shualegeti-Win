package com.examhelper.shua

import com.examhelper.shua.data.db.AppDatabase
import com.examhelper.shua.data.llm.LlmClient
import com.examhelper.shua.data.repo.BankRepository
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
    val storage: AppStorage = AppStorage(paths)
    val imageStore: QuestionImageStore = QuestionImageStore(storage)
    val kbImageStore: KbImageStore = KbImageStore(storage.kbImagesDir)
    val themeAssetStore: ThemeAssetStore = ThemeAssetStore(storage)
    val llmClient: LlmClient = LlmClient()
    val bankRepo: BankRepository = BankRepository(db, imageStore = imageStore)
    val studyRepo: StudyRepository = StudyRepository(db, bankRepo = bankRepo)
    val localDataRepo: LocalDataRepository = LocalDataRepository(
        db = db,
        bankRepo = bankRepo,
        settingsStore = settings,
        imageStore = imageStore,
        themeAssetStore = themeAssetStore
    )

    override fun close() {
        db.close()
    }
}
