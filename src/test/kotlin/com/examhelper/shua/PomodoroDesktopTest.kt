package com.examhelper.shua

import com.examhelper.shua.data.pomodoro.DesktopPomodoroController
import com.examhelper.shua.data.pomodoro.PomodoroEngine
import com.examhelper.shua.data.pomodoro.PomodoroPhase
import com.examhelper.shua.data.pomodoro.Win32FocusGuard
import com.sun.jna.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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

class PomodoroDesktopTest {
    private lateinit var tempDir: File
    private lateinit var container: AppContainer
    private var controller: DesktopPomodoroController? = null
    private var now: Long = 1_700_000_000_000L

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("shua-pomodoro-desktop-test").toFile()
        container = AppContainer(tempDir)
    }

    @AfterTest
    fun tearDown() {
        runCatching { controller?.dispose() }
        runCatching { container.close() }
        tempDir.deleteRecursively()
    }

    private fun newController(): DesktopPomodoroController = DesktopPomodoroController(
        pomodoroDao = container.db.pomodoroDao(),
        settingsStore = container.settings,
        dispatcher = Dispatchers.Default,
        clock = { now },
        tickIntervalMs = 15L
    ).also { controller = it }

    private suspend fun awaitTrue(
        message: String,
        timeoutMs: Long = 5_000L,
        condition: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            delay(10)
        }
        assertTrue(condition(), "等待超时：$message")
    }

    @Test
    fun startPauseResumeResetAndSkipTransitions() = runBlocking {
        val c = newController()
        assertEquals(PomodoroPhase.IDLE, c.state.value.phase)
        assertEquals(25 * 60_000L, c.state.value.remainingMs)
        assertTrue(c.orbVisible.value)

        c.startFocus()
        val focusStart = c.state.value
        assertEquals(PomodoroPhase.FOCUS_RUNNING, focusStart.phase)
        assertEquals(25 * 60_000L, focusStart.totalDurationMs)
        assertEquals(now + 25 * 60_000L, focusStart.endEpochMs)

        now += 1_000L
        awaitTrue("计时器同步剩余时间") { c.state.value.remainingMs <= 25 * 60_000L - 1_000L }

        c.togglePause()
        val paused = c.state.value
        assertEquals(PomodoroPhase.FOCUS_PAUSED, paused.phase)
        assertEquals(0L, paused.endEpochMs)
        val pausedRemaining = paused.remainingMs
        now += 5_000L
        delay(60L)
        assertEquals(PomodoroPhase.FOCUS_PAUSED, c.state.value.phase)
        assertEquals(pausedRemaining, c.state.value.remainingMs)

        c.togglePause()
        assertEquals(PomodoroPhase.FOCUS_RUNNING, c.state.value.phase)
        assertEquals(now + pausedRemaining, c.state.value.endEpochMs)

        c.skipPhase()
        assertEquals(PomodoroPhase.BREAK_RUNNING, c.state.value.phase)
        assertEquals(5 * 60_000L, c.state.value.totalDurationMs)

        c.togglePause()
        assertEquals(PomodoroPhase.BREAK_PAUSED, c.state.value.phase)
        val breakRemaining = c.state.value.remainingMs
        c.togglePause()
        assertEquals(PomodoroPhase.BREAK_RUNNING, c.state.value.phase)
        assertEquals(now + breakRemaining, c.state.value.endEpochMs)

        c.skipPhase()
        assertEquals(PomodoroPhase.FOCUS_RUNNING, c.state.value.phase)
        assertEquals(25 * 60_000L, c.state.value.totalDurationMs)

        c.reset()
        assertEquals(PomodoroPhase.IDLE, c.state.value.phase)
        assertEquals(25 * 60_000L, c.state.value.remainingMs)
        assertEquals(0L, c.state.value.endEpochMs)

        c.setOrbVisible(false)
        assertFalse(c.orbVisible.value)
        c.setOrbVisible(true)
        assertTrue(c.orbVisible.value)
    }

    @Test
    fun completedFocusPersistsSessionAndRefreshesStats() = runBlocking {
        val c = newController()
        c.setFocusMinutes(5)
        c.setBreakMinutes(1)
        awaitTrue("设置写入 SettingsStore") {
            val settings = container.settings.settings.value
            settings.pomodoroFocusMinutes == 5 && settings.pomodoroBreakMinutes == 1
        }
        assertEquals(5, c.state.value.focusMinutes)
        assertEquals(1, c.state.value.breakMinutes)
        assertEquals(5 * 60_000L, c.state.value.remainingMs)

        c.startFocus()
        assertEquals(PomodoroPhase.FOCUS_RUNNING, c.state.value.phase)
        val focusDuration = 5 * 60_000L
        assertEquals(focusDuration, c.state.value.totalDurationMs)

        now += focusDuration + 10L
        awaitTrue("专注自然结束") { c.state.value.phase == PomodoroPhase.FINISHED_FOCUS }
        awaitTrue("专注统计刷新") {
            val stats = c.state.value.stats
            stats.todayCount == 1 && stats.todayMinutes == 5 &&
                stats.totalCount == 1 && stats.totalMinutes == 5
        }
        assertTrue(c.state.value.finishedQuote.isNotBlank())
        val focusEvent = c.phaseCompletedEvent.value
        assertNotNull(focusEvent)
        assertTrue(focusEvent.contains("专注"))
        assertFalse(c.leftAppAlert.value)

        val sessions = container.db.pomodoroDao().allSessions()
        assertEquals(1, sessions.size)
        val session = sessions.single()
        assertTrue(session.completed)
        assertEquals(5, session.focusMinutes)
        assertEquals(5, session.plannedMinutes)
        assertEquals(PomodoroEngine.todayDayKey(now), session.dayKey)
        assertEquals(now, session.endedAt)

        c.clearPhaseEvent()
        assertNull(c.phaseCompletedEvent.value)

        c.startBreak()
        assertEquals(PomodoroPhase.BREAK_RUNNING, c.state.value.phase)
        now += 60_000L + 10L
        awaitTrue("休息自然结束") { c.state.value.phase == PomodoroPhase.FINISHED_BREAK }
        val breakEvent = c.phaseCompletedEvent.value
        assertNotNull(breakEvent)
        assertTrue(breakEvent.contains("休息"))
        assertEquals(1, container.db.pomodoroDao().allSessions().size)
        assertEquals(1, c.state.value.stats.totalCount)

        c.clearPhaseEvent()
        assertNull(c.phaseCompletedEvent.value)
        c.dismissAlert()
        assertFalse(c.leftAppAlert.value)
    }

    @Test
    fun win32FocusGuardIsSafeWithoutThrowing() {
        val result = runCatching { Win32FocusGuard.isCurrentProcessForeground() }
        assertTrue(result.isSuccess, "Win32FocusGuard 不应抛出异常：${result.exceptionOrNull()}")
        val foreground = result.getOrThrow()
        if (!Platform.isWindows()) {
            assertTrue(foreground)
        }
    }
}
