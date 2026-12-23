package com.examhelper.shua.data.pomodoro

import com.examhelper.shua.data.db.PomodoroDao
import com.examhelper.shua.data.db.PomodoroSession
import com.examhelper.shua.data.settings.SettingsStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class DesktopPomodoroController(
    private val pomodoroDao: PomodoroDao,
    private val settingsStore: SettingsStore,
    private val focusGuard: Win32FocusGuard = Win32FocusGuard,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val tickIntervalMs: Long = 250L
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val configMutex = Mutex()
    private val statsMutex = Mutex()
    private var timerJob: Job? = null
    private var disposed = false
    private var focusStartedAt: Long = 0L
    private var focusPlannedMinutes: Int = 25
    private var focusEnhancedMode: Boolean = false
    private var alertArmed: Boolean = true
    private var lastGuardCheckMs: Long = 0L

    private val initialSettings = settingsStore.settings.value
    private val initialFocusMinutes = initialSettings.pomodoroFocusMinutes.coerceIn(MIN_FOCUS_MINUTES, MAX_FOCUS_MINUTES)
    private val initialBreakMinutes = initialSettings.pomodoroBreakMinutes.coerceIn(MIN_BREAK_MINUTES, MAX_BREAK_MINUTES)
    private val initialFocusDuration = initialFocusMinutes * MINUTE_MS

    private val _state = MutableStateFlow(
        PomodoroState(
            phase = PomodoroPhase.IDLE,
            focusMinutes = initialFocusMinutes,
            breakMinutes = initialBreakMinutes,
            enhancedMode = initialSettings.pomodoroEnhancedMode,
            totalDurationMs = initialFocusDuration,
            remainingMs = initialFocusDuration
        )
    )
    val state: StateFlow<PomodoroState> = _state.asStateFlow()

    private val _orbVisible = MutableStateFlow(true)
    val orbVisible: StateFlow<Boolean> = _orbVisible.asStateFlow()

    private val _leftAppAlert = MutableStateFlow(false)
    val leftAppAlert: StateFlow<Boolean> = _leftAppAlert.asStateFlow()

    private val _phaseCompletedEvent = MutableStateFlow<String?>(null)
    val phaseCompletedEvent: StateFlow<String?> = _phaseCompletedEvent.asStateFlow()

    init {
        scope.launch { refreshStats() }
    }

    fun startFocus() {
        if (disposed) return
        val now = clock()
        timerJob?.cancel()
        val current = _state.value
        val minutes = current.focusMinutes.coerceIn(MIN_FOCUS_MINUTES, MAX_FOCUS_MINUTES)
        val duration = minutes * MINUTE_MS
        focusStartedAt = now
        focusPlannedMinutes = minutes
        focusEnhancedMode = current.enhancedMode
        alertArmed = true
        lastGuardCheckMs = 0L
        _leftAppAlert.value = false
        _phaseCompletedEvent.value = null
        _state.update {
            it.copy(
                phase = PomodoroPhase.FOCUS_RUNNING,
                focusMinutes = minutes,
                totalDurationMs = duration,
                remainingMs = duration,
                endEpochMs = now + duration,
                finishedQuote = "",
                overlayRefreshTick = it.overlayRefreshTick + 1
            )
        }
        launchTicker()
    }

    fun startBreak() {
        if (disposed) return
        val now = clock()
        timerJob?.cancel()
        val current = _state.value
        val minutes = current.breakMinutes.coerceIn(MIN_BREAK_MINUTES, MAX_BREAK_MINUTES)
        val duration = minutes * MINUTE_MS
        alertArmed = true
        lastGuardCheckMs = 0L
        _leftAppAlert.value = false
        _phaseCompletedEvent.value = null
        _state.update {
            it.copy(
                phase = PomodoroPhase.BREAK_RUNNING,
                breakMinutes = minutes,
                totalDurationMs = duration,
                remainingMs = duration,
                endEpochMs = now + duration,
                finishedQuote = "",
                overlayRefreshTick = it.overlayRefreshTick + 1
            )
        }
        launchTicker()
    }

    fun togglePause() {
        if (disposed) return
        val now = clock()
        val current = _state.value
        when (current.phase) {
            PomodoroPhase.FOCUS_RUNNING -> {
                timerJob?.cancel()
                timerJob = null
                val remaining = (current.endEpochMs - now).coerceAtLeast(0L)
                if (remaining <= 0L) {
                    completeTimedPhase(now)
                } else {
                    _state.update {
                        it.copy(
                            phase = PomodoroPhase.FOCUS_PAUSED,
                            remainingMs = remaining,
                            endEpochMs = 0L,
                            overlayRefreshTick = it.overlayRefreshTick + 1
                        )
                    }
                }
            }
            PomodoroPhase.FOCUS_PAUSED -> {
                val remaining = current.remainingMs.coerceAtLeast(1L)
                _state.update {
                    it.copy(
                        phase = PomodoroPhase.FOCUS_RUNNING,
                        endEpochMs = now + remaining,
                        overlayRefreshTick = it.overlayRefreshTick + 1
                    )
                }
                lastGuardCheckMs = 0L
                launchTicker()
            }
            PomodoroPhase.BREAK_RUNNING -> {
                timerJob?.cancel()
                timerJob = null
                val remaining = (current.endEpochMs - now).coerceAtLeast(0L)
                if (remaining <= 0L) {
                    completeTimedPhase(now)
                } else {
                    _state.update {
                        it.copy(
                            phase = PomodoroPhase.BREAK_PAUSED,
                            remainingMs = remaining,
                            endEpochMs = 0L,
                            overlayRefreshTick = it.overlayRefreshTick + 1
                        )
                    }
                }
            }
            PomodoroPhase.BREAK_PAUSED -> {
                val remaining = current.remainingMs.coerceAtLeast(1L)
                _state.update {
                    it.copy(
                        phase = PomodoroPhase.BREAK_RUNNING,
                        endEpochMs = now + remaining,
                        overlayRefreshTick = it.overlayRefreshTick + 1
                    )
                }
                launchTicker()
            }
            else -> Unit
        }
    }

    fun reset() {
        if (disposed) return
        timerJob?.cancel()
        timerJob = null
        alertArmed = true
        lastGuardCheckMs = 0L
        _leftAppAlert.value = false
        _phaseCompletedEvent.value = null
        _state.update { current ->
            val total = current.focusMinutes.coerceIn(MIN_FOCUS_MINUTES, MAX_FOCUS_MINUTES) * MINUTE_MS
            current.copy(
                phase = PomodoroPhase.IDLE,
                totalDurationMs = total,
                remainingMs = total,
                endEpochMs = 0L,
                finishedQuote = "",
                overlayRefreshTick = current.overlayRefreshTick + 1
            )
        }
    }

    fun skipPhase() {
        if (disposed) return
        when (_state.value.phase) {
            PomodoroPhase.FOCUS_RUNNING,
            PomodoroPhase.FOCUS_PAUSED,
            PomodoroPhase.FINISHED_FOCUS -> startBreak()
            PomodoroPhase.BREAK_RUNNING,
            PomodoroPhase.BREAK_PAUSED,
            PomodoroPhase.FINISHED_BREAK -> startFocus()
            PomodoroPhase.IDLE -> Unit
        }
    }

    fun setFocusMinutes(minutes: Int) {
        if (disposed) return
        val clamped = minutes.coerceIn(MIN_FOCUS_MINUTES, MAX_FOCUS_MINUTES)
        _state.update { current ->
            val updated = current.copy(focusMinutes = clamped)
            if (current.phase == PomodoroPhase.IDLE) {
                val duration = clamped * MINUTE_MS
                updated.copy(
                    totalDurationMs = duration,
                    remainingMs = duration,
                    overlayRefreshTick = updated.overlayRefreshTick + 1
                )
            } else {
                updated
            }
        }
        persistConfig()
    }

    fun setBreakMinutes(minutes: Int) {
        if (disposed) return
        val clamped = minutes.coerceIn(MIN_BREAK_MINUTES, MAX_BREAK_MINUTES)
        _state.update { it.copy(breakMinutes = clamped, overlayRefreshTick = it.overlayRefreshTick + 1) }
        persistConfig()
    }

    fun setEnhancedMode(enabled: Boolean) {
        if (disposed) return
        _state.update { it.copy(enhancedMode = enabled, overlayRefreshTick = it.overlayRefreshTick + 1) }
        if (!enabled) {
            alertArmed = true
            _leftAppAlert.value = false
        }
        persistConfig()
    }

    fun setOrbVisible(visible: Boolean) {
        if (disposed) return
        _orbVisible.value = visible
    }

    fun dismissAlert() {
        _leftAppAlert.value = false
        alertArmed = false
    }

    fun clearPhaseEvent() {
        _phaseCompletedEvent.value = null
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        timerJob?.cancel()
        timerJob = null
        scope.cancel()
    }

    private fun launchTicker() {
        if (disposed) return
        timerJob = scope.launch {
            var lastTickMs = Long.MIN_VALUE
            while (isActive) {
                val current = _state.value
                if (!current.phase.isRunning) break
                val now = clock()
                val remaining = (current.endEpochMs - now).coerceAtLeast(0L)
                if (remaining <= 0L) {
                    completeTimedPhase(now)
                    break
                }
                if (now - lastTickMs >= 200L || lastTickMs == Long.MIN_VALUE) {
                    _state.update {
                        if (!it.phase.isRunning) it
                        else it.copy(
                            remainingMs = remaining,
                            overlayRefreshTick = it.overlayRefreshTick + 1
                        )
                    }
                    lastTickMs = now
                }
                checkFocusGuard(current, now)
                delay(minOf(tickIntervalMs.coerceAtLeast(1L), remaining).coerceAtLeast(1L))
            }
        }
    }

    private fun checkFocusGuard(current: PomodoroState, now: Long) {
        if (current.phase != PomodoroPhase.FOCUS_RUNNING || !current.enhancedMode) return
        if (lastGuardCheckMs != 0L && now - lastGuardCheckMs < 1_000L) return
        lastGuardCheckMs = now
        if (focusGuard.isCurrentProcessForeground()) {
            alertArmed = true
        } else if (alertArmed) {
            _leftAppAlert.value = true
            alertArmed = false
        }
    }

    private fun completeTimedPhase(now: Long) {
        if (disposed) return
        val current = _state.value
        if (!current.phase.isRunning) return
        timerJob?.cancel()
        timerJob = null
        val quote = PomodoroEngine.pickEncouragingQuote(now)
        when (current.phase) {
            PomodoroPhase.FOCUS_RUNNING -> {
                val minutes = focusPlannedMinutes.coerceIn(MIN_FOCUS_MINUTES, MAX_FOCUS_MINUTES)
                val session = PomodoroSession(
                    dayKey = PomodoroEngine.todayDayKey(now),
                    startedAt = focusStartedAt.takeIf { it > 0L } ?: (now - minutes * MINUTE_MS),
                    endedAt = now,
                    focusMinutes = minutes,
                    plannedMinutes = minutes,
                    completed = true,
                    enhancedMode = focusEnhancedMode
                )
                alertArmed = true
                _leftAppAlert.value = false
                _phaseCompletedEvent.value = "专注完成：${minutes} 分钟专注已记录，起身休息一下吧。"
                _state.update {
                    it.copy(
                        phase = PomodoroPhase.FINISHED_FOCUS,
                        remainingMs = 0L,
                        endEpochMs = 0L,
                        finishedQuote = quote,
                        overlayRefreshTick = it.overlayRefreshTick + 1
                    )
                }
                scope.launch {
                    runCatching { pomodoroDao.insert(session) }
                    refreshStats()
                }
            }
            PomodoroPhase.BREAK_RUNNING -> {
                alertArmed = true
                _leftAppAlert.value = false
                _phaseCompletedEvent.value = "休息结束：活动一下肩颈，准备开始下一轮专注。"
                _state.update {
                    it.copy(
                        phase = PomodoroPhase.FINISHED_BREAK,
                        remainingMs = 0L,
                        endEpochMs = 0L,
                        finishedQuote = quote,
                        overlayRefreshTick = it.overlayRefreshTick + 1
                    )
                }
            }
            else -> Unit
        }
    }

    private fun persistConfig() {
        if (disposed) return
        scope.launch {
            configMutex.withLock {
                val current = _state.value
                runCatching {
                    settingsStore.setPomodoroConfig(
                        focusMin = current.focusMinutes,
                        breakMin = current.breakMinutes,
                        enhanced = current.enhancedMode
                    )
                }
            }
        }
    }

    private suspend fun refreshStats() {
        statsMutex.withLock {
            val sessions = runCatching { pomodoroDao.allSessions() }.getOrNull()
            if (sessions != null) {
                val summary = PomodoroEngine.aggregateStats(
                    sessions = sessions,
                    todayKey = PomodoroEngine.todayDayKey(clock())
                )
                _state.update { it.copy(stats = summary) }
            }
        }
    }

    private companion object {
        const val MINUTE_MS = 60_000L
        const val MIN_FOCUS_MINUTES = 5
        const val MAX_FOCUS_MINUTES = 90
        const val MIN_BREAK_MINUTES = 1
        const val MAX_BREAK_MINUTES = 30
    }
}
