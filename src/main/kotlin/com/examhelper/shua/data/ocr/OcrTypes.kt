package com.examhelper.shua.data.ocr

import java.awt.image.BufferedImage

data class OcrBlock(
    val text: String,
    val box: Box
)

data class OcrPageResult(
    val text: String,
    val blocks: List<OcrBlock>,
    val layout: PageLayout = PageLayout.NONE
)

interface OcrProvider {
    val concurrency: Int
    val displayLanes: Int

    suspend fun recognize(image: BufferedImage, detectOrientation: Boolean = true): OcrPageResult
    suspend fun analyzeLayout(image: BufferedImage): PageLayout
}

object RapidOcrConcurrency {
    const val MIN = 1
    const val MAX = 4
    const val DEFAULT = 1

    fun clamp(level: Int): Int = level.coerceIn(MIN, MAX)
}

internal fun loadModelResource(path: String): ByteArray {
    val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream(path)
        ?: OcrProvider::class.java.classLoader.getResourceAsStream(path)
        ?: throw IllegalStateException("缺少模型资源：$path")
    return stream.use { it.readBytes() }
}
