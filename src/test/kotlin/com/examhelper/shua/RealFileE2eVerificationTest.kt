package com.examhelper.shua

import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.importjob.ImportOptions
import com.examhelper.shua.data.ingest.DocumentIngestor
import com.examhelper.shua.data.importjob.scanPdfSplitRanges
import com.examhelper.shua.data.model.StudyFilter
import com.examhelper.shua.ui.study.StudyController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.pdfbox.pdmodel.PDDocument
import java.io.File
import java.nio.file.Files
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 本机真实样张端到端验收测试（只读读取 QuestionBankExample，不修改任何原文件）。
 * 若在其他机器 / CI 环境下样张目录不存在则自动跳过。
 */
@OptIn(ExperimentalPathApi::class)
class RealFileE2eVerificationTest {
    private val sampleDir = File("""e:\Projects\1023-exam-helper\QuestionBankExample""")

    private suspend fun waitForJobReady(container: AppContainer, jobId: String): String =
        withTimeout(180_000L) {
            while (true) {
                val job = container.db.importJobDao().getById(jobId)
                if (job != null && job.stage in setOf("READY", "FAILED", "CANCELED")) {
                    return@withTimeout job.stage
                }
                delay(150L)
            }
            @Suppress("UNREACHABLE_CODE") ""
        }

