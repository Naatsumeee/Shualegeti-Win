package com.examhelper.shua.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 桌面端统一物理动效曲线（Arc / macOS 弹性风格）。
 */
object ShuaMotion {
    val SpringSnappy = spring<Float>(dampingRatio = 0.72f, stiffness = 460f)
    val SpringBouncy = spring<Float>(dampingRatio = 0.62f, stiffness = 360f)
    val SpringGentle = spring<Float>(dampingRatio = 0.85f, stiffness = 260f)

    fun <T> snappySpring() = spring<T>(dampingRatio = 0.74f, stiffness = 440f)
    fun <T> gentleSpring() = spring<T>(dampingRatio = 0.86f, stiffness = 260f)
    fun <T> bouncySpring() = spring<T>(dampingRatio = 0.62f, stiffness = 360f)
}

/** 悬停微抬 + 按压回弹缩放修饰器。 */
fun Modifier.springInteractive(
    interactionSource: MutableInteractionSource,
    hoverScale: Float = 1.015f,
    pressScale: Float = 0.965f,
    enabled: Boolean = true
): Modifier = composed {
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val target = when {
        !enabled -> 1f
        pressed -> pressScale
        hovered -> hoverScale
        else -> 1f
    }
    val scale by animateFloatAsState(
        targetValue = target,
        animationSpec = if (pressed) ShuaMotion.SpringSnappy else ShuaMotion.SpringBouncy,
        label = "springInteractive"
    )
    this
        .hoverable(interactionSource = interactionSource, enabled = enabled)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
}

/**
 * 全局流光毛玻璃背景层（Arc / macOS 风格）。
 * - 3 枚主题色融合的径向环境光斑缓慢呼吸漂移，并经 Skia `Modifier.blur(56.dp)` 柔化。
 * - `flatSurface` 风格（极简水墨 E-Ink / 瑞士包豪斯）自动禁用光斑与模糊，保持纯平锐利。
 */
@Composable
fun AuroraGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val extra = shuaColors
    val scheme = MaterialTheme.colorScheme
    val baseBg by animateColorAsState(scheme.background, tween(360, easing = FastOutSlowInEasing), label = "auroraBg")
    val orbA by animateColorAsState(
        scheme.primary.copy(alpha = if (extra.isDark) 0.24f else 0.17f),
        tween(420),
        label = "orbA"
    )
    val orbB by animateColorAsState(
        extra.sage.copy(alpha = if (extra.isDark) 0.20f else 0.16f),
        tween(420),
        label = "orbB"
    )
    val orbC by animateColorAsState(
        extra.amber.copy(alpha = if (extra.isDark) 0.18f else 0.15f),
        tween(420),
        label = "orbC"
    )

    Box(modifier.fillMaxSize().background(baseBg)) {
        if (!extra.flatSurface) {
            val transition = rememberInfiniteTransition(label = "auroraDrift")
            val phase by transition.animateFloat(
                initialValue = 0f,
                targetValue = (2.0 * PI).toFloat(),
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 22_000, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "auroraPhase"
            )
            val breath by transition.animateFloat(
                initialValue = 0.88f,
                targetValue = 1.12f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 9_500, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "auroraBreath"
            )
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .blur(if (extra.useGlass) 62.dp else 44.dp)
            ) {
                val w = size.width
                val h = size.height
                val minSide = minOf(w, h).coerceAtLeast(1f)

                val c1 = Offset(
                    x = w * (0.18f + 0.08f * cos(phase)),
                    y = h * (0.20f + 0.09f * sin(phase * 0.8f))
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(orbA, Color.Transparent),
                        center = c1,
                        radius = minSide * 0.62f * breath
                    ),
                    radius = minSide * 0.62f * breath,
                    center = c1
                )

                val c2 = Offset(
                    x = w * (0.82f + 0.07f * sin(phase * 0.9f)),
                    y = h * (0.28f + 0.10f * cos(phase))
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(orbB, Color.Transparent),
                        center = c2,
                        radius = minSide * 0.56f * (2f - breath)
                    ),
                    radius = minSide * 0.56f * (2f - breath),
                    center = c2
                )

                val c3 = Offset(
                    x = w * (0.54f + 0.10f * cos(phase + 2.1f)),
                    y = h * (0.84f + 0.07f * sin(phase + 1.4f))
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(orbC, Color.Transparent),
                        center = c3,
                        radius = minSide * 0.58f * breath
                    ),
                    radius = minSide * 0.58f * breath,
                    center = c3
                )
            }
        }
        content()
    }
}

