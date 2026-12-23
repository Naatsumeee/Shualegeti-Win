package com.examhelper.shua.data.pdf

import com.examhelper.shua.data.db.KnowledgeNode
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.ingest.PdfBoxFontBootstrap
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.repo.KnowledgeRepository
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDFont
import org.apache.pdfbox.pdmodel.font.PDType0Font
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** 纯 JVM Apache PDFBox 导出器：内置 Noto Sans SC，A4 版式，支持中文与缺字安全降级。 */
class DesktopPdfExporter {

    fun exportBankPdf(
        bankName: String,
        questions: List<Question>,
        includeAnswers: Boolean = true,
        includeAnalysis: Boolean = true
    ): ByteArray {
        PdfBoxFontBootstrap.installOnce()
        val title = bankName.trim().ifBlank { "题库导出" }
        return writePdf(title) { canvas ->
            canvas.documentTitle(title, "题库 PDF · 共 ${questions.size} 题")
            if (questions.isEmpty()) {
                canvas.paragraph("本题库暂无题目。", fontSize = 11f, color = MUTED)
            } else {
                renderQuestions(canvas, questions, includeAnswers, includeAnalysis)
            }
        }
    }

    fun exportWrongBookPdf(
        title: String,
        items: List<Question>,
        includeAnswers: Boolean = true,
        includeAnalysis: Boolean = true
    ): ByteArray {
        val cleanTitle = title.trim().ifBlank { "错题本" }
        return writePdf(cleanTitle) { canvas ->
            canvas.documentTitle(cleanTitle, "错题整理 · 共 ${items.size} 题")
            if (items.isEmpty()) {
                canvas.paragraph("当前错题本暂无题目。", fontSize = 11f, color = MUTED)
            } else {
                renderQuestions(canvas, items, includeAnswers, includeAnalysis)
            }
        }
    }

    fun exportKnowledgeOutlinePdf(title: String, nodes: List<KnowledgeNode>): ByteArray {
        val cleanTitle = title.trim().ifBlank { "知识库大纲" }
        return writePdf(cleanTitle) { canvas ->
            canvas.documentTitle(cleanTitle, "知识点大纲 · 共 ${nodes.size} 个节点")
            if (nodes.isEmpty()) {
                canvas.paragraph("暂无知识点。", fontSize = 11f, color = MUTED)
            } else {
                val rows = KnowledgeRepository.flattenTree(nodes, emptySet())
                rows.forEach { row ->
                    val node = row.node
                    val indent = row.depth * 14f
                    val titleSize = when (row.depth) {
                        0 -> 13f
                        1 -> 11.5f
                        else -> 10.5f
                    }
                    val heading = row.outlinePrefix + node.title
                    canvas.paragraph(
                        text = heading,
                        fontSize = titleSize,
                        indent = indent,
                        color = if (row.depth == 0) INK else TITLE
                    )
                    val summary = node.summary?.trim().orEmpty()
                    if (summary.isNotEmpty()) {
                        canvas.paragraph(summary, fontSize = 9.5f, indent = indent + 12f, color = MUTED)
                    }
                    val keywords = JsonCodec.decodeStringList(node.keywordsJson)
                    if (keywords.isNotEmpty()) {
                        canvas.paragraph(
                            "关键词：${keywords.joinToString("、")}",
                            fontSize = 9f,
                            indent = indent + 12f,
                            color = MUTED
                        )
                    }
                    if (node.masteryTotal > 0) {
                        val pct = (node.masteryCorrect * 100f / node.masteryTotal).toInt()
                        canvas.paragraph(
                            "掌握度：$pct%（${node.masteryCorrect}/${node.masteryTotal}）",
                            fontSize = 9f,
                            indent = indent + 12f,
                            color = ACCENT
                        )
                    }
                    val content = node.contentMarkdown.trim()
                    if (content.isNotEmpty()) {
                        canvas.paragraph(
                            content,
                            fontSize = 10f,
                            indent = indent + 12f,
                            color = INK,
                            gapAfter = 3f
                        )
                    }
                    canvas.spacer(4f)
                }
            }
        }
    }

