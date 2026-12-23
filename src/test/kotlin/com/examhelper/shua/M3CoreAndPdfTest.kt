package com.examhelper.shua

import com.examhelper.shua.data.db.KnowledgeNode
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.knowledge.ForceDirectedLayout
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.QuestionOption
import kotlinx.coroutines.test.runTest
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.text.PDFTextStripper
import java.nio.file.Files
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalPathApi::class)
class M3CoreAndPdfTest {

    @Test
    fun knowledgeCrudAndKbkRoundTrip() = runTest {
        val dir = Files.createTempDirectory("shua-m3-kb-").toFile()
        val container = AppContainer(dir)
        try {
            val kbId = container.knowledgeRepo.createBuildingBase(
                name = "生理学核心",
                description = "呼吸与循环",
                sourceBankId = null,
                sourceFileName = "test.md",
                styleKey = "structured",
                customStylePrompt = null
            )
            val dao = container.db.knowledgeDao()
            val n1 = dao.insertNode(
                KnowledgeNode(
                    kbId = kbId,
                    orderIndex = 0,
                    title = "呼吸运动",
                    summary = "肺通气与换气",
                    contentMarkdown = "胸内负压是维持肺扩张的关键因素。"
                )
            )
            dao.insertNode(
                KnowledgeNode(
                    kbId = kbId,
                    parentId = n1,
                    orderIndex = 1,
                    title = "肺活量",
                    summary = "最大吸气后尽力呼出的气量",
                    contentMarkdown = "潮气量 + 补吸气量 + 补呼气量"
                )
            )
            val kbkBytes = container.knowledgeRepo.exportKbkBytes(kbId, container.kbImageStore)
            assertTrue(kbkBytes.isNotEmpty())

            val importedId = container.knowledgeRepo.importKbkBytes(kbkBytes, container.kbImageStore, fallbackName = "生理学导入副本")
            val importedNodes = dao.nodesOf(importedId)
            assertEquals(2, importedNodes.size)
            assertTrue(importedNodes.any { it.title == "肺活量" })
        } finally {
            container.close()
            dir.toPath().deleteRecursively()
        }
    }

    @Test
    fun forceDirectedLayoutProducesFiniteCoordinates() {
        val nodes = listOf(
            ForceDirectedLayout.NodeInput(id = 1, degree = 2),
            ForceDirectedLayout.NodeInput(id = 2, degree = 1),
            ForceDirectedLayout.NodeInput(id = 3, degree = 1)
        )
        val edges = listOf(
            ForceDirectedLayout.EdgeInput(fromId = 1, toId = 2),
            ForceDirectedLayout.EdgeInput(fromId = 1, toId = 3)
        )
        val positions = ForceDirectedLayout().compute(nodes = nodes, edges = edges, iterations = 30)
        assertEquals(3, positions.size)
        positions.values.forEach { pos ->
            assertTrue(pos.x.isFinite() && pos.y.isFinite())
        }
    }

    @Test
    fun desktopPdfExporterProducesReadableChineseA4Pdfs() {
        val dir = Files.createTempDirectory("shua-m3-pdf-").toFile()
        val container = AppContainer(dir)
        try {
            val sampleQ = Question(
                id = 1L,
                bankId = 1L,
                chapter = "第一章",
                type = QuestionType.SINGLE,
                orderInBank = 0,
                stem = "下列哪项是维持肺扩张的关键因素？",
                optionsJson = JsonCodec.encodeOptions(
                    listOf(
                        QuestionOption("A", "胸膜腔负压"),
                        QuestionOption("B", "肺泡表面张力")
                    )
                ),
                answer = "A",
                analysis = "胸内负压使肺始终处于扩张状态。"
            )
            val bankPdf = container.pdfExporter.exportBankPdf("生理学题库", listOf(sampleQ))
            val wrongPdf = container.pdfExporter.exportWrongBookPdf("生理学错题本", listOf(sampleQ))
            val outlinePdf = container.pdfExporter.exportKnowledgeOutlinePdf(
                "生理学大纲",
                listOf(
                    KnowledgeNode(
                        id = 1,
                        kbId = 1,
                        orderIndex = 0,
                        title = "呼吸生理",
                        summary = "肺通气与换气",
                        contentMarkdown = "胸内负压"
                    )
                )
            )
            listOf(bankPdf, wrongPdf, outlinePdf).forEach { bytes ->
                assertTrue(bytes.size > 1000, "PDF 体积过小: ${bytes.size}")
                PDDocument.load(bytes).use { doc ->
                    assertTrue(doc.numberOfPages >= 1)
                    val text = PDFTextStripper().getText(doc)
                    assertTrue(text.isNotBlank())
                }
            }
        } finally {
            container.close()
            dir.toPath().deleteRecursively()
        }
    }
}
