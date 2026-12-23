package com.examhelper.shua.data.ingest

import org.apache.fontbox.FontBoxFont
import org.apache.fontbox.ttf.TTFParser
import org.apache.fontbox.ttf.TrueTypeFont
import org.apache.pdfbox.pdmodel.font.CIDFontMapping
import org.apache.pdfbox.pdmodel.font.FontMapper
import org.apache.pdfbox.pdmodel.font.FontMappers
import org.apache.pdfbox.pdmodel.font.FontMapping
import org.apache.pdfbox.pdmodel.font.PDCIDSystemInfo
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 替换 PDFBox 默认的 FileSystemFontProvider，避免首次解析含未嵌入标准字体的 PDF 时
 * 在 Windows 上全量扫描并哈希 C:\Windows\Fonts（大字库环境下可阻塞 2–3 分钟）。
 */
object PdfBoxFontBootstrap {
    private val installed = AtomicBoolean(false)

    fun installOnce() {
        if (!installed.compareAndSet(false, true)) return
        FontMappers.set(BundledFontMapper)
    }

    private object BundledFontMapper : FontMapper {
        private val sansFont: TrueTypeFont by lazy {
            loadFont("fonts/NotoSansSC-VF.ttf")
                ?: loadFont("fonts/katex_main_regular.ttf")
                ?: error("缺少内置 PDFBox 无衬线回退字体资源")
        }

        private val serifFont: TrueTypeFont by lazy {
            loadFont("fonts/NotoSerifSC-VF.ttf") ?: sansFont
        }

        private fun loadFont(resourcePath: String): TrueTypeFont? {
            val cl = PdfBoxFontBootstrap::class.java.classLoader
                ?: Thread.currentThread().contextClassLoader
            val stream = cl.getResourceAsStream(resourcePath) ?: return null
            return runCatching {
                stream.use { TTFParser().parse(it) }
            }.getOrNull()
        }

        private fun pickFont(baseFont: String?, descriptor: PDFontDescriptor?): TrueTypeFont {
            if (descriptor?.isSerif == true) return serifFont
            val lower = baseFont.orEmpty().lowercase()
            val isSerif = lower.contains("serif") ||
                lower.contains("times") ||
                lower.contains("song") ||
                lower.contains("ming") ||
                lower.contains("simsun") ||
                lower.contains("fangsong") ||
                lower.contains("kaiti") ||
                lower.contains("palatino") ||
                lower.contains("georgia")
            return if (isSerif) serifFont else sansFont
        }

        override fun getTrueTypeFont(
            baseFont: String?,
            fontDescriptor: PDFontDescriptor?
        ): FontMapping<TrueTypeFont> = FontMapping(pickFont(baseFont, fontDescriptor), true)

        override fun getFontBoxFont(
            baseFont: String?,
            fontDescriptor: PDFontDescriptor?
        ): FontMapping<FontBoxFont> = FontMapping(pickFont(baseFont, fontDescriptor), true)

        override fun getCIDFont(
            baseFont: String?,
            fontDescriptor: PDFontDescriptor?,
            cidSystemInfo: PDCIDSystemInfo?
        ): CIDFontMapping = CIDFontMapping(null, pickFont(baseFont, fontDescriptor), true)
    }
}
