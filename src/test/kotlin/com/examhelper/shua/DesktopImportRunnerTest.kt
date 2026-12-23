package com.examhelper.shua

import com.examhelper.shua.data.importjob.ImportOptions
import com.examhelper.shua.data.importjob.scanPdfSplitRanges
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopImportRunnerTest {
    private lateinit var tempDir: File
    private lateinit var container: AppContainer

    @BeforeTest
    fun setUp() {
        tempDir = File("build/test-tmp/import-runner-${System.nanoTime()}").apply { mkdirs() }
        container = AppContainer(tempDir)
    }

    @AfterTest
    fun tearDown() {
        runCatching { container.close() }
        tempDir.deleteRecursively()
    }

    @Test
    fun offlineImportMarkdownAndDocxReachReadyThenCommitIntoRoom() = runBlocking {
        val sources = File(tempDir, "sources").apply { mkdirs() }
        val markdown = File(sources, "markdown-questions.md")
        markdown.writeText(
            """
            # 第一章 基础

            1. 关于高血压的描述，正确的是（ ）
            A. 血压持续升高
            B. 血压持续降低
            答案：A

            2. 正常成年人安静时的心率约为（ ）
            A. 40～50 次/分
            B. 60～100 次/分
            答案：B
            """.trimIndent(),
            Charsets.UTF_8
        )
        val docx = File(sources, "docx-questions.docx")
        writeDocx(
            docx,
            listOf(
                "第二章 循环",
                "1. 心脏的正常起搏点位于（ ）",
                "A. 窦房结",
                "B. 房室结",
                "答案：A"
            )
        )

        val jobIds = container.importRunner.enqueueFiles(
            listOf(markdown, docx),
            ImportOptions(useLlm = false)
        )
        assertEquals(2, jobIds.size)
        jobIds.forEach { awaitStage(it, "READY") }

        val markdownPreview = container.importRunner.loadJobPreview(jobIds[0])
        assertEquals(2, markdownPreview.questions.size)
        assertEquals(2, markdownPreview.chapterCounts.sumOf { it.second })
        assertTrue(
            markdownPreview.chapterCounts.any { it.first.contains("第一章") },
            "Markdown 章节识别异常：${markdownPreview.chapterCounts}"
        )
        assertTrue(markdownPreview.questions.all { it.answer != null })

        val docxPreview = container.importRunner.loadJobPreview(jobIds[1])
        assertEquals(1, docxPreview.questions.size)
        assertTrue(
            docxPreview.chapterCounts.any { it.first.contains("第二章") },
            "DOCX 章节识别异常：${docxPreview.chapterCounts}"
        )
        assertEquals("A", docxPreview.questions.first().answer)

        val markdownBankId = container.importRunner.commitJob(jobIds[0], "Markdown 题库")
        val docxBankId = container.importRunner.commitJob(jobIds[1], "DOCX 题库")

        assertEquals("DONE", container.db.importJobDao().getById(jobIds[0])?.stage)
        assertEquals("DONE", container.db.importJobDao().getById(jobIds[1])?.stage)
        assertEquals(2, container.db.questionDao().countByBank(markdownBankId))
        assertEquals(1, container.db.questionDao().countByBank(docxBankId))
        val storedBank = container.db.bankDao().getById(markdownBankId)
        assertNotNull(storedBank)
        assertEquals(2, storedBank!!.questionCount)
        assertEquals("A", container.db.questionDao().getByBank(markdownBankId).first().answer)
    }

    @Test
    fun enqueueTextOfflineFlowAndDeleteJobRemovesJobAndTempFiles() = runBlocking {
        val jobId = container.importRunner.enqueueText(
            "粘贴题目.md",
            """
            1. 下列哪项属于正确选项（ ）
            A. 甲
            B. 乙
            答案：B
            """.trimIndent(),
            ImportOptions(useLlm = false)
        )
        val jobDir = File(container.storage.importsDir, jobId)
        assertTrue(jobDir.isDirectory, "入队后应创建任务临时目录")

        awaitStage(jobId, "READY")
        val preview = container.importRunner.loadJobPreview(jobId)
        assertEquals(1, preview.questions.size)
        assertEquals("B", preview.questions.first().answer)
        assertTrue(jobDir.isDirectory, "READY 状态应保留临时文件供预览与提交")

        container.importRunner.deleteJob(jobId)
        assertNull(container.db.importJobDao().getById(jobId))
        assertFalse(jobDir.exists(), "删除任务后应清理任务临时目录")
    }

    @Test
    fun scanPdfSplitRangesFollowsPageThresholds() {
        assertEquals(listOf(1..100), scanPdfSplitRanges(100))

        val halves = scanPdfSplitRanges(160)
        assertEquals(2, halves.size)
        assertEquals(1, halves.first().first)
        assertEquals(160, halves.last().last)
        assertTrue(halves.all { it.count() <= 80 }, "121..199 页应均分为两段：$halves")

        val chunks = scanPdfSplitRanges(240)
        assertEquals(3, chunks.size)
        assertEquals(1, chunks.first().first)
        assertEquals(240, chunks.last().last)
        assertTrue(chunks.all { it.count() <= 80 }, ">=200 页每段不得超过 80 页：$chunks")
        assertEquals((1..240).toList(), chunks.flatMap { it.toList() })
    }

    private suspend fun awaitStage(jobId: String, expected: String, timeoutMs: Long = 20_000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val job = container.db.importJobDao().getById(jobId)
            if (job != null && job.stage == expected) return
            if (job != null && job.stage == "FAILED") {
                error("导入任务失败：${job.errorMessage ?: job.message}")
            }
            if (System.currentTimeMillis() >= deadline) {
                error("等待任务 $jobId 到达 $expected 超时（当前=${job?.stage} ${job?.message}）")
            }
            delay(20)
        }
    }

    private fun writeDocx(file: File, lines: List<String>) {
        val paragraphs = lines.joinToString("\n") { line ->
            val escaped = line
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
            """<w:p><w:r><w:t>$escaped</w:t></w:r></w:p>"""
        }
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                $paragraphs
              </w:body>
            </w:document>
        """.trimIndent()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }
}
