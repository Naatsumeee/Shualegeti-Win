package com.examhelper.shua.data.knowledge

import kotlinx.serialization.Serializable

/** 神经图谱外观与物理力度参数。 */
@Serializable
data class GraphSettings(
    val repulsion: Float = 1800f,
    val linkDistance: Float = 120f,
    val damping: Float = 0.84f,
    val gravity: Float = 0.02f,
    val lineWidth: Float = 1.5f,
    val nodeScale: Float = 1f,
    val showLabels: Boolean = true,
    val showArrows: Boolean = true,
    val glowEnabled: Boolean = true
) {
    fun clamped(): GraphSettings = copy(
        repulsion = repulsion.coerceIn(200f, 10000f),
        linkDistance = linkDistance.coerceIn(30f, 600f),
        damping = damping.coerceIn(0.5f, 0.99f),
        gravity = gravity.coerceIn(0f, 0.5f),
        lineWidth = lineWidth.coerceIn(0.5f, 6f),
        nodeScale = nodeScale.coerceIn(0.5f, 3f)
    )
}
