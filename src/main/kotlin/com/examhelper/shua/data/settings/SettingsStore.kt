package com.examhelper.shua.data.settings

import com.examhelper.shua.data.knowledge.GraphSettings
import com.examhelper.shua.data.llm.ReasoningEffort
import com.examhelper.shua.data.storage.AppPaths
import com.examhelper.shua.ui.theme.CustomThemeConfig
import com.examhelper.shua.ui.theme.UiStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** OCR 引擎选项 */
object OcrEngine {
    const val ML_KIT = "mlkit"
    const val RAPID_OCR = "rapidocr"
}

@Serializable
data class AppSettings(
    val ocrEngine: String = OcrEngine.RAPID_OCR,
    val rapidOcrConcurrency: Int = 1,
    val speedModeSeconds: Int = 2,
    val sanShengLiuBu: Boolean = false,
    val parseConcurrency: Int = 4,
    val fontScale: Float = 1.0f,
    val uiScale: Float = 1.0f,
    val hapticEnabled: Boolean = true,
    val hapticStrength: Int = 3,
    val hapticDuration: Int = 3,
    val streakRewardEnabled: Boolean = true,
    val darkMode: Boolean? = null,
    val uiStyle: UiStyle = UiStyle.WARM_PAPER,
    val customThemeEnabled: Boolean = false,
    val customTheme: CustomThemeConfig? = null,
    val savedCustomThemes: List<CustomThemeConfig> = emptyList(),
    val customParsePrompt: String = "",
    val customAnswerPrompt: String = "",
    val reasoningEffort: ReasoningEffort = ReasoningEffort.LOW,
    val onboarded: Boolean = false,
    val showKnowledgeTab: Boolean = false,
    val graphSettings: GraphSettings = GraphSettings(),
    val pomodoroFocusMinutes: Int = 25,
    val pomodoroBreakMinutes: Int = 5,
    val pomodoroEnhancedMode: Boolean = false
) {
    fun normalized(): AppSettings = copy(
        rapidOcrConcurrency = rapidOcrConcurrency.coerceIn(1, 4),
        speedModeSeconds = speedModeSeconds.coerceIn(1, 10),
        parseConcurrency = parseConcurrency.coerceIn(1, 8),
        fontScale = fontScale.coerceIn(0.8f, 1.5f),
        uiScale = uiScale.coerceIn(0.8f, 1.25f),
        hapticStrength = hapticStrength.coerceIn(1, 5),
        hapticDuration = hapticDuration.coerceIn(1, 5),
        uiStyle = UiStyle.fromId(uiStyle.id),
        customTheme = customTheme?.clamped(),
        savedCustomThemes = savedCustomThemes.map { it.clamped() }.take(24),
        customParsePrompt = customParsePrompt.take(8000),
        customAnswerPrompt = customAnswerPrompt.take(8000),
        graphSettings = graphSettings.clamped(),
        pomodoroFocusMinutes = pomodoroFocusMinutes.coerceIn(5, 90),
        pomodoroBreakMinutes = pomodoroBreakMinutes.coerceIn(1, 30)
    )
}

