package com.examhelper.shua

import com.examhelper.shua.data.export.QbkArchive
import com.examhelper.shua.data.export.ShuaThemeArchive
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.QuestionOption
import com.examhelper.shua.data.model.ShuaBankFile
import com.examhelper.shua.data.model.ShuaQuestionJson
import com.examhelper.shua.data.storage.ThemeAssetStore
import com.examhelper.shua.ui.theme.CustomThemeConfig
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QbkAndThemeArchiveTest {
    @Test
    fun qbkRoundTripPreservesBankAndImages() {
        val imageName = "qimg_qbk_test.jpg"
        val imageBytes = ByteArray(700) { (it * 3 % 256).toByte() }
        val bank = ShuaBankFile(
            bankId = 7L,
            name = "带图题库",
            sourceFileName = "带图题库.pdf",
            pinned = true,
            note = "QBK 测试",
            exportedAt = 123456L,
            questions = listOf(
                ShuaQuestionJson(
                    id = 42L,
                    chapter = "第一章",
                    type = "SINGLE",
                    stem = "下列哪项正确？",
                    options = listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")),
                    answer = "A",
                    analysis = "解析",
                    notes = emptyList(),
                    images = listOf(imageName)
                )
            )
        )
        val bankJson = JsonCodec.json.encodeToString(ShuaBankFile.serializer(), bank).toByteArray(Charsets.UTF_8)
        val qbk = QbkArchive.build(bankJson, mapOf(imageName to imageBytes, "../evil.jpg" to byteArrayOf(1)))

        assertTrue(QbkArchive.isQbkZip(qbk))
        val parsed = QbkArchive.read(qbk, fallbackName = "fallback")
        assertEquals(7L, parsed.bank.bankId)
        assertEquals("带图题库", parsed.bank.name)
        assertEquals("带图题库.pdf", parsed.bank.sourceFileName)
        assertTrue(parsed.bank.pinned)
        assertEquals("QBK 测试", parsed.bank.note)
        assertEquals(42L, parsed.bank.questions.single().id)
        assertEquals("下列哪项正确？", parsed.bank.questions.single().stem)
        assertEquals(listOf(QuestionOption("A", "甲"), QuestionOption("B", "乙")), parsed.bank.questions.single().options)
        assertEquals("A", parsed.bank.questions.single().answer)
        assertEquals(setOf(imageName), parsed.images.keys)
        assertContentEquals(imageBytes, parsed.images.getValue(imageName))
    }

    @Test
    fun shuaThemeArchiveRoundTripPreservesConfigBackgroundAndFont() {
        val config = CustomThemeConfig(
            id = "theme_archive",
            name = "档案主题",
            baseStyle = "oxford_study",
            primaryHex = "#226655",
            canvasHex = "#F4EFE2",
            surfaceHex = "#FFFDF8",
            inkHex = "#1D221E",
            cardRadiusDp = 16f,
            titleFontMode = CustomThemeConfig.FONT_CUSTOM,
            backgroundImageFile = "bg_archive.jpg",
            customFontFile = "font_archive.ttf",
            backgroundAlpha = 0.31f
        ).clamped()
        val backgroundBytes = ByteArray(2048) { (it % 233).toByte() }
        val fontBytes = byteArrayOf(0, 1, 0, 0) + ByteArray(1536) { (it % 113).toByte() }

        val archiveBytes = ShuaThemeArchive.build(config, backgroundBytes, fontBytes)
        assertTrue(archiveBytes.size > 4)
        assertTrue(archiveBytes[0] == 'P'.code.toByte() && archiveBytes[1] == 'K'.code.toByte())

        val imported = ShuaThemeArchive.read(archiveBytes).getOrThrow()
        assertEquals(config, imported.config)
        assertEquals("jpg", imported.backgroundExt)
        assertEquals("ttf", imported.fontExt)
        assertNotNull(imported.backgroundBytes)
        assertContentEquals(backgroundBytes, imported.backgroundBytes)
        assertNotNull(imported.fontBytes)
        assertContentEquals(fontBytes, imported.fontBytes)
        assertTrue(ThemeAssetStore.hasValidFontHeader(imported.fontBytes!!))

        val jsonOnly = ShuaThemeArchive.read(config.toPrettyJson().toByteArray(Charsets.UTF_8)).getOrThrow()
        assertEquals(config, jsonOnly.config)
        assertNull(jsonOnly.backgroundBytes)
        assertNull(jsonOnly.fontBytes)
    }

    @Test
    fun shuathemeDropsInvalidFontPayload() {
        val config = CustomThemeConfig(
            id = "theme_bad_font",
            name = "坏字体",
            customFontFile = "font_bad.ttf"
        ).clamped()
        val badFont = "not-a-font".toByteArray(Charsets.UTF_8)
        val bytes = ShuaThemeArchive.build(config, backgroundBytes = null, fontBytes = badFont)
        val imported = ShuaThemeArchive.read(bytes).getOrThrow()
        assertFalse(ThemeAssetStore.hasValidFontHeader(badFont))
        assertNull(imported.fontBytes)
        assertNull(imported.config.customFontFile)
        assertEquals(config.name, imported.config.name)
    }
}
