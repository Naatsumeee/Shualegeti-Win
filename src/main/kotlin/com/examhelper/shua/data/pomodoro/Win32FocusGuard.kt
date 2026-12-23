package com.examhelper.shua.data.pomodoro

import com.sun.jna.Platform
import com.sun.jna.platform.win32.User32
import com.sun.jna.ptr.IntByReference

/** 轻量检测当前前台窗口是否属于本应用；非 Windows 或 JNA 异常时安全放行。 */
object Win32FocusGuard {
    fun isCurrentProcessForeground(): Boolean {
        if (!Platform.isWindows()) return true
        return runCatching {
            val hwnd = User32.INSTANCE.GetForegroundWindow() ?: return true
            val pidRef = IntByReference(0)
            User32.INSTANCE.GetWindowThreadProcessId(hwnd, pidRef)
            val foregroundPid = pidRef.value.toLong()
            foregroundPid == 0L || foregroundPid == ProcessHandle.current().pid()
        }.getOrDefault(true)
    }
}
