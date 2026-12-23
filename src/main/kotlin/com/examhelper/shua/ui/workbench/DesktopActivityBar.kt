package com.examhelper.shua.ui.workbench

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.examhelper.shua.ui.theme.FrostedGlassPanel
import com.examhelper.shua.ui.theme.ShuaMotion
import com.examhelper.shua.ui.theme.shuaColors
import com.examhelper.shua.ui.theme.springInteractive

/**
 * 桌面端左侧 52dp 主导航目标（M3/M4 视图平滑挂载于此）。
 */
enum class WorkbenchDestination(val label: String, val icon: ImageVector) {
    STUDY("刷题", Icons.AutoMirrored.Filled.MenuBook),
    WRONGBOOK("错题", Icons.Filled.BookmarkBorder),
    STATS("统计", Icons.Filled.BarChart),
    KNOWLEDGE("知识", Icons.Filled.Hub),
    SEARCH("搜索", Icons.Filled.Search)
}

@Composable
fun DesktopActivityBar(
    active: WorkbenchDestination,
    onSelect: (WorkbenchDestination) -> Unit,
    onOpenPomodoro: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenAppearance: () -> Unit,
    pomodoroActive: Boolean = false,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    FrostedGlassPanel(
        shape = RoundedCornerShape(16.dp),
        elevation = 10.dp,
        alphaScale = 1.05f,
        modifier = modifier
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
            .width(52.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier.fillMaxHeight().padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WorkbenchDestination.entries.forEach { dest ->
                ActivityNavButton(
                    icon = dest.icon,
                    contentDescription = dest.label,
                    selected = active == dest,
                    onClick = { onSelect(dest) }
                )
            }
            Spacer(Modifier.weight(1f))
            HorizontalDivider(
                modifier = Modifier.width(28.dp).padding(vertical = 4.dp),
                color = extra.creamLineStrong.copy(alpha = 0.65f)
            )
            ActivityNavButton(
                icon = Icons.Filled.Timer,
                contentDescription = "番茄钟",
                selected = pomodoroActive,
                accentColor = if (pomodoroActive) extra.amber else null,
                onClick = onOpenPomodoro
            )
            ActivityNavButton(
                icon = Icons.Filled.UploadFile,
                contentDescription = "导入文档",
                selected = false,
                onClick = onOpenImport
            )
            ActivityNavButton(
                icon = Icons.Filled.Save,
                contentDescription = "备份与互通",
                selected = false,
                onClick = onOpenBackup
            )
            ActivityNavButton(
                icon = Icons.Filled.Settings,
                contentDescription = "AI 模型",
                selected = false,
                onClick = onOpenProviders
            )
            ActivityNavButton(
                icon = Icons.Filled.Palette,
                contentDescription = "外观主题",
                selected = false,
                onClick = onOpenAppearance
            )
        }
    }
}

@Composable
private fun ActivityNavButton(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
    accentColor: Color? = null
) {
    val extra = shuaColors
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val activeTint = accentColor ?: scheme.primary
    val bgColor by animateColorAsState(
        targetValue = if (selected) activeTint.copy(alpha = if (extra.isDark) 0.24f else 0.14f) else Color.Transparent,
        animationSpec = tween(180),
        label = "navBg"
    )
    val iconColor by animateColorAsState(
        targetValue = if (selected) activeTint else extra.inkSoft,
        animationSpec = tween(180),
        label = "navIcon"
    )
    val indicatorHeight by animateDpAsState(
        targetValue = if (selected) 18.dp else 0.dp,
        animationSpec = ShuaMotion.gentleSpring(),
        label = "navPill"
    )

    Box(
        modifier = Modifier
            .size(width = 44.dp, height = 38.dp)
            .springInteractive(interaction, hoverScale = 1.07f, pressScale = 0.92f)
            .clip(RoundedCornerShape(11.dp))
            .background(bgColor)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        if (indicatorHeight > 0.dp) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 2.dp)
                    .width(3.dp)
                    .height(indicatorHeight)
                    .clip(RoundedCornerShape(2.dp))
                    .background(activeTint)
            )
        }
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconColor,
            modifier = Modifier.size(20.dp)
        )
    }
}
