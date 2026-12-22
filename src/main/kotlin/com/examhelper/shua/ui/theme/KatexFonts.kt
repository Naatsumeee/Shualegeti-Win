package com.examhelper.shua.ui.theme

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font

/** KaTeX 核心数学字体族（MIT 许可），从 classpath resources/fonts 加载。 */
object KatexFonts {
    val Main = FontFamily(
        Font("fonts/katex_main_regular.ttf", FontWeight.Normal, FontStyle.Normal),
        Font("fonts/katex_main_bold.ttf", FontWeight.Bold, FontStyle.Normal)
    )
    val MathItalic = FontFamily(
        Font("fonts/katex_math_italic.ttf", FontWeight.Normal, FontStyle.Italic),
        Font("fonts/katex_math_italic.ttf", FontWeight.Normal, FontStyle.Normal)
    )
    val Ams = FontFamily(
        Font("fonts/katex_ams_regular.ttf", FontWeight.Normal, FontStyle.Normal)
    )
    val Size1 = FontFamily(
        Font("fonts/katex_size1_regular.ttf", FontWeight.Normal, FontStyle.Normal)
    )
    val Size2 = FontFamily(
        Font("fonts/katex_size2_regular.ttf", FontWeight.Normal, FontStyle.Normal)
    )
}
