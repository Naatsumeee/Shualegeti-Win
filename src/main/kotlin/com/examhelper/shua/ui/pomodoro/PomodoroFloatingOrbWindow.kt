package com.examhelper.shua.ui.pomodoro

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.examhelper.shua.data.pomodoro.DesktopPomodoroController
import com.examhelper.shua.data.pomodoro.PomodoroEngine
import com.examhelper.shua.data.pomodoro.PomodoroPhase
import java.awt.GraphicsEnvironment

@Composable
fun PomodoroFloatingOrbWindow(
    controller: DesktopPomodoroController,
    onRestoreMainWindow: () -> Unit
) {
    val state by controller.state.collectAsState()
    val dark = isSystemInDarkTheme()
    val density = LocalDensity.current
    val orbSizeDp = 96.dp
    val orbSize = 96f
    val marginDp = 10f
    val snapThresholdDp = 28f

    val bounds = remember {
        runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull()
    }
    val densityScale = density.density.coerceAtLeast(0.1f)
    val screenXDp = ((bounds?.x ?: 0) / densityScale).toFloat()
    val screenYDp = ((bounds?.y ?: 0) / densityScale).toFloat()
    val screenWidthDp = ((bounds?.width ?: 1920) / densityScale).toFloat()
    val screenHeightDp = ((bounds?.height ?: 1080) / densityScale).toFloat()

    var xDp by remember {
        mutableStateOf((screenXDp + screenWidthDp - orbSize - marginDp).coerceAtLeast(screenXDp + marginDp))
    }
    var yDp by remember {
        mutableStateOf((screenYDp + marginDp).coerceAtLeast(screenYDp + marginDp))
    }
    val windowState = rememberWindowState(
        width = orbSizeDp,
        height = orbSizeDp,
        position = WindowPosition(xDp.dp, yDp.dp)
    )

    Window(
        onCloseRequest = { controller.setOrbVisible(false) },
        state = windowState,
        title = "番茄钟悬浮球",
        transparent = true,
        undecorated = true,
        alwaysOnTop = true,
        resizable = false,
        focusable = true
    ) {
        val accent = when (state.phase) {
            PomodoroPhase.BREAK_RUNNING -> Color(0xFF3F6B4A)
            PomodoroPhase.BREAK_PAUSED -> Color(0xFFD97706)
            PomodoroPhase.FOCUS_PAUSED -> Color(0xFFD97706)
            else -> Color(0xFFD97757)
        }
        val progress = PomodoroEngine.progressRemaining(state.remainingMs, state.totalDurationMs).coerceIn(0f, 1f)
        val innerColor = if (dark) Color(0xF2252523) else Color(0xF7FFFDF8)
        val trackColor = if (dark) Color(0x66FFFFFF) else Color(0x33000000)
        val textColor = if (dark) Color(0xFFF4EFE4) else Color(0xFF2B211B)
        val interaction = remember { MutableInteractionSource() }
        val hovered by interaction.collectIsHoveredAsState()

        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .pointerHoverIcon(PointerIcon.Hand)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDrag = { change, dragAmount ->
                            change.consume()
                            xDp = (xDp + dragAmount.x / densityScale)
                                .coerceIn(screenXDp, (screenXDp + screenWidthDp - orbSize).coerceAtLeast(screenXDp))
                            yDp = (yDp + dragAmount.y / densityScale)
                                .coerceIn(screenYDp, (screenYDp + screenHeightDp - orbSize).coerceAtLeast(screenYDp))
                            windowState.position = WindowPosition(xDp.dp, yDp.dp)
                        },
                        onDragEnd = {
                            val left = xDp - screenXDp
                            val right = screenXDp + screenWidthDp - (xDp + orbSize)
                            val top = yDp - screenYDp
                            val bottom = screenYDp + screenHeightDp - (yDp + orbSize)
                            xDp = when {
                                left < snapThresholdDp -> screenXDp + marginDp
                                right < snapThresholdDp -> screenXDp + screenWidthDp - orbSize - marginDp
                                else -> xDp
                            }
                            yDp = when {
                                top < snapThresholdDp -> screenYDp + marginDp
                                bottom < snapThresholdDp -> screenYDp + screenHeightDp - orbSize - marginDp
                                else -> yDp
                            }
                            windowState.position = WindowPosition(xDp.dp, yDp.dp)
                        }
                    )
                }
        ) {
            Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                val stroke = 5.dp.toPx()
                val radius = (size.minDimension - stroke) / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                val topLeft = Offset(center.x - radius, center.y - radius)
                val arcSize = Size(radius * 2f, radius * 2f)
                drawCircle(
                    color = Color.Black.copy(alpha = 0.22f),
                    radius = radius + 1.5.dp.toPx(),
                    center = center + Offset(0f, 1.dp.toPx())
                )
                drawCircle(color = innerColor, radius = radius, center = center)
                drawCircle(color = trackColor, radius = radius, center = center, style = Stroke(width = stroke))
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }

            Text(
                text = PomodoroEngine.formatCountdown(state.remainingMs),
                modifier = Modifier.align(Alignment.Center),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                ),
                color = textColor,
                maxLines = 1
            )

            Box(
                Modifier
                    .fillMaxSize()
                    .hoverable(interaction),
                contentAlignment = Alignment.Center
            ) {
                if (hovered) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 7.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.Black.copy(alpha = 0.58f))
                            .padding(horizontal = 3.dp, vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OrbMiniButton(
                            icon = if (state.phase.isRunning) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (state.phase.isRunning) "暂停" else "继续",
                            onClick = { controller.togglePause() }
                        )
                        OrbMiniButton(
                            icon = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "打开主窗口",
                            onClick = onRestoreMainWindow
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OrbMiniButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.16f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(13.dp),
            tint = Color.White
        )
    }
}
