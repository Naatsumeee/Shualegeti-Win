package com.examhelper.shua.ui.pomodoro

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.examhelper.shua.data.pomodoro.DesktopPomodoroController
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Graphics2D
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage

@Composable
fun PomodoroSystemTray(
    controller: DesktopPomodoroController,
    onOpenMainWindow: () -> Unit,
    onExit: () -> Unit
) {
    val state by controller.state.collectAsState()
    val orbVisible by controller.orbVisible.collectAsState()
    val event by controller.phaseCompletedEvent.collectAsState()
    val openRef = rememberUpdatedState(onOpenMainWindow)
    val exitRef = rememberUpdatedState(onExit)
    val holder = remember { TrayHolder() }

    DisposableEffect(controller) {
        if (!SystemTray.isSupported()) {
            onDispose { }
        } else {
            val installed = runCatching {
                installTray(
                    controller = controller,
                    holder = holder,
                    onOpen = { openRef.value() },
                    onExit = { exitRef.value() }
                )
            }.getOrNull()
            onDispose {
                runCatching { installed?.let { SystemTray.getSystemTray().remove(it) } }
                holder.clear()
            }
        }
    }

    LaunchedEffect(state.phase, orbVisible) {
        holder.toggleItem?.label = if (state.phase.isActive) "暂停 / 继续专注" else "开始专注"
        holder.orbItem?.label = if (orbVisible) "隐藏悬浮球" else "显示悬浮球"
    }

    LaunchedEffect(event) {
        val message = event ?: return@LaunchedEffect
        holder.trayIcon?.let { tray ->
            runCatching {
                tray.displayMessage("刷了个题 · 番茄钟", message, TrayIcon.MessageType.INFO)
            }
        }
        controller.clearPhaseEvent()
    }
}

private class TrayHolder {
    var trayIcon: TrayIcon? = null
    var toggleItem: MenuItem? = null
    var orbItem: MenuItem? = null

    fun clear() {
        trayIcon = null
        toggleItem = null
        orbItem = null
    }
}

private fun installTray(
    controller: DesktopPomodoroController,
    holder: TrayHolder,
    onOpen: () -> Unit,
    onExit: () -> Unit
): TrayIcon? {
    if (!SystemTray.isSupported()) return null
    val popup = PopupMenu()

    val toggle = MenuItem(if (controller.state.value.phase.isActive) "暂停 / 继续专注" else "开始专注")
    toggle.addActionListener {
        if (controller.state.value.phase.isActive) controller.togglePause() else controller.startFocus()
    }

    val orb = MenuItem(if (controller.orbVisible.value) "隐藏悬浮球" else "显示悬浮球")
    orb.addActionListener { controller.setOrbVisible(!controller.orbVisible.value) }

    val open = MenuItem("打开主窗口")
    open.addActionListener { onOpen() }

    val exit = MenuItem("退出")
    exit.addActionListener { onExit() }

    popup.add(toggle)
    popup.add(orb)
    popup.addSeparator()
    popup.add(open)
    popup.addSeparator()
    popup.add(exit)

    val icon = TrayIcon(createTrayImage(), "刷了个题 · 番茄钟", popup)
    icon.isImageAutoSize = true
    SystemTray.getSystemTray().add(icon)
    holder.trayIcon = icon
    holder.toggleItem = toggle
    holder.orbItem = orb
    return icon
}

private fun createTrayImage(size: Int = 32): BufferedImage {
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val g: Graphics2D = image.createGraphics()
    try {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0, 0, 0, 36)
        g.fillOval(1, 2, size - 2, size - 2)
        g.color = Color(0xD9, 0x77, 0x57)
        g.fillOval(1, 1, size - 4, size - 4)
        g.color = Color.WHITE
        g.stroke = BasicStroke(2.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val pad = size * 0.27f
        g.drawOval(pad.toInt(), pad.toInt(), (size - 2 * pad).toInt(), (size - 2 * pad).toInt())
        val cx = size / 2f
        val cy = size / 2f
        g.drawLine(cx.toInt(), cy.toInt(), cx.toInt(), (cy - size * 0.16f).toInt())
        g.drawLine(cx.toInt(), cy.toInt(), (cx + size * 0.12f).toInt(), cy.toInt())
    } finally {
        g.dispose()
    }
    return image
}
