package com.examhelper.shua

import com.examhelper.shua.data.ingest.DocumentIngestor
import com.examhelper.shua.data.ocr.Box
import com.examhelper.shua.data.ocr.OnnxLayoutEngine
import com.examhelper.shua.data.ocr.OnnxRapidOcrEngine
import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import java.awt.Color
import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OcrAndIngestTest {

    @Test
    fun allOnnxModelsAndDictionaryExistAndAreNonEmpty() {
        val resources = listOf(
            "models/ch_PP-OCRv5_det_mobile.onnx",
            "models/ch_PP-OCRv5_rec_mobile.onnx",
            "models/ch_ppocr_mobile_v2.0_cls_infer.onnx",
            "models/pp_doclayout_s.onnx",
            "models/ppocrv5_dict.txt"
        )
        resources.forEach { path ->
            val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream(path)
                ?: javaClass.classLoader.getResourceAsStream(path)
            assertNotNull(stream, "缺少模型资源：$path")
            val bytes = stream.use { it.readBytes() }
            assertTrue(bytes.isNotEmpty(), "模型资源为空：$path")
        }
    }

    @Test
    fun realOnnxRapidOcrRecognizesSyntheticChineseExamText() = runBlocking {
        val image = renderExamImage()
        val result = sharedOcr.recognize(image, detectOrientation = true)
        val joined = result.blocks.joinToString("") { it.text }.filterNot { it.isWhitespace() }
        println("[OCRTEST] font=$cjkFontFamily")
        println("[OCRTEST] text=${result.text.replace("\n", "\\n")}")
        println(
            "[OCRTEST] blocks=" + result.blocks.joinToString(" | ") {
                "${it.text}@${it.box.left},${it.box.top},${it.box.right},${it.box.bottom}"
            }
        )

        assertTrue(result.blocks.isNotEmpty(), "ONNX OCR 没有返回任何文本块")
        assertTrue(joined.contains("苹果"), "未识别出「苹果」：$joined")
        assertTrue(joined.contains("香蕉"), "未识别出「香蕉」：$joined")
        assertTrue(joined.contains("正确") || joined.contains("确"), "未识别出题干关键词：$joined")
        assertTrue(joined.contains("A") && joined.contains("B"), "未识别出选项 A/B：$joined")
    }

    @Test
    fun onnxLayoutEngineHandlesBlankAndSyntheticPages() = runBlocking {
        val blank = BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB).also { image ->
            val graphics = image.createGraphics()
            try {
                graphics.color = Color.WHITE
                graphics.fillRect(0, 0, image.width, image.height)
            } finally {
                graphics.dispose()
            }
        }
        val synthetic = renderExamImage()

        OnnxLayoutEngine().use { engine ->
            val blankLayout = engine.analyze(blank)
            val syntheticLayout = engine.analyze(synthetic)

            assertValidLayout(blankLayout.regions, blank.width, blank.height)
            assertValidLayout(syntheticLayout.regions, synthetic.width, synthetic.height)
            assertTrue(blankLayout.columnCount >= 1)
            assertTrue(syntheticLayout.columnCount >= 1)
            println(
                "[LAYOUTTEST] blankRegions=${blankLayout.regions.size} " +
                    "syntheticRegions=" + syntheticLayout.regions.joinToString(",") { "${it.type}:${"%.2f".format(it.score)}" }
            )
        }
    }

    @Test
    fun textPdfUsesTextLayerWithoutOcr() = runBlocking {
        val dir = newWorkDir()
        try {
            val pdf = File(dir, "text.pdf")
            val content = "Question 1: Which option is correct? A. Apple B. Banana"
            writeTextPdf(pdf, content)

            val ingestor = DocumentIngestor(sharedOcr)
            val text = ingestor.ingest(pdf)
            assertFalse(ingestor.usedOcr, "带文字层的 PDF 不应触发 OCR")
            assertTrue(text.contains("[[PG:1]]"), "缺少页码标记：$text")
            assertTrue(text.contains("Which option is correct"), "未提取 PDF 文字层：$text")

            val scanInfo = DocumentIngestor.inspectPdfScan(pdf)
            assertEquals(1, scanInfo.totalPages)
            assertFalse(scanInfo.isLargeScan)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun scannedPdfUsesOcrAndReturnsChineseText() = runBlocking {
        val dir = newWorkDir()
        try {
            val pdf = File(dir, "scan.pdf")
            writeScannedPdf(pdf, renderExamImage())

            val ingestor = DocumentIngestor(sharedOcr)
            val text = ingestor.ingest(pdf)
            val compact = text.filterNot { it.isWhitespace() }
            println("[SCANPDF] text=${text.replace("\n", "\\n")}")

            assertTrue(ingestor.usedOcr, "纯图片 PDF 应触发 OCR")
            assertTrue(text.contains("[[PG:1]]"), "扫描 PDF 缺少页码标记：$text")
            assertTrue(compact.contains("苹果"), "扫描 PDF 未识别「苹果」：$text")
            assertTrue(compact.contains("香蕉"), "扫描 PDF 未识别「香蕉」：$text")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun docxPptxMarkdownTextAndImageAreSupported() = runBlocking {
        val dir = newWorkDir()
        try {
            val docx = File(dir, "sample.docx")
            writeZip(
                docx,
                mapOf(
                    "word/document.xml" to """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                          <w:body><w:p><w:r><w:t>DOCX 题目：下列哪项正确？</w:t></w:r></w:p></w:body>
                        </w:document>
                    """.trimIndent()
                )
            )
            val docxText = DocumentIngestor(sharedOcr).ingest(docx)
            assertTrue(docxText.contains("DOCX 题目"), "DOCX 文本缺失：$docxText")
            assertTrue(docxText.contains("下列哪项正确"), "DOCX 中文缺失：$docxText")

            val pptx = File(dir, "sample.pptx")
            writeZip(
                pptx,
                mapOf(
                    "ppt/presentation.xml" to """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <p:presentation xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                          <p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst>
                        </p:presentation>
                    """.trimIndent(),
                    "ppt/_rels/presentation.xml.rels" to """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                          <Relationship Id="rId1"
                              Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide"
                              Target="slides/slide1.xml"/>
                        </Relationships>
                    """.trimIndent(),
                    "ppt/slides/slide1.xml" to """
                        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                        <p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
                            xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">
                          <p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>PPTX 题目：下列哪项正确？</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld>
                        </p:sld>
                    """.trimIndent()
                )
            )
            val pptxText = DocumentIngestor(sharedOcr).ingest(pptx)
            assertTrue(pptxText.contains("[[PG:1]]"), "PPTX 缺少页码标记：$pptxText")
            assertTrue(pptxText.contains("PPTX 题目"), "PPTX 文本缺失：$pptxText")
            assertTrue(pptxText.contains("下列哪项正确"), "PPTX 中文缺失：$pptxText")

            val markdown = File(dir, "notes.md")
            markdown.writeText(
                "# 第一章 基础\n\n**1.** 下列哪项正确？\n- A. 苹果\n- B. 香蕉\n",
                Charsets.UTF_8
            )
            val markdownText = DocumentIngestor(sharedOcr).ingest(markdown)
            assertTrue(markdownText.contains("第一章 基础"), "Markdown 标题缺失：$markdownText")
            assertTrue(markdownText.contains("1. 下列哪项正确"), "Markdown 题号缺失：$markdownText")
            assertTrue(markdownText.contains("A. 苹果"), "Markdown 选项缺失：$markdownText")
            assertFalse(markdownText.contains("**"), "Markdown 粗体标记未清理：$markdownText")

            val textFile = File(dir, "notes.txt")
            val plain = "纯文本题库：1+1=? A. 1 B. 2"
            textFile.writeText(plain, Charsets.UTF_8)
            val plainText = DocumentIngestor(sharedOcr).ingest(textFile)
            assertEquals(plain, plainText)

            val imageFile = File(dir, "question.png")
            ImageIO.write(renderExamImage(), "png", imageFile)
            val imageIngestor = DocumentIngestor(sharedOcr)
            val imageText = imageIngestor.ingest(imageFile)
            val imageCompact = imageText.filterNot { it.isWhitespace() }
            println("[IMAGETEST] text=${imageText.replace("\n", "\\n")}")
            assertTrue(imageIngestor.usedOcr, "图片导入应触发 OCR")
            assertTrue(imageCompact.contains("苹果"), "图片 OCR 未识别「苹果」：$imageText")
            assertTrue(imageCompact.contains("香蕉"), "图片 OCR 未识别「香蕉」：$imageText")
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun assertValidLayout(regions: List<com.examhelper.shua.data.ocr.LayoutRegion>, width: Int, height: Int) {
        regions.forEach { region ->
            val box: Box = region.box
            assertTrue(box.left >= 0 && box.top >= 0, "版面框起点越界：$box")
            assertTrue(box.right <= width && box.bottom <= height, "版面框终点越界：$box / ${width}x$height")
            assertTrue(box.width >= 0 && box.height >= 0, "版面框非法：$box")
        }
    }

    private fun renderExamImage(): BufferedImage {
        val image = BufferedImage(1000, 360, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color.WHITE
            graphics.fillRect(0, 0, image.width, image.height)
            graphics.color = Color.BLACK
            graphics.setRenderingHint(
                RenderingHints.KEY_TEXT_ANTIALIASING,
                RenderingHints.VALUE_TEXT_ANTIALIAS_ON
            )
            graphics.setRenderingHint(
                RenderingHints.KEY_RENDERING,
                RenderingHints.VALUE_RENDER_QUALITY
            )
            graphics.font = Font(cjkFontFamily, Font.PLAIN, 36)
            graphics.drawString("1. 下列哪项是正确的?", 40, 130)
            graphics.drawString("A. 苹果    B. 香蕉", 40, 230)
        } finally {
            graphics.dispose()
        }
        return image
    }

    private fun writeTextPdf(file: File, text: String) {
        val fontBytes = javaClass.classLoader.getResourceAsStream("fonts/katex_main_regular.ttf")
            ?.use { it.readBytes() }
            ?: error("缺少 KaTeX 测试字体")
        PDDocument().use { document ->
            val page = PDPage(PDRectangle.A4)
            document.addPage(page)
            val font = PDType0Font.load(document, fontBytes.inputStream(), true)
            PDPageContentStream(document, page).use { content ->
                content.beginText()
                content.setFont(font, 14f)
                content.newLineAtOffset(50f, 760f)
                content.showText(text)
                content.endText()
            }
            document.save(file)
        }
    }

    private fun writeScannedPdf(file: File, image: BufferedImage) {
        PDDocument().use { document ->
            val page = PDPage(PDRectangle(700f, 252f))
            document.addPage(page)
            val pdImage = LosslessFactory.createFromImage(document, image)
            PDPageContentStream(document, page).use { content ->
                content.setNonStrokingColor(1f, 1f, 1f)
                content.addRect(0f, 0f, 700f, 252f)
                content.fill()
                content.drawImage(pdImage, 0f, 0f, 700f, 252f)
            }
            document.save(file)
        }
    }

    private fun writeZip(file: File, entries: Map<String, String>) {
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
    }

    private fun newWorkDir(): File =
        File("build/test-tmp/ocr-ingest-${System.nanoTime()}").apply { mkdirs() }

    companion object {
        private val sharedOcr: OnnxRapidOcrEngine by lazy {
            OnnxRapidOcrEngine().also { engine ->
                Runtime.getRuntime().addShutdownHook(Thread { runCatching { engine.close() } })
            }
        }

        private val cjkFontFamily: String by lazy {
            val sample = "下列哪项是正确的苹果香蕉"
            val available = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .availableFontFamilyNames.toSet()
            val preferred = listOf(
                "Microsoft YaHei", "微软雅黑", "SimHei", "黑体", "SimSun", "宋体",
                "DengXian", "等线", "Noto Sans CJK SC", "Source Han Sans SC"
            )
            preferred.firstOrNull { name ->
                name in available && Font(name, Font.PLAIN, 36).canDisplayUpTo(sample) == -1
            } ?: available.firstOrNull { name ->
                !name.startsWith("@") && Font(name, Font.PLAIN, 36).canDisplayUpTo(sample) == -1
            } ?: Font.SANS_SERIF
        }
    }
}
