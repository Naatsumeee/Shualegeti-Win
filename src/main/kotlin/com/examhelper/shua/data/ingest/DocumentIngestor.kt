package com.examhelper.shua.data.ingest

import com.examhelper.shua.data.ocr.Box
import com.examhelper.shua.data.ocr.LayoutAnalyzer
import com.examhelper.shua.data.ocr.OcrBlock
import com.examhelper.shua.data.ocr.OcrPageResult
import com.examhelper.shua.data.ocr.OcrProvider
import com.examhelper.shua.data.ocr.OnnxRapidOcrEngine
import com.examhelper.shua.data.ocr.ReadingOrder
import com.examhelper.shua.data.parse.MarkdownToText
import com.examhelper.shua.data.storage.QuestionImageStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.ImageType
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.roundToInt

/** 提取进度回调 */
data class IngestProgress(
    val stage: String,
    val current: Int,
    val total: Int,
    val message: String
)

internal class OrderedPageAccumulator(firstPage: Int, prefix: String) {
    private val pending = HashMap<Int, String>()
    private var nextPage = firstPage
    private val text = StringBuilder(prefix)

    /** 返回本次连续推进到的最后一页；没有填上缺口时返回 null。 */
    fun put(page: Int, pageText: String): Int? = putDelta(page, pageText)?.first

    /** 返回 (连续推进到的最后一页, 本次新增的连续文本增量)，供 O(N) 追加落盘。 */
    fun putDelta(page: Int, pageText: String): Pair<Int, String>? {
        pending[page] = pageText
        var flushed: Int? = null
        val startLen = text.length
        while (pending.containsKey(nextPage)) {
            val current = pending.remove(nextPage).orEmpty()
            if (text.isNotEmpty() && text.last() != '\n') text.appendLine()
            text.appendLine("[[PG:$nextPage]]")
            text.appendLine(current)
            flushed = nextPage
            nextPage++
        }
        return flushed?.let { it to text.substring(startLen) }
    }

    fun snapshot(): String = text.toString()
}

data class PdfScanInfo(
    val totalPages: Int,
    val isLargeScan: Boolean
)

private data class RenderedPdfPage(val page: Int, val image: BufferedImage)
private data class RecognizedPdfPage(val page: Int, val text: String)

internal data class PdfTextLayer(
    val totalPages: Int,
    val textByPage: Map<Int, String>
)

/**
 * 桌面端统一文档入口：docx / doc / pptx / PDF / Markdown / 纯文本 / 图片。
 * PDF 优先使用 PDFBox 文字层，无文字或乱码的页再用纯 JVM OCR 识别。
 */
