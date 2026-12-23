package com.examhelper.shua.data.ocr

import java.awt.image.BufferedImage
import kotlin.math.abs

/**
 * 版面分析出来的一个区域（段落级，不是文字行）。
 * 坐标与 OCR 的 [OcrBlock.box] 同一坐标系（原图像素）。
 */
data class LayoutRegion(
    val type: String,
    val box: Box,
    val score: Float
) {
    val isTextual: Boolean get() = type in TEXTUAL_TYPES
    val isNoise: Boolean get() = type in NOISE_TYPES
    val isTable: Boolean get() = type == "table" || type == "table_title"
    val isFormula: Boolean get() = type == "formula" || type == "formula_number"
    val isFigure: Boolean get() = type in FIGURE_TYPES
    val isFigureCaption: Boolean get() = type in CAPTION_TYPES

    companion object {
        val TEXTUAL_TYPES = setOf(
            "text", "content", "abstract", "reference",
            "paragraph_title", "figure_title", "doc_title", "aside_text"
        )
        val NOISE_TYPES = setOf("header", "footer", "header_image", "footer_image", "number")
        val FIGURE_TYPES = setOf("image", "chart")
        val CAPTION_TYPES = setOf("figure_title", "chart_title")
    }
}

data class PageLayout(
    val regions: List<LayoutRegion>,
    val columnCuts: List<Int>,
    val tableBoxes: List<Box>,
    val formulaBoxes: List<Box>,
    val noiseBoxes: List<Box>,
    val analyzed: Boolean,
    val figureBoxes: List<Box> = emptyList()
) {
    val columnCount: Int get() = columnCuts.size + 1

    companion object {
        val NONE = PageLayout(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), false)
    }
}

object LayoutAnalyzer {

    private const val SCORE_THRESH = 0.3f
    private const val MIN_GUTTER_RATIO = 0.02f
    private const val SPANNING_SKIP_RATIO = 0.72f
    private const val GUTTER_SEARCH_LO = 0.26f
    private const val GUTTER_SEARCH_HI = 0.74f

    fun analyze(engine: OnnxLayoutEngine?, image: BufferedImage): PageLayout {
        if (engine == null || image.width <= 0 || image.height <= 0) return PageLayout.NONE
        val regions = runCatching { engine.detect(image, SCORE_THRESH) }.getOrNull()
            ?: return PageLayout.NONE
        if (regions.isEmpty()) return PageLayout.NONE

        val width = image.width
        val height = image.height
        val noise = filterNoise(regions, height)
        val figures = extractFigures(regions, width, height, noise)
        return PageLayout(
            regions = regions,
            columnCuts = emptyList(),
            tableBoxes = regions.filter { it.isTable }.map { it.box },
            formulaBoxes = regions.filter { it.isFormula }.map { it.box },
            noiseBoxes = noise,
            analyzed = true,
            figureBoxes = figures
        )
    }

    fun filterNoise(regions: List<LayoutRegion>, pageHeight: Int): List<Box> =
        regions.filter {
            it.isNoise && (it.box.centerY < pageHeight * 0.12f || it.box.centerY > pageHeight * 0.88f)
        }.map { it.box }

    fun extractFigures(
        regions: List<LayoutRegion>,
        pageWidth: Int,
        pageHeight: Int,
        noiseBoxes: List<Box>
    ): List<Box> = buildMergedFigureBoxes(regions, pageWidth, pageHeight, noiseBoxes)

    fun withGutters(layout: PageLayout, boxes: List<Box>, pageWidth: Int): PageLayout {
        if (boxes.isEmpty()) return layout
        val cuts = detectGutters(boxes, pageWidth)
        return if (cuts == layout.columnCuts) layout else layout.copy(columnCuts = cuts)
    }

    private fun boxIntersectionArea(a: Box, b: Box): Long {
        val ix1 = maxOf(a.left, b.left)
        val iy1 = maxOf(a.top, b.top)
        val ix2 = minOf(a.right, b.right)
        val iy2 = minOf(a.bottom, b.bottom)
        return (ix2 - ix1).coerceAtLeast(0).toLong() * (iy2 - iy1).coerceAtLeast(0).toLong()
    }

    private fun boxIou(a: Box, b: Box): Float {
        val inter = boxIntersectionArea(a, b)
        if (inter <= 0L) return 0f
        val areaA = a.width.toLong() * a.height.toLong()
        val areaB = b.width.toLong() * b.height.toLong()
        val union = (areaA + areaB - inter).coerceAtLeast(1L)
        return inter.toFloat() / union.toFloat()
    }