class SettingsStore(private val rootDir: File = AppPaths.defaultRootDir()) {
    private val file = File(rootDir.absoluteFile, "settings.json")
    private val mutex = Mutex()
    private val codec = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
    }
    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun readSettings(): AppSettings {
        if (!file.isFile) return AppSettings()
        return runCatching {
            codec.decodeFromString<AppSettings>(file.readText(Charsets.UTF_8)).normalized()
        }.getOrDefault(AppSettings())
    }

    private suspend fun update(transform: (AppSettings) -> AppSettings) {
        mutex.withLock {
            val next = transform(_settings.value).normalized()
            withContext(Dispatchers.IO) { writeSettings(next) }
            _settings.value = next
        }
    }

    private fun writeSettings(value: AppSettings) {
        val parent = file.parentFile ?: return
        if (!parent.exists()) parent.mkdirs()
        val bytes = codec.encodeToString(value).toByteArray(Charsets.UTF_8)
        val temp = File(parent, "settings.json.tmp")
        temp.writeBytes(bytes)
        try {
            Files.move(
                temp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    suspend fun setOcrEngine(v: String) = update { it.copy(ocrEngine = v) }
    suspend fun setRapidOcrConcurrency(v: Int) = update { it.copy(rapidOcrConcurrency = v.coerceIn(1, 4)) }
    suspend fun setSpeedSeconds(v: Int) = update { it.copy(speedModeSeconds = v.coerceIn(1, 10)) }
    suspend fun setSanShengLiuBu(v: Boolean) = update { it.copy(sanShengLiuBu = v) }
    suspend fun setParseConcurrency(v: Int) = update { it.copy(parseConcurrency = v.coerceIn(1, 8)) }
    suspend fun setFontScale(v: Float) = update { it.copy(fontScale = v.coerceIn(0.8f, 1.5f)) }
    suspend fun setUiScale(v: Float) = update { it.copy(uiScale = v.coerceIn(0.8f, 1.25f)) }
    suspend fun setHapticEnabled(v: Boolean) = update { it.copy(hapticEnabled = v) }
    suspend fun setHapticStrength(v: Int) = update { it.copy(hapticStrength = v.coerceIn(1, 5)) }
    suspend fun setHapticDuration(v: Int) = update { it.copy(hapticDuration = v.coerceIn(1, 5)) }
    suspend fun setStreakRewardEnabled(v: Boolean) = update { it.copy(streakRewardEnabled = v) }
    suspend fun setDarkMode(v: Boolean?) = update { it.copy(darkMode = v) }
    suspend fun setUiStyle(v: UiStyle) = update { it.copy(uiStyle = v) }
    suspend fun setCustomThemeEnabled(v: Boolean) = update { it.copy(customThemeEnabled = v) }
    suspend fun setCustomTheme(v: CustomThemeConfig?) = update { it.copy(customTheme = v?.clamped()) }
    suspend fun saveCustomThemePreset(v: CustomThemeConfig) = update { current ->
        val clamped = v.clamped()
        val updated = (listOf(clamped) + current.savedCustomThemes.filterNot { it.id == clamped.id }).take(24)
        current.copy(savedCustomThemes = updated)
    }
    suspend fun deleteCustomThemePreset(id: String) = update { current ->
        current.copy(savedCustomThemes = current.savedCustomThemes.filterNot { it.id == id })
    }
    suspend fun restoreThemeBundle(
        uiStyle: UiStyle,
        darkMode: Boolean?,
        customThemeEnabled: Boolean,
        customTheme: CustomThemeConfig?,
        savedCustomThemes: List<CustomThemeConfig>
    ) = update {
        it.copy(
            uiStyle = uiStyle,
            darkMode = darkMode,
            customThemeEnabled = customThemeEnabled,
            customTheme = customTheme?.clamped(),
            savedCustomThemes = savedCustomThemes.map { theme -> theme.clamped() }.take(24)
        )
    }
    suspend fun setCustomParsePrompt(v: String) = update { it.copy(customParsePrompt = v.take(8000)) }
    suspend fun setCustomAnswerPrompt(v: String) = update { it.copy(customAnswerPrompt = v.take(8000)) }
    suspend fun setReasoningEffort(v: ReasoningEffort) = update { it.copy(reasoningEffort = v) }
    suspend fun setOnboarded(v: Boolean) = update { it.copy(onboarded = v) }
    suspend fun setShowKnowledgeTab(v: Boolean) = update { it.copy(showKnowledgeTab = v) }
    suspend fun setGraphSettings(v: GraphSettings) = update { it.copy(graphSettings = v.clamped()) }
    suspend fun setPomodoroConfig(focusMin: Int, breakMin: Int, enhanced: Boolean) = update {
        it.copy(
            pomodoroFocusMinutes = focusMin.coerceIn(5, 90),
            pomodoroBreakMinutes = breakMin.coerceIn(1, 30),
            pomodoroEnhancedMode = enhanced
        )
    }
}
