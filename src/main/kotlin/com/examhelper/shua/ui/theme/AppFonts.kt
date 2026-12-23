package com.examhelper.shua.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

/**
 * 内置默认字体体系（随桌面端 resources/fonts 完整打包，保证不同机器渲染一致）：
 * - Sans：Noto Sans SC VF（Regular 400 / Medium 500 / Bold 700 / Heavy 900）
 * - Serif：TeX Gyre Pagella（西文衬线优先：Regular / Bold / Italic / BoldItalic）
 *          + Noto Serif SC VF（中文衬线兜底：Regular 400 / Medium 500 / Heavy 900）
 */
object AppFonts {
    private fun loadResourceBytes(path: String): ByteArray {
        val loader = AppFonts::class.java.classLoader
            ?: Thread.currentThread().contextClassLoader
            ?: error("无法获取 ClassLoader 以加载字体: $path")
        return loader.getResourceAsStream(path)?.use { it.readBytes() }
            ?: error("缺少内置字体资源: $path")
    }

    private val notoSansBytes: ByteArray by lazy { loadResourceBytes("fonts/NotoSansSC-VF.ttf") }
    private val notoSerifBytes: ByteArray by lazy { loadResourceBytes("fonts/NotoSerifSC-VF.ttf") }
    private val pagellaRegularBytes: ByteArray by lazy { loadResourceBytes("fonts/texgyrepagella-regular.otf") }
    private val pagellaBoldBytes: ByteArray by lazy { loadResourceBytes("fonts/texgyrepagella-bold.otf") }
    private val pagellaItalicBytes: ByteArray by lazy { loadResourceBytes("fonts/texgyrepagella-italic.otf") }
    private val pagellaBoldItalicBytes: ByteArray by lazy { loadResourceBytes("fonts/texgyrepagella-bolditalic.otf") }

    val NotoSans: FontFamily by lazy {
        FontFamily(
            Font(
                identity = "NotoSansSC-Regular",
                data = notoSansBytes,
                weight = FontWeight.Normal,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(400))
            ),
            Font(
                identity = "NotoSansSC-Medium",
                data = notoSansBytes,
                weight = FontWeight.Medium,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(500))
            ),
            Font(
                identity = "NotoSansSC-Bold",
                data = notoSansBytes,
                weight = FontWeight.Bold,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(700))
            ),
            Font(
                identity = "NotoSansSC-Heavy",
                data = notoSansBytes,
                weight = FontWeight.Black,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(900))
            )
        )
    }

    /**
     * 衬线主题默认字体家族：西文与数字走 TeX Gyre Pagella，中文走 Noto Serif SC（Regular/Medium/Heavy）。
     * 声明顺序即字符回退优先级。
     */
    val NotoSerifWithPagella: FontFamily by lazy {
        FontFamily(
            Font(
                identity = "TeXGyrePagella-Regular",
                data = pagellaRegularBytes,
                weight = FontWeight.Normal,
                style = FontStyle.Normal
            ),
            Font(
                identity = "TeXGyrePagella-Bold",
                data = pagellaBoldBytes,
                weight = FontWeight.Bold,
                style = FontStyle.Normal
            ),
            Font(
                identity = "TeXGyrePagella-Italic",
                data = pagellaItalicBytes,
                weight = FontWeight.Normal,
                style = FontStyle.Italic
            ),
            Font(
                identity = "TeXGyrePagella-BoldItalic",
                data = pagellaBoldItalicBytes,
                weight = FontWeight.Bold,
                style = FontStyle.Italic
            ),
            Font(
                identity = "NotoSerifSC-Regular",
                data = notoSerifBytes,
                weight = FontWeight.Normal,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(400))
            ),
            Font(
                identity = "NotoSerifSC-Medium",
                data = notoSerifBytes,
                weight = FontWeight.Medium,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(500))
            ),
            Font(
                identity = "NotoSerifSC-Heavy",
                data = notoSerifBytes,
                weight = FontWeight.Black,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(900))
            )
        )
    }

    val NotoSerifOnly: FontFamily by lazy {
        FontFamily(
            Font(
                identity = "NotoSerifSC-Regular-Only",
                data = notoSerifBytes,
                weight = FontWeight.Normal,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(400))
            ),
            Font(
                identity = "NotoSerifSC-Medium-Only",
                data = notoSerifBytes,
                weight = FontWeight.Medium,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(500))
            ),
            Font(
                identity = "NotoSerifSC-Heavy-Only",
                data = notoSerifBytes,
                weight = FontWeight.Black,
                style = FontStyle.Normal,
                variationSettings = FontVariation.Settings(FontVariation.weight(900))
            )
        )
    }

    val BUNDLED_FONT_FILES: List<String> = listOf(
        "fonts/NotoSansSC-VF.ttf",
        "fonts/NotoSerifSC-VF.ttf",
        "fonts/texgyrepagella-regular.otf",
        "fonts/texgyrepagella-bold.otf",
        "fonts/texgyrepagella-italic.otf",
        "fonts/texgyrepagella-bolditalic.otf"
    )
}