    private fun boxOverlapMinRatio(a: Box, b: Box): Float {
        val inter = boxIntersectionArea(a, b)
        if (inter <= 0L) return 0f
        val minArea = minOf(
            a.width.toLong() * a.height.toLong(),
            b.width.toLong() * b.height.toLong()
        ).coerceAtLeast(1L)
        return inter.toFloat() / minArea.toFloat()
    }

    private fun unionBox(a: Box, b: Box): Box = Box(
        left = minOf(a.left, b.left),
        top = minOf(a.top, b.top),
        right = maxOf(a.right, b.right),
        bottom = maxOf(a.bottom, b.bottom)
    )

    internal fun buildMergedFigureBoxes(
        regions: List<LayoutRegion>,
        pageWidth: Int,
        pageHeight: Int,
        noiseBoxes: List<Box>
    ): List<Box> {
        val minFigArea = (pageWidth.toLong() * pageHeight.toLong()) / 200L
        val rawFigures = regions.filter { region ->
            if (!region.isFigure || region.score < 0.40f) return@filter false
            val box = region.box
            if (box.width < 64 || box.height < 64) return@filter false
            if (box.width.toLong() * box.height.toLong() < minFigArea) return@filter false
            noiseBoxes.none { noise -> boxOverlapMinRatio(box, noise) >= 0.5f }
        }.sortedByDescending { it.score }

        val deduped = mutableListOf<Box>()
        for (region in rawFigures) {
            val box = region.box
            val matchIdx = deduped.indexOfFirst { kept ->
                boxIou(kept, box) >= 0.35f || boxOverlapMinRatio(kept, box) >= 0.65f
            }
            if (matchIdx < 0) {
                deduped += box
            } else if (boxIou(deduped[matchIdx], box) >= 0.50f) {
                deduped[matchIdx] = unionBox(deduped[matchIdx], box)
            }
        }
        if (deduped.isEmpty()) return emptyList()

        val captions = regions.filter { region ->
            region.isFigureCaption &&
                region.score >= 0.25f &&
                noiseBoxes.none { noise -> boxOverlapMinRatio(region.box, noise) >= 0.5f }
        }.map { it.box }

        for (caption in captions) {
            val bestIdx = deduped.indices.filter { idx ->
                val figure = deduped[idx]
                val hOverlap = (minOf(caption.right, figure.right) - maxOf(caption.left, figure.left))
                    .coerceAtLeast(0)
                val horizOk = hOverlap >= minOf(caption.width, figure.width) * 0.25f ||
                    caption.centerX in (figure.left - 48)..(figure.right + 48)
                if (!horizOk) return@filter false

                val maxGap = maxOf((figure.height * 0.22f).toInt(), (pageHeight * 0.045f).toInt(), 32)
                val gapBelow = caption.top - figure.bottom
                val gapAbove = figure.top - caption.bottom
                (gapBelow in -24..maxGap) || (gapAbove in -24..maxGap)
            }.minByOrNull { idx ->
                val figure = deduped[idx]
                val vGap = maxOf(0, maxOf(caption.top - figure.bottom, figure.top - caption.bottom))
                vGap.toLong() * 10000L + abs(caption.centerX - figure.centerX)
            }
            if (bestIdx != null) {
                deduped[bestIdx] = unionBox(deduped[bestIdx], caption)
            }
        }

        val finalBoxes = mutableListOf<Box>()
        for (box in deduped) {
            val idx = finalBoxes.indexOfFirst {
                boxIou(it, box) >= 0.50f || boxOverlapMinRatio(it, box) >= 0.75f
            }
            if (idx < 0) {
                finalBoxes += box
            } else {
                finalBoxes[idx] = unionBox(finalBoxes[idx], box)
            }
        }
        return finalBoxes
    }

    private val CAPTION_PREFIX_RE = Regex(
        """^(图|Fig\.?|Figure|表)\s*[0-9一二三四五六七八九十\-–.]*""",
        RegexOption.IGNORE_CASE
    )
    private val NON_CAPTION_RE = Regex(
        """^(\d{1,4}\s*[.、．)）]|[A-Ea-e]\s*[.、．)）]|答案|参考答案|解析|第\s*[一二三四五六七八九十百零\d]+\s*[章节篇卷]|[【（(](?:A[123]|B[12]|X|填空|判断|简答|名词解释))"""
    )