/**
 * 分层重毛玻璃容器：高透填充 + 顶部镜面高光 + 渐变玻璃描边 + 柔和阴影。
 * 在纯平风格（E-Ink / 包豪斯）下自动退化为 crisp 实心 + 描边。
 */
@Composable
fun FrostedGlassPanel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(shuaColors.cardRadius),
    elevation: Dp = 12.dp,
    alphaScale: Float = 1f,
    highlightBorder: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val extra = shuaColors
    val scheme = MaterialTheme.colorScheme
    val isFrosted = extra.useGlass && !extra.flatSurface
    val baseAlpha = when {
        !isFrosted -> 1f
        extra.isCustom -> (extra.glassAlpha * alphaScale).coerceIn(0.42f, 0.96f)
        extra.isDark -> (0.58f * alphaScale).coerceIn(0.40f, 0.92f)
        else -> (0.64f * alphaScale).coerceIn(0.42f, 0.92f)
    }
    val fillTarget = if (isFrosted) extra.glassFill.copy(alpha = baseAlpha) else scheme.surface
    val fill by animateColorAsState(fillTarget, tween(260), label = "frostedFill")
    val topRim = highlightBorder ?: extra.glassStroke.copy(
        alpha = if (isFrosted) (if (extra.isDark) 0.34f else 0.78f) else 0.95f
    )
    val bottomRim = highlightBorder?.copy(alpha = 0.28f) ?: extra.glassStroke.copy(
        alpha = if (isFrosted) (if (extra.isDark) 0.08f else 0.24f) else 0.95f
    )

    val containerModifier = modifier
        .then(
            if (isFrosted && elevation > 0.dp) {
                Modifier.shadow(
                    elevation = elevation,
                    shape = shape,
                    clip = false,
                    ambientColor = extra.shadowAmbient,
                    spotColor = extra.shadowSpot
                )
            } else {
                Modifier
            }
        )
        .clip(shape)
        .background(fill)
        .then(
            if (isFrosted) {
                Modifier.background(
                    Brush.verticalGradient(
                        0f to Color.White.copy(alpha = if (extra.isDark) 0.11f else 0.56f),
                        0.32f to Color.White.copy(alpha = if (extra.isDark) 0.03f else 0.14f),
                        1f to Color.White.copy(alpha = if (extra.isDark) 0.01f else 0.06f)
                    )
                )
            } else {
                Modifier
            }
        )
        .border(
            width = if (isFrosted) 1.dp else extra.borderWidth,
            brush = Brush.verticalGradient(0f to topRim, 1f to bottomRim),
            shape = shape
        )

    Box(modifier = containerModifier, content = content)
}

/**
 * 弹簧缩放 + 渐隐模糊遮罩弹窗容器，统一桌面端所有 Modal 质感与进场节奏。
 */
@Composable
fun FrostedDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    dismissOnClickOutside: Boolean = true,
    content: @Composable BoxScope.() -> Unit
) {
    val extra = shuaColors
    val entrance = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        entrance.animateTo(1f, animationSpec = ShuaMotion.SpringBouncy)
    }
    val progress = entrance.value.coerceIn(0f, 1.15f)
    val scale = 0.93f + 0.07f * progress
    val alpha = entrance.value.coerceIn(0f, 1f)

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnClickOutside
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = (if (extra.isDark) 0.52f else 0.30f) * alpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { if (dismissOnClickOutside) onDismissRequest() },
            contentAlignment = Alignment.Center
        ) {
            FrostedGlassPanel(
                shape = shape,
                elevation = if (extra.flatSurface) 0.dp else 28.dp,
                alphaScale = if (extra.isDark) 1.28f else 1.22f,
                modifier = modifier
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        this.alpha = alpha
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* 阻止点击卡片内部穿透关闭 */ },
                content = content
            )
        }
    }
}