    private fun renderQuestions(
        canvas: PdfCanvas,
        questions: List<Question>,
        includeAnswers: Boolean,
        includeAnalysis: Boolean
    ) {
        questions.forEachIndexed { idx, q ->
            if (idx > 0) canvas.separator()
            canvas.ensureSpace(88f)
            val typeLabel = questionTypeLabel(q.type) + (q.subtype?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            val chapter = q.chapter?.trim()?.takeIf { it.isNotEmpty() }
            val meta = buildString {
                append("第 ${idx + 1} 题 · $typeLabel")
                if (chapter != null) append(" · $chapter")
            }
            canvas.paragraph(meta, fontSize = 9f, color = ACCENT)

            val sharedStem = q.sharedStem?.trim().orEmpty()
            if (sharedStem.isNotEmpty()) {
                canvas.paragraph("【共用材料】$sharedStem", fontSize = 10f, indent = 8f, color = MUTED)
            }
            canvas.paragraph(q.stem.trim().ifBlank { "（题干为空）" }, fontSize = 10.5f, color = INK)

            val sharedOptions = JsonCodec.decodeOptions(q.sharedOptionsJson)
            if (sharedOptions.isNotEmpty()) {
                sharedOptions.forEach { opt ->
                    canvas.paragraph("${opt.key}. ${opt.text}", fontSize = 10f, indent = 10f, color = INK)
                }
            }
            val options = JsonCodec.decodeOptions(q.optionsJson)
            if (options.isNotEmpty()) {
                options.forEach { opt ->
                    canvas.paragraph("${opt.key}. ${opt.text}", fontSize = 10f, indent = 10f, color = INK)
                }
            }

            if (includeAnswers) {
                val answer = q.answer?.trim().orEmpty()
                if (answer.isNotEmpty()) {
                    val aiExtra = q.aiAnswer?.trim()
                        ?.takeIf { it.isNotEmpty() && it != answer }
                        ?.let { "（AI：$it）" }
                        .orEmpty()
                    canvas.paragraph("【答案】$answer$aiExtra", fontSize = 10.5f, color = ANSWER)
                }
            }
            if (includeAnalysis) {
                val analysis = q.analysis?.trim().orEmpty()
                if (analysis.isNotEmpty()) {
                    canvas.paragraph("【解析】$analysis", fontSize = 10f, color = INK)
                }
            }
            canvas.spacer(6f)
        }
    }

    private fun questionTypeLabel(type: QuestionType): String = when (type) {
        QuestionType.SINGLE -> "单选题"
        QuestionType.MULTIPLE -> "多选题"
        QuestionType.JUDGE -> "判断题"
        QuestionType.FILL -> "填空题"
        QuestionType.SHORT_ANSWER -> "简答题"
        QuestionType.TERM -> "名词解释"
    }

    private fun writePdf(title: String, block: (PdfCanvas) -> Unit): ByteArray {
        PDDocument().use { document ->
            val font = loadFont(document)
            val canvas = PdfCanvas(document, font, title)
            block(canvas)
            canvas.finish()
            val out = ByteArrayOutputStream()
            document.save(out)
            return out.toByteArray()
        }
    }

    private fun loadFont(document: PDDocument): PDType0Font =
        ByteArrayInputStream(FONT_BYTES).use { stream ->
            PDType0Font.load(document, stream, true)
        }

    private class PdfCanvas(
        private val document: PDDocument,
        private val font: PDFont,
        private val headerTitle: String
    ) {
        private val pageWidth = PDRectangle.A4.width
        private val pageHeight = PDRectangle.A4.height
        private val marginLeft = 48f
        private val marginRight = 48f
        private val contentWidth = pageWidth - marginLeft - marginRight
        private val bottomLimit = 46f

        private var contentStream: PDPageContentStream? = null
        private var pageNumber = 0
        private var cursorY = 0f

        init {
            newPage()
        }

        fun documentTitle(title: String, subtitle: String? = null) {
            paragraph(title, fontSize = 20f, color = INK, lineHeightFactor = 1.35f)
            if (!subtitle.isNullOrBlank()) {
                paragraph(subtitle, fontSize = 9.5f, color = MUTED)
            }
            separator()
            spacer(2f)
        }

        fun paragraph(
            text: String,
            fontSize: Float = 10.5f,
            indent: Float = 0f,
            color: FloatArray = INK,
            lineHeightFactor: Float = 1.55f,
            gapAfter: Float = 0f
        ) {
            if (text.isEmpty()) {
                gapAfter.takeIf { it > 0f }?.let { spacer(it) }
                return
            }
            val lineHeight = fontSize * lineHeightFactor
            val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
            normalized.split('\n').forEach { rawLine ->
                if (rawLine.isBlank()) {
                    ensureSpace(lineHeight)
                    cursorY -= lineHeight
                } else {
                    val clean = sanitize(rawLine)
                    if (clean.isEmpty()) return@forEach
                    val wrapped = wrapText(clean, (contentWidth - indent).coerceAtLeast(24f), fontSize)
                    wrapped.forEach { line ->
                        ensureSpace(lineHeight)
                        drawTextLine(line, marginLeft + indent, cursorY, fontSize, color)
                        cursorY -= lineHeight
                    }
                }
            }
            if (gapAfter > 0f) spacer(gapAfter)
        }

        fun spacer(height: Float) {
            cursorY -= height.coerceAtLeast(0f)
        }

        fun separator() {
            ensureSpace(12f)
            val stream = contentStream ?: return
            val y = cursorY - 3f
            stream.setStrokingColor(0.86f, 0.84f, 0.80f)
            stream.setLineWidth(0.6f)
            stream.moveTo(marginLeft, y)
            stream.lineTo(pageWidth - marginRight, y)
            stream.stroke()
            cursorY -= 10f
        }

        fun ensureSpace(requiredHeight: Float) {
            if (cursorY - requiredHeight < bottomLimit) {
                newPage()
            }
        }

        fun finish() {
            finishCurrentPage()
        }

        private fun newPage() {
            finishCurrentPage()
            val page = PDPage(PDRectangle.A4)
            document.addPage(page)
            pageNumber++
            val stream = PDPageContentStream(
                document,
                page,
                PDPageContentStream.AppendMode.OVERWRITE,
                true,
                true
            )
            contentStream = stream
            cursorY = pageHeight - 58f
            if (pageNumber > 1 && headerTitle.isNotBlank()) {
                val header = sanitize(headerTitle)
                if (header.isNotEmpty()) {
                    drawTextLine(header, marginLeft, pageHeight - 30f, 8.5f, MUTED)
                    stream.setStrokingColor(0.88f, 0.86f, 0.82f)
                    stream.setLineWidth(0.5f)
                    stream.moveTo(marginLeft, pageHeight - 38f)
                    stream.lineTo(pageWidth - marginRight, pageHeight - 38f)
                    stream.stroke()
                }
                cursorY = pageHeight - 58f
            }
        }

        private fun finishCurrentPage() {
            val stream = contentStream ?: return
            val footer = sanitize("第 $pageNumber 页")
            if (footer.isNotEmpty()) {
                val width = measure(footer, 8.5f)
                drawTextLine(
                    footer,
                    pageWidth - marginRight - width,
                    22f,
                    8.5f,
                    MUTED
                )
            }
            runCatching { stream.close() }
            contentStream = null
        }

        private fun drawTextLine(
            line: String,
            x: Float,
            baselineY: Float,
            fontSize: Float,
            color: FloatArray
        ) {
            if (line.isEmpty()) return
            val stream = contentStream ?: return
            if (drawAttempt(stream, line, x, baselineY, fontSize, color)) return
            val filtered = sanitize(line)
            if (filtered != line && filtered.isNotEmpty()) {
                drawAttempt(stream, filtered, x, baselineY, fontSize, color)
            }
        }

        private fun drawAttempt(
            stream: PDPageContentStream,
            text: String,
            x: Float,
            baselineY: Float,
            fontSize: Float,
            color: FloatArray
        ): Boolean {
            if (text.isEmpty()) return true
            return try {
                stream.beginText()
                stream.setFont(font, fontSize)
                stream.setNonStrokingColor(color[0], color[1], color[2])
                stream.newLineAtOffset(x, baselineY)
                stream.showText(text)
                stream.endText()
                true
            } catch (_: Exception) {
                runCatching { stream.endText() }
                false
            }
        }

        private fun sanitize(raw: String): String {
            if (raw.isEmpty()) return ""
            val sb = StringBuilder(raw.length)
            var index = 0
            while (index < raw.length) {
                val cp = raw.codePointAt(index)
                index += Character.charCount(cp)
                when {
                    cp == '\t'.code -> sb.append("    ")
                    cp == '\n'.code || cp == '\r'.code -> sb.append(' ')
                    Character.isISOControl(cp) -> Unit
                    Character.getType(cp) == Character.FORMAT.toInt() -> Unit
                    supports(cp) -> sb.appendCodePoint(cp)
                    else -> if (supports('?'.code)) sb.append('?')
                }
            }
            return sb.toString()
        }

        private fun supports(cp: Int): Boolean = runCatching {
            val one = String(Character.toChars(cp))
            font.getStringWidth(one)
            true
        }.getOrDefault(false)

        private fun wrapText(text: String, maxWidth: Float, fontSize: Float): List<String> {
            if (text.isEmpty()) return listOf("")
            val lines = ArrayList<String>()
            val current = StringBuilder()
            var index = 0
            while (index < text.length) {
                val cp = text.codePointAt(index)
                index += Character.charCount(cp)
                current.appendCodePoint(cp)
                if (measure(current.toString(), fontSize) > maxWidth && current.codePointCount(0, current.length) > 1) {
                    val last = current.codePointBefore(current.length)
                    current.setLength(current.length - Character.charCount(last))
                    lines += current.toString()
                    current.setLength(0)
                    current.appendCodePoint(last)
                }
            }
            if (current.isNotEmpty() || lines.isEmpty()) lines += current.toString()
            return lines
        }

        private fun measure(text: String, fontSize: Float): Float =
            runCatching { font.getStringWidth(text) / 1000f * fontSize }
                .getOrElse { text.codePointCount(0, text.length) * fontSize }
    }

    companion object {
        private val INK = floatArrayOf(0.12f, 0.14f, 0.18f)
        private val TITLE = floatArrayOf(0.18f, 0.20f, 0.26f)
        private val MUTED = floatArrayOf(0.43f, 0.45f, 0.50f)
        private val ACCENT = floatArrayOf(0.72f, 0.33f, 0.20f)
        private val ANSWER = floatArrayOf(0.10f, 0.45f, 0.34f)

        private val FONT_BYTES: ByteArray by lazy {
            val loader = DesktopPdfExporter::class.java.classLoader
            val stream = loader.getResourceAsStream("fonts/NotoSansSC-VF.ttf")
                ?: throw IllegalStateException("缺少 PDF 中文字体资源：fonts/NotoSansSC-VF.ttf")
            stream.use { it.readBytes() }
        }
    }
}