    @Test
    fun realSampleDocsPdfSplitOcrStudyAndShuaRoundTrip() = runBlocking {
        if (!sampleDir.isDirectory) {
            println("SKIPPED: QuestionBankExample not found at ${sampleDir.absolutePath}")
            return@runBlocking
        }
        val tmpDir = Files.createTempDirectory("shua-e2e-real-").toFile()
        val restoreDir = Files.createTempDirectory("shua-e2e-restore-").toFile()
        val container = AppContainer(tmpDir)
        try {
            // 1. Real DOC / PPTX / DOCX / text PDF ingestion through DesktopImportRunner
            val docFile = File(sampleDir, "test_sample.doc")
            val pptxFile = File(sampleDir, "test_sample.pptx")
            val docxFile = File(sampleDir, "综合测试题库_30页_图文混排.docx")
            val textPdf = File(sampleDir, "综合测试题库_30页_文字版.pdf")

            val ingestor = DocumentIngestor(container.ocrEngine)
            if (docFile.isFile) {
                val txt = ingestor.ingest(docFile)
                println("E2E doc chars=${txt.length}")
                assertTrue(txt.isNotBlank(), "DOC 提取内容不应为空")
            }
            if (pptxFile.isFile) {
                val txt = ingestor.ingest(pptxFile)
                println("E2E pptx chars=${txt.length}")
                assertTrue(txt.isNotBlank(), "PPTX 提取内容不应为空")
            }

            if (docxFile.isFile && textPdf.isFile) {
                val pdfInfo = DocumentIngestor.inspectPdfScan(textPdf)
                println("E2E textPdf info: pages=${pdfInfo.totalPages} isLargeScan=${pdfInfo.isLargeScan}")
                val jobIds = container.importRunner.enqueueFiles(
                    listOf(docxFile),
                    ImportOptions(useLlm = false, extractImages = false)
                )
                assertTrue(jobIds.size == 1)
                var committedBankId: Long? = null
                for (id in jobIds) {
                    val stage = waitForJobReady(container, id)
                    assertTrue(stage == "READY", "导入任务应到达 READY，实际为 $stage")
                    val preview = container.importRunner.loadJobPreview(id)
                    println("E2E import ${preview.job.sourceName}: questions=${preview.questions.size}")
                    assertTrue(preview.questions.isNotEmpty(), "${preview.job.sourceName} 应解析出题目")
                    if (committedBankId == null) {
                        committedBankId = container.importRunner.commitJob(id, "E2E真实题库")
                    }
                }
                val textPdfIngest = DocumentIngestor(container.ocrEngine).apply {
                    pageStart = 1
                    pageEnd = 3
                }
                val textPdfSample = textPdfIngest.ingest(textPdf)
                println("E2E textPdf p1-3 usedOcr=${textPdfIngest.usedOcr} chars=${textPdfSample.length}")
                assertTrue(textPdfSample.isNotBlank())
                val bankId = committedBankId!!
                val dbQuestions = container.db.questionDao().getByBank(bankId)
                println("E2E committed bankId=$bankId questions=${dbQuestions.size}")
                assertTrue(dbQuestions.isNotEmpty())

                // 2. StudyController real study loop (answer, next, prev, favorite, notes)
                val controller = StudyController(
                    bankRepo = container.bankRepo,
                    studyRepo = container.studyRepo,
                    settingsStore = container.settings,
                    llmClient = container.llmClient,
                    providerDao = container.db.providerDao(),
                    recordDao = container.db.recordDao(),
                    dispatcher = Dispatchers.Default
                )
                try {
                    controller.loadSession(bankId, StudyMode.STANDARD, StudyFilter())
                    withTimeout(10_000L) {
                        while (controller.state.value.loading || controller.state.value.session == null) delay(50L)
                    }
                    val firstQ = controller.state.value.session?.question
                    assertTrue(firstQ != null, "刷题会话应加载出第一题")
                    controller.revealAnswer()
                    controller.toggleFavorite()
                    controller.addNote(firstQ.id, "E2E 真实笔记测试")
                    if (dbQuestions.size >= 2) {
                        controller.next()
                        delay(150L)
                        controller.prev()
                        delay(150L)
                    }
                } finally {
                    controller.dispose()
                }

                // 3. Export real bank PDF via DesktopPdfExporter
                val pdfBytes = container.pdfExporter.exportBankPdf("E2E真实题库", dbQuestions.take(20))
                assertTrue(pdfBytes.size > 2000, "导出 PDF 体积过小: ${pdfBytes.size}")
                PDDocument.load(pdfBytes).use { doc ->
                    println("E2E exported PDF pages=${doc.numberOfPages} bytes=${pdfBytes.size}")
                    assertTrue(doc.numberOfPages >= 1)
                }

                // 4. Export .shua and restore into brand-new DB
                val shuaBytes = container.localDataRepo.exportShua()
                val restoreContainer = AppContainer(restoreDir)
                try {
                    restoreContainer.localDataRepo.restoreShua(shuaBytes)
                    val restoredBanks = restoreContainer.bankRepo.observeBanks().first()
                    assertTrue(restoredBanks.any { it.name == "E2E真实题库" })
                    println("E2E shua round-trip OK banks=${restoredBanks.size} bytes=${shuaBytes.size}")
                } finally {
                    restoreContainer.close()
                }
            }

            // 5. Real >120p scanned PDF auto-split inspection
            val scan140 = File(sampleDir, "test_scan_140p.pdf")
            val scan210 = File(sampleDir, "test_scan_210p.pdf")
            if (scan140.isFile) {
                val info = DocumentIngestor.inspectPdfScan(scan140)
                val ranges = scanPdfSplitRanges(info.totalPages)
                println("E2E scan140 pages=${info.totalPages} large=${info.isLargeScan} ranges=$ranges")
                assertTrue(info.totalPages == 140 && ranges.size == 2)
            }
            if (scan210.isFile) {
                val info = DocumentIngestor.inspectPdfScan(scan210)
                val ranges = scanPdfSplitRanges(info.totalPages)
                println("E2E scan210 pages=${info.totalPages} large=${info.isLargeScan} ranges=$ranges")
                assertTrue(info.totalPages == 210 && ranges.size == 3)
            }

            // 6. Real 1-page ONNX OCR on distorted scanned PDF
            val scanDistorted = File(sampleDir, "综合测试题库_30页_扫描失真版.pdf")
            if (scanDistorted.isFile) {
                val ocrIngestor = DocumentIngestor(container.ocrEngine).apply {
                    pageStart = 1
                    pageEnd = 1
                }
                val text = ocrIngestor.ingest(scanDistorted)
                println("E2E distorted scan page1 OCR usedOcr=${ocrIngestor.usedOcr} chars=${text.length} sample=${text.take(80).replace('\n', ' ')}")
                assertTrue(ocrIngestor.usedOcr && text.isNotBlank(), "失真扫描件第 1 页应能真实 OCR 出文字")
            }
        } finally {
            container.close()
            tmpDir.toPath().deleteRecursively()
            restoreDir.toPath().deleteRecursively()
        }
    }
}