    internal fun expandFiguresWithOcrCaptions(
        figureBoxes: List<Box>,
        blocks: List<OcrBlock>,
        pageWidth: Int,
        pageHeight: Int
    ): List<Box> {
        if (figureBoxes.isEmpty() || blocks.isEmpty()) return figureBoxes
        val maxGap = maxOf(36, (pageHeight * 0.028f).toInt())
        return figureBoxes.map { initialFig ->
            var fig = initialFig
            for (block in blocks) {
                val box = block.box
                val text = block.text.trim()
                if (text.isEmpty() || text.length > 30) continue
                if (box.left >= fig.left && box.top >= fig.top && box.right <= fig.right && box.bottom <= fig.bottom) continue
                if (text.endsWith("?") || text.endsWith("？") || text.endsWith(":") || text.endsWith("：")) continue
                if (NON_CAPTION_RE.containsMatchIn(text)) continue

                val horizOk = box.left >= fig.left - 48 && box.right <= fig.right + 48 && box.width <= fig.width + 80
                if (!horizOk) continue

                val gapBelow = box.top - fig.bottom
                val gapAbove = fig.top - box.bottom
                val vertOk = (gapBelow in -16..maxGap) || (gapAbove in -16..maxGap)
                if (!vertOk) continue

                val looksLikeCaption = CAPTION_PREFIX_RE.containsMatchIn(text) ||
                    (box.width <= fig.width * 0.92f && text.length <= 24 && '。' !in text)
                if (looksLikeCaption) {
                    fig = unionBox(fig, box)
                }
            }
            fig
        }
    }

    fun detectGutters(boxes: List<Box>, pageWidth: Int): List<Int> {
        if (boxes.size < 4 || pageWidth <= 0) return emptyList()

        val bins = FloatArray(pageWidth)
        for (box in boxes) {
            val x1 = box.left.coerceIn(0, pageWidth)
            val x2 = box.right.coerceIn(0, pageWidth)
            if (x2 <= x1) continue
            if ((x2 - x1) > pageWidth * SPANNING_SKIP_RATIO) continue
            val weight = box.height.toFloat().coerceAtLeast(1f)
            for (x in x1 until x2) bins[x] += weight
        }
        val mean = bins.average().toFloat()
        val threshold = mean * 0.02f

        val lo = (pageWidth * GUTTER_SEARCH_LO).toInt()
        val hi = (pageWidth * GUTTER_SEARCH_HI).toInt()
        var bestWidth = 0
        var bestStart = 0
        var bestEnd = 0
        var i = lo
        while (i < hi) {
            if (bins[i] <= threshold) {
                var j = i
                while (j < hi && bins[j] <= threshold) j++
                if (j - i > bestWidth) {
                    bestWidth = j - i
                    bestStart = i
                    bestEnd = j
                }
                i = j
            } else {
                i++
            }
        }

        if (bestWidth < pageWidth * MIN_GUTTER_RATIO) return emptyList()
        val cut = (bestStart + bestEnd) / 2

        val left = boxes.count { it.right <= cut }
        val right = boxes.count { it.left >= cut }
        val covered = left + right
        if (left < 2 || right < 2 || covered < boxes.size * 0.8f) return emptyList()
        return listOf(cut)
    }

    fun isNoise(box: Box, layout: PageLayout): Boolean =
        layout.noiseBoxes.any { noise ->
            if (!noise.contains(box.centerX, box.centerY)) return@any false
            val iw = (minOf(box.right, noise.right) - maxOf(box.left, noise.left)).coerceAtLeast(0)
            val ih = (minOf(box.bottom, noise.bottom) - maxOf(box.top, noise.top)).coerceAtLeast(0)
            val inter = iw.toLong() * ih
            val area = box.width.toLong() * box.height
            area > 0 && inter.toFloat() / area >= 0.5f
        }

    fun isChapterHeader(text: String): Boolean =
        Regex("""^\s*第\s*[一二三四五六七八九十百零\d]{1,4}\s*[章节篇卷]""")
            .containsMatchIn(text.trim())

    fun inTable(box: Box, layout: PageLayout): Boolean =
        layout.tableBoxes.any { table -> table.contains(box.centerX, box.centerY) }

    fun columnAt(x: Int, layout: PageLayout): Int {
        var col = 0
        for (cut in layout.columnCuts) if (x >= cut) col++
        return col
    }

    fun columnOf(box: Box, layout: PageLayout): Int = columnAt(box.left, layout)

    fun isBalanced(layout: PageLayout, pageWidth: Int): Boolean {
        if (layout.columnCuts.isEmpty()) return false
        val cut = layout.columnCuts.first()
        val leftMargin = abs(cut - 0f)
        val rightMargin = abs(pageWidth - cut)
        return leftMargin > pageWidth * 0.3f && rightMargin > pageWidth * 0.3f
    }
}