class DocumentIngestor(
    private val ocrEngine: OcrProvider = OnnxRapidOcrEngine()
) {
    init {
        PdfBoxFontBootstrap.installOnce()
    }

    /** Whether this ingest actually invoked OCR (as opposed to a text layer). */
    @Volatile
    var usedOcr: Boolean = false
        private set

    var onPageDone: ((page: Int, partial: String) -> Unit)? = null
    var onPageDelta: ((page: Int, delta: String) -> Unit)? = null

    var resumeFrom: Int = 1
    var resumePrefix: String = ""

    var pageStart: Int = 1
    var pageEnd: Int? = null

    var extractImages: Boolean = false
    var imageOutputDir: File? = null

    suspend fun ingest(
        file: File,
        onProgress: suspend (IngestProgress) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        if (!file.isFile) throw IllegalArgumentException("无法读取文件：${file.path}")
        usedOcr = false

        val metadata = IngestFormatResolver.fromMetadata(file.name, null)
        when (metadata) {
            IngestFormatResolver.Format.DOCX -> extractDocx(file)
            IngestFormatResolver.Format.PPTX -> extractPptx(file)
            IngestFormatResolver.Format.PDF -> ingestPdf(file, onProgress)
            IngestFormatResolver.Format.LEGACY_DOC -> extractDoc(file)
            IngestFormatResolver.Format.MARKDOWN -> extractPlainText(file, true, onProgress)
            IngestFormatResolver.Format.TEXT -> extractPlainText(file, false, onProgress)
            IngestFormatResolver.Format.IMAGE -> ingestImage(file, onProgress)
            else -> {
                val bytes = file.readBytes()
                when (val detected = IngestFormatResolver.fromBytes(bytes)) {
                    IngestFormatResolver.Format.DOCX -> extractDocxBytes(bytes)
                    IngestFormatResolver.Format.PPTX -> extractPptxBytes(bytes)
                    IngestFormatResolver.Format.PDF -> ingestPdf(file, onProgress)
                    IngestFormatResolver.Format.LEGACY_DOC -> extractDocBytes(bytes)
                    IngestFormatResolver.Format.MARKDOWN -> {
                        onProgress(IngestProgress("extract", 1, 1, "读取 Markdown 文本"))
                        decodePlainText(bytes, asMarkdown = true)
                    }
                    IngestFormatResolver.Format.TEXT -> {
                        onProgress(IngestProgress("extract", 1, 1, "读取文本文件"))
                        decodePlainText(bytes, asMarkdown = false)
                    }
                    IngestFormatResolver.Format.IMAGE -> ingestImage(file, onProgress)
                    else -> throw IllegalArgumentException(IngestFormatResolver.unsupportedMessage(file.name))
                }
            }
        }
    }

    private suspend fun extractPlainText(
        file: File,
        asMarkdown: Boolean,
        onProgress: suspend (IngestProgress) -> Unit
    ): String {
        onProgress(
            IngestProgress(
                "extract", 1, 1,
                if (asMarkdown) "读取 Markdown 文本" else "读取文本文件"
            )
        )
        return decodePlainText(file.readBytes(), asMarkdown)
    }

    private fun decodePlainText(bytes: ByteArray, asMarkdown: Boolean): String {
        val raw = TextDecoder.decode(bytes)
        if (raw.isBlank()) throw IllegalArgumentException("文件中没有可读文本")
        return if (asMarkdown) MarkdownToText.normalize(raw) else raw
    }

    // ---------- docx ----------

    private fun extractDocx(file: File): String {
        val bytes = file.readBytes()
        return try {
            extractDocxBytes(bytes)
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("docx 解析失败：${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    internal fun extractDocxBytes(bytes: ByteArray): String {
        val dir = imageOutputDir
        return if (extractImages && dir != null) {
            DocxTextExtractor.extractWithImages(bytes) { ext, imgBytes ->
                saveImageBytes(imgBytes, ext, dir)
            }
        } else {
            DocxTextExtractor.extract(bytes)
        }
    }

    internal fun extractDocxDocumentXml(bytes: ByteArray): ByteArray? =
        DocxTextExtractor.readDocumentXml(bytes)

    // ---------- pptx ----------

    private fun extractPptx(file: File): String {
        val bytes = file.readBytes()
        return try {
            extractPptxBytes(bytes)
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException("pptx 解析失败：${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    internal fun extractPptxBytes(bytes: ByteArray): String {
        val dir = imageOutputDir
        return if (extractImages && dir != null) {
            PptxTextExtractor.extractWithImages(bytes) { ext, imgBytes ->
                saveImageBytes(imgBytes, ext, dir)
            }
        } else {
            PptxTextExtractor.extract(bytes)
        }
    }

    // ---------- legacy .doc ----------

    private fun extractDoc(file: File): String {
        val bytes = file.readBytes()
        return try {
            extractDocBytes(bytes)
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            throw IllegalArgumentException(".doc 解析失败：${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    internal fun extractDocBytes(bytes: ByteArray): String {
        val dir = imageOutputDir
        return if (extractImages && dir != null) {
            DocTextExtractor.extractWithImages(bytes) { ext, imgBytes ->
                saveImageBytes(imgBytes, ext, dir)
            }
        } else {
            DocTextExtractor.extract(bytes)
        }
    }

    // ---------- PDF ----------

    private suspend fun ingestPdf(
        file: File,
        onProgress: suspend (IngestProgress) -> Unit
    ): String {
        val document = try {
            PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly())
        } catch (e: Exception) {
            throw IllegalArgumentException("无法打开 PDF：${e.message ?: e.javaClass.simpleName}", e)
        }
        return document.use { doc ->
            val total = doc.numberOfPages
            if (total <= 0) throw IllegalArgumentException("PDF 中没有可读页面")

            val baseStart = max(pageStart.coerceAtLeast(1), resumeFrom)
            val textLayer = runCatching { extractPdfTextLayer(doc, baseStart, pageEnd) }.getOrElse {
                throw IllegalArgumentException("无法打开 PDF：${it.message}", it)
            }
            val sliceStart = pageStart.coerceIn(1, total)
            val sliceEnd = (pageEnd ?: total).coerceIn(sliceStart, total)
            val sliceTotal = (sliceEnd - sliceStart + 1).coerceAtLeast(1)
            val startPage = max(sliceStart, resumeFrom).coerceIn(sliceStart, sliceEnd + 1)
            val accumulator = OrderedPageAccumulator(startPage, resumePrefix)
            val textByPage = textLayer.textByPage

            val pagesToOcr = mutableListOf<Int>()
            val digitalPages = mutableListOf<Pair<Int, String>>()
            for (i in startPage..sliceEnd) {
                val pageText = textByPage[i].orEmpty().trim()
                if (pageText.length >= 20 && !TextDecoder.looksGarbled(pageText)) {
                    digitalPages += i to pageText
                } else {
                    pagesToOcr += i
                }
            }

            val renderer = if (pagesToOcr.isNotEmpty() || (extractImages && digitalPages.isNotEmpty())) {
                PDFRenderer(doc)
            } else {
                null
            }

            fun persist(page: Int, delta: String) {
                onPageDelta?.invoke(page, delta)
                onPageDone?.invoke(page, accumulator.snapshot())
            }

            for ((pageIdx, pageText) in digitalPages) {
                val rel = (pageIdx - sliceStart + 1).coerceAtLeast(1)
                val enriched = if (extractImages && imageOutputDir != null) {
                    onProgress(
                        IngestProgress(
                            "extract", rel, sliceTotal,
                            "读取第 $pageIdx/$total 页（提取配图）"
                        )
                    )
                    extractDigitalPdfPageWithImages(doc, renderer!!, pageIdx, pageText)
                } else {
                    onProgress(IngestProgress("extract", rel, sliceTotal, "读取第 $pageIdx/$total 页"))
                    pageText
                }
                accumulator.putDelta(pageIdx, enriched)?.let { (flushed, delta) ->
                    persist(flushed, delta)
                }
            }

            if (pagesToOcr.isNotEmpty()) {
                usedOcr = true
                onProgress(
                    IngestProgress(
                        "ocr", 0, sliceTotal,
                        if (ocrEngine.displayLanes > 1) {
                            "RapidOCR 已启动 ${ocrEngine.displayLanes} 路并行识别"
                        } else {
                            "准备识别扫描页"
                        }
                    )
                )
                ocrPdfPages(
                    doc = doc,
                    renderer = renderer!!,
                    pages = pagesToOcr,
                    sliceStart = sliceStart,
                    sliceTotal = sliceTotal,
                    accumulator = accumulator,
                    onProgress = onProgress,
                    onFlushed = ::persist
                )
            }

            val result = accumulator.snapshot()
            if (result.isBlank()) throw IllegalArgumentException("PDF 中没有可识别的内容")
            result
        }
    }

    private fun extractPdfTextLayer(
        file: File,
        resumeFrom: Int = 1,
        pageEnd: Int? = null
    ): PdfTextLayer {
        PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            return extractPdfTextLayer(doc, resumeFrom, pageEnd)
        }
    }

    private fun extractPdfTextLayer(
        doc: PDDocument,
        resumeFrom: Int,
        pageEnd: Int?
    ): PdfTextLayer {
        val out = HashMap<Int, String>()
        val total = doc.numberOfPages
        val start = resumeFrom.coerceIn(1, total + 1)
        val end = (pageEnd ?: total).coerceIn(start - 1, total)
        if (start <= end) {
            val stripper = PDFTextStripper().apply { sortByPosition = true }
            for (i in start..end) {
                stripper.startPage = i
                stripper.endPage = i
                out[i] = runCatching { stripper.getText(doc) }.getOrDefault("")
            }
        }
        return PdfTextLayer(totalPages = total, textByPage = out)
    }

    private suspend fun ocrPdfPages(
        doc: PDDocument,
        renderer: PDFRenderer,
        pages: List<Int>,
        sliceStart: Int,
        sliceTotal: Int,
        accumulator: OrderedPageAccumulator,
        onProgress: suspend (IngestProgress) -> Unit,
        onFlushed: (Int, String) -> Unit
    ) = coroutineScope {
        val lanes = ocrEngine.concurrency.coerceIn(1, pages.size.coerceAtLeast(1))
        val rendered = Channel<RenderedPdfPage>(Channel.RENDEZVOUS)
        val recognized = Channel<RecognizedPdfPage>(lanes)

        val writer = launch {
            for (result in recognized) {
                accumulator.putDelta(result.page, result.text)?.let { (flushed, delta) ->
                    val rel = (flushed - sliceStart + 1).coerceAtLeast(1)
                    onProgress(
                        IngestProgress(
                            "ocr", rel, sliceTotal,
                            if (ocrEngine.displayLanes > 1) {
                                "RapidOCR 已完成 $rel/$sliceTotal 页（${ocrEngine.displayLanes} 路）"
                            } else {
                                "OCR 第 $rel/$sliceTotal 页"
                            }
                        )
                    )
                    onFlushed(flushed, delta)
                }
            }
        }

        val workers = List(lanes) {
            launch(Dispatchers.Default) {
                for (page in rendered) {
                    val text = try {
                        val res = ocrEngine.recognize(page.image, detectOrientation = false)
                        cropFiguresAndRebuildText(page.image, res)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        val hint = if (ocrEngine.displayLanes > 1) {
                            "RapidOCR 并行识别失败，请到设置把 OCR 并发调回 1 路后重试"
                        } else {
                            "OCR 识别失败"
                        }
                        throw IllegalStateException("$hint：${t.message ?: t.javaClass.simpleName}", t)
                    }
                    recognized.send(RecognizedPdfPage(page.page, text))
                }
            }
        }

        try {
            for (pageIndex in pages) {
                rendered.send(RenderedPdfPage(pageIndex, renderPdfPage(doc, renderer, pageIndex)))
            }
            rendered.close()
            workers.joinAll()
        } finally {
            rendered.close()
            recognized.close()
        }
        writer.join()
    }

    private fun renderPdfPage(
        doc: PDDocument,
        renderer: PDFRenderer,
        pageIndex: Int
    ): BufferedImage {
        val page = doc.getPage(pageIndex - 1)
        val crop = page.cropBox
        val displayWidth = if (page.rotation % 180 == 0) crop.width else crop.height
        val targetWidth = if (extractImages) 1800f else 1400f
        val dpi = max(144f, 72f * targetWidth / displayWidth.coerceAtLeast(1f))
        return renderer.renderImageWithDPI(pageIndex - 1, dpi, ImageType.RGB)
    }

    private fun cropFiguresAndRebuildText(
        image: BufferedImage,
        result: OcrPageResult
    ): String {
        val dir = imageOutputDir
        if (!extractImages || dir == null || result.layout.figureBoxes.isEmpty()) {
            return result.text
        }
        val expandedBoxes = LayoutAnalyzer.expandFiguresWithOcrCaptions(
            figureBoxes = result.layout.figureBoxes,
            blocks = result.blocks,
            pageWidth = image.width,
            pageHeight = image.height
        )
        val figBlocks = cropFigureBlocks(image, expandedBoxes, dir, avoidTextBlocks = result.blocks)
        if (figBlocks.isEmpty()) return result.text
        return ReadingOrder.rebuildReadingOrder(
            blocks = result.blocks + figBlocks,
            pageWidth = image.width,
            layout = result.layout
        )
    }

    private fun cropFigureBlocks(
        image: BufferedImage,
        boxes: List<Box>,
        dir: File,
        avoidTextBlocks: List<OcrBlock> = emptyList()
    ): List<OcrBlock> {
        val out = mutableListOf<OcrBlock>()
        for (b in boxes) {
            val padX = (b.width * 0.025f).toInt().coerceIn(14, 36)
            val padTop = (b.height * 0.03f).toInt().coerceIn(16, 40)
            val padBottom = (b.height * 0.03f).toInt().coerceIn(16, 40)

            var left = (b.left - padX).coerceIn(0, image.width - 1)
            var top = (b.top - padTop).coerceIn(0, image.height - 1)
            var right = (b.right + padX).coerceIn(left + 1, image.width)
            var bottom = (b.bottom + padBottom).coerceIn(top + 1, image.height)

            if (avoidTextBlocks.isNotEmpty()) {
                for (textBlock in avoidTextBlocks) {
                    val textBox = textBlock.box
                    val horizontalOverlap = minOf(textBox.right, right) > maxOf(textBox.left, left)
                    if (!horizontalOverlap) continue
                    if (textBox.bottom <= b.top && textBox.bottom + 2 > top) {
                        top = (textBox.bottom + 2).coerceAtMost(b.top).coerceIn(0, image.height - 1)
                    }
                    if (textBox.top >= b.bottom && textBox.top - 2 < bottom) {
                        bottom = (textBox.top - 2).coerceAtLeast(b.bottom)
                            .coerceIn(top + 1, image.height)
                    }
                }
            }

            val width = right - left
            val height = bottom - top
            if (width < 32 || height < 32) continue

            val crop = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val graphics = crop.createGraphics()
            try {
                graphics.color = Color.WHITE
                graphics.fillRect(0, 0, width, height)
                graphics.drawImage(
                    image,
                    0, 0, width, height,
                    left, top, left + width, top + height,
                    null
                )
            } finally {
                graphics.dispose()
            }
            val fileName = saveCropImage(crop, dir) ?: continue
            out += OcrBlock(text = "[[IMG:$fileName]]", box = b)
        }
        return out
    }

    private suspend fun extractDigitalPdfPageWithImages(
        doc: PDDocument,
        renderer: PDFRenderer,
        pageIndex: Int,
        pageText: String
    ): String {
        val dir = imageOutputDir ?: return pageText
        val image = renderPdfPage(doc, renderer, pageIndex)
        val layout = ocrEngine.analyzeLayout(image)
        if (layout.figureBoxes.isEmpty()) return pageText
        val figBlocks = cropFigureBlocks(image, layout.figureBoxes, dir)
        if (figBlocks.isEmpty()) return pageText
        val ordered = figBlocks.sortedWith(compareBy({ it.box.left }, { it.box.top }))
        val lines = pageText.lines().toMutableList()
        var inserted = 0
        ordered.forEach { block ->
            val ratio = (block.box.centerY.toFloat() / image.height.coerceAtLeast(1)).coerceIn(0f, 1f)
            val pos = (ratio * (lines.size - inserted)).toInt().coerceIn(0, lines.size)
            lines.add((pos + inserted).coerceIn(0, lines.size), block.text)
            inserted++
        }
        return lines.joinToString("\n")
    }

    // ---------- images ----------

    suspend fun ingestImageBatch(
        files: List<File>,
        onProgress: suspend (IngestProgress) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        if (files.isEmpty()) throw IllegalArgumentException("没有可识别的图片")
        usedOcr = true
        val total = files.size
        val startPage = resumeFrom.coerceIn(1, total + 1)
        val accumulator = OrderedPageAccumulator(startPage, resumePrefix)
        val pendingPages = (startPage..total).toList()

        if (pendingPages.isNotEmpty()) {
            onProgress(
                IngestProgress(
                    "ocr", 0, total,
                    if (ocrEngine.displayLanes > 1) {
                        "正在并行识别 ${pendingPages.size} 张图片…"
                    } else {
                        "准备识别 ${pendingPages.size} 张图片"
                    }
                )
            )
            coroutineScope {
                val lanes = ocrEngine.concurrency.coerceIn(1, pendingPages.size.coerceAtLeast(1))
                val queue = Channel<Int>(Channel.RENDEZVOUS)
                val recognized = Channel<RecognizedPdfPage>(lanes)
                val writer = launch {
                    for (res in recognized) {
                        accumulator.putDelta(res.page, res.text)?.let { (flushed, delta) ->
                            onProgress(
                                IngestProgress(
                                    "ocr",
                                    (flushed - startPage + 1).coerceAtLeast(1),
                                    total,
                                    "OCR 第 $flushed/$total 张图片"
                                )
                            )
                            onPageDelta?.invoke(flushed, delta)
                            onPageDone?.invoke(flushed, accumulator.snapshot())
                        }
                    }
                }
                val workers = List(lanes) {
                    launch(Dispatchers.Default) {
                        for (pageNum in queue) {
                            val file = files[pageNum - 1]
                            val image = decodeImageFile(file)
                                ?: throw IllegalArgumentException("无法解码第 $pageNum 张图片")
                            val res = ocrEngine.recognize(image)
                            val text = cropFiguresAndRebuildText(image, res)
                            recognized.send(RecognizedPdfPage(pageNum, text))
                        }
                    }
                }
                try {
                    for (page in pendingPages) queue.send(page)
                    queue.close()
                    workers.joinAll()
                } finally {
                    queue.close()
                    recognized.close()
                }
                writer.join()
            }
        }
        val result = accumulator.snapshot()
        if (result.isBlank()) throw IllegalArgumentException("图片中未识别到有效文字")
        result
    }

    private suspend fun ingestImage(
        file: File,
        onProgress: suspend (IngestProgress) -> Unit
    ): String {
        onProgress(IngestProgress("ocr", 1, 1, "识别图片文字"))
        val image = decodeImageFile(file) ?: throw IllegalArgumentException("无法解码图片")
        usedOcr = true
        val res = ocrEngine.recognize(image, detectOrientation = true)
        val text = cropFiguresAndRebuildText(image, res)
        if (text.isBlank()) throw IllegalArgumentException("图片中未识别到有效文字")
        return text
    }

    private fun decodeImageFile(file: File): BufferedImage? = runCatching {
        val raw = ImageIO.read(file) ?: return@runCatching null
        val maxSide = max(raw.width, raw.height)
        if (maxSide > 2200) {
            val scale = 2200f / maxSide
            resizeRgb(
                toRgbImage(raw),
                (raw.width * scale).roundToInt().coerceAtLeast(1),
                (raw.height * scale).roundToInt().coerceAtLeast(1)
            )
        } else {
            toRgbImage(raw)
        }
    }.getOrNull()

    private fun saveImageBytes(bytes: ByteArray, ext: String, dir: File): String? {
        val cleanExt = ext.lowercase().trimStart('.')
        if (cleanExt !in IMAGE_EXTS || bytes.size < 64) return null
        if (!dir.exists() && !dir.mkdirs()) return null
        val name = QuestionImageStore.newFileName(cleanExt)
        return runCatching {
            File(dir, name).writeBytes(bytes)
            name
        }.getOrNull()
    }

    private fun saveCropImage(image: BufferedImage, dir: File): String? {
        if (!dir.exists() && !dir.mkdirs()) return null
        val name = QuestionImageStore.newFileName("png")
        val target = File(dir, name)
        return runCatching {
            if (!ImageIO.write(image, "png", target)) return@runCatching null
            name
        }.getOrNull()
    }

    private fun toRgbImage(image: BufferedImage): BufferedImage {
        if (image.type == BufferedImage.TYPE_INT_RGB) return image
        val out = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_RGB)
        val graphics = out.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, image.width, image.height)
            graphics.drawImage(image, 0, 0, null)
        } finally {
            graphics.dispose()
        }
        return out
    }

    private fun resizeRgb(src: BufferedImage, dstWidth: Int, dstHeight: Int): BufferedImage {
        val width = dstWidth.coerceAtLeast(1)
        val height = dstHeight.coerceAtLeast(1)
        if (src.width == width && src.height == height) return src
        val out = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = out.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, width, height)
            graphics.setRenderingHint(
                RenderingHints.KEY_INTERPOLATION,
                RenderingHints.VALUE_INTERPOLATION_BILINEAR
            )
            graphics.setRenderingHint(
                RenderingHints.KEY_RENDERING,
                RenderingHints.VALUE_RENDER_QUALITY
            )
            graphics.drawImage(src, 0, 0, width, height, null)
        } finally {
            graphics.dispose()
        }
        return out
    }

    companion object {
        const val LARGE_SCAN_THRESHOLD_PAGES = 120
        private const val HALF_SPLIT_MAX_PAGES = 200
        private const val MAX_SLICE_PAGES = 80
        private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")

        fun computePdfPageSlices(totalPages: Int): List<IntRange> {
            if (totalPages <= 0) return emptyList()
            if (totalPages <= LARGE_SCAN_THRESHOLD_PAGES) return listOf(1..totalPages)
            val partCount = if (totalPages < HALF_SPLIT_MAX_PAGES) {
                2
            } else {
                kotlin.math.ceil(totalPages / MAX_SLICE_PAGES.toDouble()).toInt().coerceAtLeast(2)
            }
            val base = totalPages / partCount
            val remainder = totalPages % partCount
            val result = ArrayList<IntRange>(partCount)
            var cursor = 1
            for (i in 0 until partCount) {
                val length = base + if (i < remainder) 1 else 0
                val end = (cursor + length - 1).coerceAtMost(totalPages)
                result += cursor..end
                cursor = end + 1
            }
            return result
        }

        /** 快速检测是否为 >120 页且抽样 5 页文字层均稀疏/为空的纯图片扫描件 PDF。 */
        suspend fun inspectPdfScan(file: File): PdfScanInfo = withContext(Dispatchers.IO) {
            PdfBoxFontBootstrap.installOnce()
            try {
                PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                    val total = doc.numberOfPages
                    if (total <= LARGE_SCAN_THRESHOLD_PAGES) {
                        return@use PdfScanInfo(totalPages = total, isLargeScan = false)
                    }
                    val stripper = PDFTextStripper().apply { sortByPosition = true }
                    val samplePages = listOf(0.1, 0.3, 0.5, 0.7, 0.9)
                        .map { (total * it).toInt().coerceIn(1, total) }
                        .distinct()
                    val hasTextLayer = samplePages.any { page ->
                        stripper.startPage = page
                        stripper.endPage = page
                        val text = runCatching { stripper.getText(doc) }.getOrDefault("").trim()
                        text.length >= 20 && !TextDecoder.looksGarbled(text)
                    }
                    PdfScanInfo(totalPages = total, isLargeScan = !hasTextLayer)
                }
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (e: Exception) {
                throw IllegalArgumentException("无法打开 PDF：${e.message ?: e.javaClass.simpleName}", e)
            }
        }
    }
}
