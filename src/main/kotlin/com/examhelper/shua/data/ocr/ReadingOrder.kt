package com.examhelper.shua.data.ocr

object ReadingOrder {

    fun rebuildReadingOrder(
        blocks: List<OcrBlock>,
        pageWidth: Int,
        layout: PageLayout = PageLayout.NONE
    ): String {
        if (blocks.isEmpty()) return ""

        // 页眉里的「第X章」是整章唯一的章号来源；书名和页码仍然丢弃。
        val chapterHeaders = if (layout.noiseBoxes.isEmpty()) emptyList()
        else blocks.filter { block ->
            LayoutAnalyzer.isNoise(block.box, layout) && LayoutAnalyzer.isChapterHeader(block.text)
        }.sortedWith(compareBy({ it.box.top }, { it.box.left }))
            .map { it.text.trim() }
            .distinct()
        val headerSet = chapterHeaders.toHashSet()
        val kept = if (layout.noiseBoxes.isEmpty()) blocks
        else blocks.filter { block ->
            !LayoutAnalyzer.isNoise(block.box, layout) && block.text.trim() !in headerSet
        }
        if (kept.isEmpty()) return chapterHeaders.joinToString("\n")

        if (pageWidth <= 0) return kept.joinToString("\n") { it.text }

        if (layout.analyzed) {
            return prependChapterHeaders(chapterHeaders, orderedByLayout(kept, layout))
        }

        val gutter = LayoutAnalyzer.detectGutters(kept.map { it.box }, pageWidth)
        if (gutter.isNotEmpty()) {
            return prependChapterHeaders(
                chapterHeaders,
                orderedByLayout(kept, layout.copy(columnCuts = gutter))
            )
        }
        return prependChapterHeaders(
            chapterHeaders,
            sortByLines(kept).joinToString("\n") { it.text }
        )
    }

    private fun prependChapterHeaders(headers: List<String>, body: String): String =
        (headers + body.takeIf { it.isNotBlank() }).filterNotNull().joinToString("\n")

    private fun orderedByLayout(blocks: List<OcrBlock>, layout: PageLayout): String {
        val spanning = mutableListOf<OcrBlock>()
        val byCol = Array(layout.columnCuts.size + 1) { mutableListOf<OcrBlock>() }

        for (block in blocks) {
            val box = block.box
            val startCol = LayoutAnalyzer.columnOf(box, layout)
            val endCol = LayoutAnalyzer.columnAt((box.right - 1).coerceAtLeast(box.left), layout)
            if (startCol != endCol) spanning.add(block) else byCol[startCol].add(block)
        }

        val out = StringBuilder()
        fun append(text: String) {
            if (text.isBlank()) return
            if (out.isNotEmpty()) out.append('\n')
            out.append(text)
        }

        append(sortByLines(spanning).joinToString("\n") { it.text })
        for (col in byCol.indices) {
            append(sortByLines(byCol[col]).joinToString("\n") { it.text })
        }
        return out.toString()
    }

    private fun sortByLines(blocks: List<OcrBlock>): List<OcrBlock> {
        if (blocks.isEmpty()) return blocks
        val rows = mutableListOf<MutableList<OcrBlock>>()
        for (block in blocks.sortedBy { it.box.centerY }) {
            val row = rows.firstOrNull { existing ->
                existing.any { sameLine(it.box, block.box) }
            }
            if (row != null) row.add(block) else rows.add(mutableListOf(block))
        }
        return rows.sortedBy { row -> row.minOf { it.box.top } }
            .flatMap { row -> row.sortedBy { it.box.left } }
    }

    private fun sameLine(first: Box, second: Box): Boolean {
        val overlap = minOf(first.bottom, second.bottom) - maxOf(first.top, second.top)
        if (overlap <= 0) return false
        return overlap.toFloat() >= minOf(first.height, second.height) * 0.5f
    }
}
