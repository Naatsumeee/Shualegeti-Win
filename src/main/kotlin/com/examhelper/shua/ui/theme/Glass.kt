package com.examhelper.shua.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * 液态玻璃（Liquid Glass）视觉层，桌面端移植自 Android 版：
 * 在 CMP Desktop 上用半透明填充 + 渐变高光 + 玻璃描边 + 外阴影近似还原。
 */

private val GlassShape = RoundedCornerShape(22.dp)

/**
 * 液态玻璃容器：半透明填充 + 顶部高光渐变 + 玻璃描边 + 柔和外阴影。
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = GlassShape,
    elevation: Dp = 10.dp,
    fillAlpha: Float = 1f,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val extra = shuaColors
    val resolvedShape = if (extra.style == UiStyle.WARM_PAPER && !extra.isCustom) shape else RoundedCornerShape(extra.cardRadius)
    var base = if (!extra.useGlass) {
        val resolvedElevation = if (extra.flatSurface) 0.dp else minOf(elevation, 4.dp)
        modifier
            .then(
                if (resolvedElevation > 0.dp) {
                    Modifier.shadow(
                        elevation = resolvedElevation,
                        shape = resolvedShape,
                        clip = false,
                        ambientColor = extra.shadowAmbient,
                        spotColor = extra.shadowSpot
                    )
                } else Modifier
            )
            .clip(resolvedShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(extra.borderWidth, extra.creamLineStrong, resolvedShape)
    } else {
        val baseFillAlpha = if (extra.isCustom) extra.glassAlpha else extra.glassFill.alpha
        val fill = extra.glassFill.copy(alpha = (baseFillAlpha * fillAlpha).coerceIn(0.35f, 1f))
        modifier
            .shadow(
                elevation = elevation,
                shape = resolvedShape,
                clip = false,
                ambientColor = extra.shadowAmbient,
                spotColor = extra.shadowSpot
            )
            .clip(resolvedShape)
            .background(fill)
            .background(
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (extra.isDark) 0.06f else 0.42f),
                    0.45f to Color.Transparent,
                    1f to Color.White.copy(alpha = if (extra.isDark) 0.02f else 0.10f)
                )
            )
            .border(
                width = extra.borderWidth,
                brush = Brush.verticalGradient(
                    0f to extra.glassStroke,
                    1f to extra.glassStroke.copy(alpha = 0.18f)
                ),
                shape = resolvedShape
            )
    }
    if (onClick != null) base = base.clickable(onClick = onClick)
    Column(modifier = base) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            content()
        }
    }
}

/** 实心暖纸卡片（列表里的常规容器，不做玻璃，避免整页过度发白） */
@Composable
fun PaperCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    container: Color = MaterialTheme.colorScheme.surface,
    borderColor: Color = shuaColors.creamLine,
    elevation: Dp = 1.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val extra = shuaColors
    val resolvedShape = if (extra.style == UiStyle.WARM_PAPER && !extra.isCustom) shape else RoundedCornerShape(extra.cardRadius)
    val resolvedElevation = if (extra.flatSurface) 0.dp else elevation
    val resolvedBorder = if (borderColor == extra.creamLine && extra.flatSurface) extra.creamLineStrong else borderColor
    val resolvedContainer = if (
        extra.backgroundImageFile != null && extra.useGlass && container == MaterialTheme.colorScheme.surface
    ) {
        container.copy(alpha = extra.glassAlpha.coerceIn(0.68f, 1f))
    } else {
        container
    }
    var base = modifier
        .then(
            if (resolvedElevation > 0.dp) {
                Modifier.shadow(
                    resolvedElevation,
                    resolvedShape,
                    clip = false,
                    ambientColor = extra.shadowAmbient,
                    spotColor = extra.shadowSpot
                )
            } else Modifier
        )
        .clip(resolvedShape)
        .background(resolvedContainer)
        .border(extra.borderWidth, resolvedBorder, resolvedShape)
    if (onClick != null) base = base.clickable(onClick = onClick)
    Column(modifier = base) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            content()
        }
    }
}

