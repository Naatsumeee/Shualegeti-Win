package com.examhelper.shua.data.db

import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import java.io.File

class Converters {
    @TypeConverter
    fun fromQuestionType(value: QuestionType): String = value.name

    @TypeConverter
    fun toQuestionType(value: String): QuestionType = QuestionType.valueOf(value)

    @TypeConverter
    fun fromStudyMode(value: StudyMode): String = value.name

    @TypeConverter
    fun toStudyMode(value: String): StudyMode = StudyMode.valueOf(value)
}

const val APP_DATABASE_VERSION = 25

@Database(
    entities = [
        QuestionBank::class,
        Question::class,
        StudyProgress::class,
        AttemptRecord::class,
        WrongRecord::class,
        FavoriteRecord::class,
        KillRecord::class,
        LlmProvider::class,
        ImportJob::class,
        GenerateJob::class,
        BalanceSnapshot::class,
        AiUsageRecord::class,
        StudyDailyDuration::class,
        KnowledgeBase::class,
        KnowledgeNode::class,
        KnowledgeLink::class,
        KnowledgeStylePreset::class,
        AiPracticeSession::class,
        AiPracticeQuestion::class,
        PomodoroSession::class
    ],
    version = APP_DATABASE_VERSION,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bankDao(): BankDao
    abstract fun questionDao(): QuestionDao
    abstract fun progressDao(): ProgressDao
    abstract fun recordDao(): RecordDao
    abstract fun providerDao(): ProviderDao
    abstract fun importJobDao(): ImportJobDao
    abstract fun generateJobDao(): GenerateJobDao
    abstract fun balanceSnapshotDao(): BalanceSnapshotDao
    abstract fun aiUsageDao(): AiUsageDao
    abstract fun knowledgeDao(): KnowledgeDao
    abstract fun aiPracticeDao(): AiPracticeDao
    abstract fun pomodoroDao(): PomodoroDao

    companion object {
        fun open(dbFile: File): AppDatabase {
            dbFile.parentFile?.mkdirs()
            return Room.databaseBuilder<AppDatabase>(name = dbFile.absolutePath)
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        }
    }
}

suspend fun <R> AppDatabase.withTransaction(block: suspend () -> R): R =
    useWriterConnection { transaction ->
        transaction.immediateTransaction { block() }
    }