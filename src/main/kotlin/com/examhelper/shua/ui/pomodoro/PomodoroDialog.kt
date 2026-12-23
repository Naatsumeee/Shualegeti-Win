package com.examhelper.shua.ui.pomodoro

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.data.pomodoro.DesktopPomodoroController
import com.examhelper.shua.data.pomodoro.PomodoroEngine
import com.examhelper.shua.data.pomodoro.PomodoroPhase
import com.examhelper.shua.data.pomodoro.PomodoroState
import com.examhelper.shua.ui.theme.FrostedDialog
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors

@Composable
fun PomodoroDialog(
    controller: DesktopPomodoroController,
    onDismiss: () -> Unit
) {
    val state by controller.state.collectAsState()
    val extra = shuaColors
    val accent = state.phase.accentColor(extra)
    val active = state.phase.isActive

    FrostedDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(530.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 610.dp)
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Filled.Timer, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                Text(
                    text = "番茄钟",
                    style = serifTitle(20.sp, FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.weight(1f))
                if (state.enhancedMode && active) {
                    Text(
                        text = "防切出已开启",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.amber
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "关闭番茄钟",
                        tint = extra.inkSoft,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CountdownRing(state = state, accent = accent, modifier = Modifier.size(156.dp))
                Column(
                    Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.finishedQuote.isNotBlank()) {
                        val quoteShape = RoundedCornerShape(10.dp)
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(quoteShape)
                                .background(extra.terracottaSoft.copy(alpha = if (extra.isDark) 0.45f else 0.55f))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = state.finishedQuote,
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.ink,
                                textAlign = TextAlign.Start
                            )
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val primaryIcon: ImageVector
                        val primaryLabel: String
                        val primaryAction: () -> Unit
                        when {
                            active -> {
                                primaryIcon = if (state.phase.isRunning) Icons.Filled.Pause else Icons.Filled.PlayArrow
                                primaryLabel = if (state.phase.isRunning) "暂停" else "继续"
                                primaryAction = { controller.togglePause() }
                            }
                            state.phase == PomodoroPhase.FINISHED_FOCUS -> {
                                primaryIcon = Icons.Filled.PlayArrow
                                primaryLabel = "开始休息"
                                primaryAction = { controller.startBreak() }
                            }
                            else -> {
                                primaryIcon = Icons.Filled.PlayArrow
                                primaryLabel = "开始专注"
                                primaryAction = { controller.startFocus() }
                            }
                        }
                        Button(
                            onClick = primaryAction,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                        ) {
                            Icon(primaryIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(primaryLabel, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { controller.reset() },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text("重置", maxLines = 1)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { controller.skipPhase() },
                            enabled = state.phase != PomodoroPhase.IDLE,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                        ) {
                            Icon(Icons.Filled.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("跳过", maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { controller.startFocus() },
                            enabled = state.phase != PomodoroPhase.FOCUS_RUNNING,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                        ) {
                            Text("开始专注", maxLines = 1)
                        }
                    }
                    FilledTonalButton(
                        onClick = { controller.startBreak() },
                        enabled = state.phase != PomodoroPhase.BREAK_RUNNING,
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)
                    ) {
                        Text("开始休息", maxLines = 1)
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DurationStepper(
                    label = "专注时长",
                    minutes = state.focusMinutes,
                    canDecrease = !active && state.focusMinutes > 5,
                    canIncrease = !active && state.focusMinutes < 90,
                    onDecrease = { controller.setFocusMinutes(state.focusMinutes - 5) },
                    onIncrease = { controller.setFocusMinutes(state.focusMinutes + 5) },
                    modifier = Modifier.weight(1f)
                )
                DurationStepper(
                    label = "休息时长",
                    minutes = state.breakMinutes,
                    canDecrease = !active && state.breakMinutes > 1,
                    canIncrease = !active && state.breakMinutes < 30,
                    onDecrease = { controller.setBreakMinutes(state.breakMinutes - 1) },
                    onIncrease = { controller.setBreakMinutes(state.breakMinutes + 1) },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "防切出增强模式",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "专注时切到其他窗口会提醒你回到刷题",
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.inkFaint
                    )
                }
                Switch(
                    checked = state.enhancedMode,
                    onCheckedChange = { controller.setEnhancedMode(it) }
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatPill(
                    title = "今日专注",
                    count = state.stats.todayCount,
                    minutes = state.stats.todayMinutes,
                    modifier = Modifier.weight(1f)
                )
                StatPill(
                    title = "累计专注",
                    count = state.stats.totalCount,
                    minutes = state.stats.totalMinutes,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun CountdownRing(
    state: PomodoroState,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val progress = PomodoroEngine.progressRemaining(state.remainingMs, state.totalDurationMs).coerceIn(0f, 1f)
    val track = extra.creamLineStrong.copy(alpha = if (extra.isDark) 0.65f else 0.45f)
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 10.dp.toPx()
            val radius = (size.minDimension - stroke) / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            drawCircle(color = track, radius = radius, center = center, style = Stroke(width = stroke))
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = 360f * progress,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            drawCircle(
                color = accent.copy(alpha = if (extra.isDark) 0.12f else 0.08f),
                radius = (radius - stroke * 0.9f).coerceAtLeast(0f),
                center = center
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = state.phase.displayLabel(),
                style = MaterialTheme.typography.labelMedium,
                color = extra.inkSoft,
                maxLines = 1
            )
            Text(
                text = PomodoroEngine.formatCountdown(state.remainingMs),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = accent,
                maxLines = 1
            )
            if (state.finishedQuote.isNotBlank()) {
                Text(
                    text = "本轮完成",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkFaint,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun DurationStepper(
    label: String,
    minutes: Int,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .border(1.dp, extra.creamLine, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            StepperButton(Icons.Filled.Remove, "减少$label", canDecrease, onDecrease)
            Text(
                text = "$minutes 分钟",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            StepperButton(Icons.Filled.Add, "增加$label", canIncrease, onIncrease)
        }
    }
}

@Composable
private fun StepperButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val extra = shuaColors
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(if (enabled) extra.ivorySunken else Color.Transparent)
            .border(
                1.dp,
                if (enabled) extra.creamLineStrong else extra.creamLine.copy(alpha = 0.4f),
                CircleShape
            )
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(15.dp),
            tint = if (enabled) extra.ink else extra.inkFaint.copy(alpha = 0.45f)
        )
    }
}

@Composable
private fun StatPill(
    title: String,
    count: Int,
    minutes: Int,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .border(1.dp, extra.creamLine, shape)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
        Row(
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = "$count 次",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "$minutes 分钟",
                style = MaterialTheme.typography.labelSmall,
                color = extra.inkSoft
            )
        }
    }
}