/** 桌面端无系统状态栏遮挡，保留最小顶部留白即可。 */
fun Modifier.safeTopPadding(minTop: Dp = 16.dp): Modifier = this.padding(top = minTop)

/** 桌面端无手势横条，保留最小底部留白即可。 */
fun Modifier.safeBottomPadding(minBottom: Dp = 14.dp): Modifier = this.padding(bottom = minBottom)

/** 桌面端紧凑顶栏：可选返回按钮 + 衬线标题 + 右侧动作区。 */
@Composable
fun CompactTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(extra.cardRadius.coerceIn(8.dp, 24.dp))
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(shape)
            .background(if (extra.useGlass) extra.glassFill else MaterialTheme.colorScheme.surface)
            .border(extra.borderWidth, extra.creamLineStrong, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (onBack != null) {
            GlassIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                onClick = onBack
            )
        }
        Text(
            text = title,
            style = serifTitle(18.sp, FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        actions()
    }
}

/** 历史别名：保留入口便于迁移 */
@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) = CompactTopBar(title = title, modifier = modifier, onBack = onBack, actions = actions)

/** 小圆角语义标签：正确 / 错误 / 提示 / 标注 */
@Composable
fun SemanticChip(
    text: String,
    tone: ChipTone = ChipTone.Neutral,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val (bg, fg) = when (tone) {
        ChipTone.Neutral -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        ChipTone.Brand -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        ChipTone.Sage -> extra.sageSoft to extra.sage
        ChipTone.Amber -> extra.amberSoft to extra.amber
        ChipTone.Verdant -> extra.verdantSoft to extra.verdant
    }
    val chipShape = RoundedCornerShape(extra.chipRadius)
    Box(
        modifier
            .clip(chipShape)
            .background(bg)
            .then(
                if (extra.flatSurface) Modifier.border(0.75.dp, fg.copy(alpha = 0.35f), chipShape)
                else Modifier
            )
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}

enum class ChipTone { Neutral, Brand, Sage, Amber, Verdant }

/** 章节 / 分组小标题：衬线 + 细分隔线 */
@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    trailing: String? = null
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text,
            style = serifTitle(15.sp, FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (trailing != null) {
            Text(
                trailing,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

/** 圆形玻璃按钮（免填充的图标动作） */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
    borderColor: Color = shuaColors.creamLine
) {
    val extra = shuaColors
    val btnShape: Shape = if (extra.flatSurface) RoundedCornerShape(extra.cardRadius) else CircleShape
    Box(
        modifier
            .size(36.dp)
            .clip(btnShape)
            .background(containerColor)
            .border(
                extra.borderWidth,
                if (extra.flatSurface && borderColor == extra.creamLine) extra.creamLineStrong else borderColor,
                btnShape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(18.dp), tint = tint)
    }
}

/** 暖纸装饰背景：给玻璃层提供可模糊的底纹 */
@Composable
fun ParchmentBackdrop(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val extra = shuaColors
    val bgModifier = if (extra.topGlowAlpha <= 0f) {
        modifier
    } else {
        modifier.background(
            Brush.verticalGradient(
                listOf(
                    extra.terracotta.copy(alpha = extra.topGlowAlpha),
                    Color.Transparent,
                    extra.amber.copy(alpha = extra.topGlowAlpha * 0.6f)
                )
            )
        )
    }
    Box(bgModifier) {
        content(this)
    }
}

/** 是否窄屏（<380dp），用于按钮组弹性折行 */
@Composable
fun isCompactWidth(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) { size.width.toDp() } < 380.dp
}

/** 等距数据文本（分数、时长、token 数） */
@Composable
fun MonoText(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 13.sp,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    weight: FontWeight = FontWeight.Medium
) {
    Text(text, modifier = modifier, style = monoStyle(size, weight), color = color)
}
