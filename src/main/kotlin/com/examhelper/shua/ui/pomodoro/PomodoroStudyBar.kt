package com.examhelper.shua.ui.pomodoro

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.data.pomodoro.PomodoroEngine
import com.examhelper.shua.data.pomodoro.PomodoroPhase
import com.examhelper.shua.data.pomodoro.PomodoroState
import com.examhelper.shua.ui.theme.ShuaExtraColors
import com.examhelper.shua.ui.theme.shuaColors

internal fun PomodoroPhase.displayLabel(): String = when (this) {
    PomodoroPhase.IDLE -> "待开始"
    PomodoroPhase.FOCUS_RUNNING -> "专注中"
    PomodoroPhase.FOCUS_PAUSED -> "专注已暂停"
    PomodoroPhase.BREAK_RUNNING -> "休息中"
    PomodoroPhase.BREAK_PAUSED -> "休息已暂停"
    PomodoroPhase.FINISHED_FOCUS -> "专注完成"
    PomodoroPhase.FINISHED_BREAK -> "休息结束"
}

internal fun PomodoroPhase.accentColor(extra: ShuaExtraColors): Color = when (this) {
    PomodoroPhase.IDLE -> extra.terracotta
    PomodoroPhase.FOCUS_RUNNING -> extra.terracotta
    PomodoroPhase.FOCUS_PAUSED -> extra.amber
    PomodoroPhase.BREAK_RUNNING -> extra.verdant
    PomodoroPhase.BREAK_PAUSED -> extra.amber
    PomodoroPhase.FINISHED_FOCUS -> extra.verdant
    PomodoroPhase.FINISHED_BREAK -> extra.terracotta
}

@Composable
fun PomodoroStudyBar(
    state: PomodoroState,
    onTogglePause: () -> Unit,
    onSkip: () -> Unit,
    onOpenDialog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val phase = state.phase
    val accent = phase.accentColor(extra)
    val progress = PomodoroEngine.progressRemaining(state.remainingMs, state.totalDurationMs).coerceIn(0f, 1f)
    val shape = RoundedCornerShape(10.dp)
    val interaction = remember { MutableInteractionSource() }

    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .height(20.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.95f))
            .border(1.dp, accent.copy(alpha = 0.35f), shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onOpenDialog)
    ) {
        Row(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.size(6.dp))
            Text(
                text = phase.displayLabel(),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                color = extra.inkSoft,
                maxLines = 1
            )
            Spacer(Modifier.size(6.dp))
            Text(
                text = PomodoroEngine.formatCountdown(state.remainingMs),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = accent,
                maxLines = 1
            )
            if (state.enhancedMode) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "增强",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = extra.amber,
                    maxLines = 1
                )
            }
            Spacer(Modifier.weight(1f))
            StudyBarIconButton(
                icon = if (phase.isRunning) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = if (phase.isRunning) "暂停" else "继续",
                onClick = onTogglePause
            )
            Spacer(Modifier.size(4.dp))
            StudyBarIconButton(
                icon = Icons.Filled.SkipNext,
                contentDescription = "跳过当前阶段",
                onClick = onSkip
            )
        }
        Box(
            Modifier.fillMaxWidth().height(1.5.dp).background(accent.copy(alpha = 0.16f))
        ) {
            Box(
                Modifier.fillMaxWidth(progress).height(1.5.dp).background(accent)
            )
        }
    }
}

@Composable
private fun StudyBarIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    val extra = shuaColors
    Box(
        Modifier
            .size(16.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(11.dp),
            tint = extra.inkSoft
        )
    }
}
