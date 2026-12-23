package com.examhelper.shua

import com.examhelper.shua.data.export.ShuaThemeArchive
import com.examhelper.shua.data.storage.AppPaths
import com.examhelper.shua.data.storage.AppStorage
import com.examhelper.shua.data.storage.ThemeAssetStore
import com.examhelper.shua.ui.platform.DesktopFileDialogs
import com.examhelper.shua.ui.platform.loadImageBitmap
import com.examhelper.shua.ui.theme.CustomThemeConfig
import com.examhelper.shua.ui.theme.UiStyle
import com.examhelper.shua.ui.theme.applyCustomTheme
import com.examhelper.shua.ui.theme.loadCustomFontFamily
import com.examhelper.shua.ui.theme.themeSpec
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemeAndKatexTest {
    private val katexFonts = listOf(
        "katex_main_regular.ttf",
        "katex_main_bold.ttf",
        "katex_math_italic.ttf",
        "katex_ams_regular.ttf",
        "katex_size1_regular.ttf",
        "katex_size2_regular.ttf"
    )

    @Test
    fun allBundledAppFontsExistAndInstantiate() {
        val loader = ThemeAndKatexTest::class.java.classLoader
        com.examhelper.shua.ui.theme.AppFonts.BUNDLED_FONT_FILES.forEach { path ->
            val bytes = loader.getResourceAsStream(path)?.use { it.readBytes() }
            assertNotNull(bytes, "缺少内置字体资源: $path")
            assertTrue(bytes.size > 50_000, "字体资源异常过小: $path (${bytes.size})")
        }
        assertNotNull(com.examhelper.shua.ui.theme.AppFonts.NotoSans)
        assertNotNull(com.examhelper.shua.ui.theme.AppFonts.NotoSerifWithPagella)
    }

    @Test
    fun allKatexFontResourcesExistAndAreNonEmpty() {
        katexFonts.forEach { name ->
            val stream = javaClass.classLoader.getResourceAsStream("fonts/$name")
            assertNotNull(stream, "缺少 KaTeX 字体资源 fonts/$name")
            val bytes = stream.use { it.readBytes() }
            assertTrue(bytes.size > 1024, "KaTeX 字体 $name 过小：${bytes.size}")
            assertTrue(ThemeAssetStore.hasValidFontHeader(bytes), "KaTeX 字体 $name 缺少有效字体头")
        }
    }

    @Test
    fun allUiStylesResolveDayAndNightThemeSpecs() {
        assertEquals(8, UiStyle.entries.size)
        UiStyle.entries.forEach { style ->
            listOf(false, true).forEach { dark ->
                val bundle = themeSpec(style, dark)
                assertEquals(style, bundle.extra.style)
                assertEquals(dark, bundle.extra.isDark)
                assertTrue(bundle.extra.cardRadius.value >= 0f)
                assertTrue(bundle.colorScheme.primary.alpha > 0f)
                assertNotNull(bundle.shapes.medium)

                // 自定义主题覆盖路径同样可用
                val custom = CustomThemeConfig.fromPreset(style)
                val overlaid = applyCustomTheme(bundle, custom, dark)
                assertEquals(dark, overlaid.extra.isDark)
                assertTrue(overlaid.extra.isCustom)
            }
        }
    }

    @Test
    fun customThemeConfigJsonRoundTrip() {
        val config = CustomThemeConfig(
            id = "theme_roundtrip",
            name = "往返测试主题",
            baseStyle = UiStyle.NORDIC_SLATE.id,
            primaryHex = "#3A7BD5",
            canvasHex = "#F2F5F9",
            surfaceHex = "#FFFFFF",
            inkHex = "#18212E",
            borderHex = "#C9D6E5",
            amberHex = "#E0A23F",
            cardRadiusDp = 18f,
            borderWidthDp = 1.5f,
            glassAlpha = 0.72f,
            titleFontMode = CustomThemeConfig.FONT_SERIF,
            bodyFontMode = CustomThemeConfig.FONT_SANS,
            backgroundImageFile = "bg_roundtrip.png",
            backgroundAlpha = 0.4f,
            backgroundBlurDp = 12f,
            backgroundScrimAlpha = 0.3f
        ).clamped()

        val json = config.toPrettyJson()
        assertTrue(json.contains("\"schema\": \"shualegeti.theme.v1\""))
        val decoded = CustomThemeConfig.fromJson(json).getOrThrow()
        assertEquals(config, decoded)

        assertTrue(CustomThemeConfig.fromJson("{not json").isFailure)
        assertTrue(CustomThemeConfig.fromJson("").isFailure)
    }

    @Test
    fun shuaThemeArchiveRoundTripWithFontAndWallpaperAssets() {
        val backgroundBytes = png1x1()
        val fontBytes = katexFont("katex_main_regular.ttf")
        val config = CustomThemeConfig(
            id = "archive_roundtrip",
            name = "归档主题",
            baseStyle = UiStyle.OXFORD_STUDY.id,
            primaryHex = "#226655",
            backgroundImageFile = "bg_archive.png",
            customFontFile = "font_archive.ttf",
            backgroundAlpha = 0.33f,
            backgroundBlurDp = 8f
        ).clamped()

        val bytes = ShuaThemeArchive.build(config, backgroundBytes, fontBytes)
        val imported = ShuaThemeArchive.read(bytes).getOrThrow()

        assertEquals(config, imported.config)
        assertEquals("png", imported.backgroundExt)
        assertEquals("ttf", imported.fontExt)
        assertContentEquals(backgroundBytes, imported.backgroundBytes)
        assertContentEquals(fontBytes, imported.fontBytes)
        assertNotNull(loadImageBitmap(imported.backgroundBytes!!))
        assertNotNull(loadCustomFontFamily("archive_font", imported.fontBytes!!))

        // 落盘到 ThemeAssetStore 后可再次解析
        val root = Files.createTempDirectory("shua_theme_archive_test").toFile()
        try {
            val store = ThemeAssetStore(AppStorage(AppPaths(root)))
            val savedBg = store.saveRawBackgroundBytes(imported.backgroundBytes!!, "bg_archive.png")
            val savedFont = store.saveRawFontBytes(imported.fontBytes!!, "font_archive.ttf")
            assertEquals("bg_archive.png", savedBg)
            assertEquals("font_archive.ttf", savedFont)
            assertNotNull(store.resolveBackgroundFile(savedBg))
            assertNotNull(store.resolveFontFile(savedFont))
            assertNotNull(store.loadFontFamily(savedFont))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun desktopFileDialogHelpersFilterExtensions() {
        assertEquals(
            listOf("ttf", "otf"),
            DesktopFileDialogs.normalizeExtensions(listOf(".TTF", "otf", "ttf", "bad/ext", ""))
        )
        assertTrue(DesktopFileDialogs.matchesExtension("MyFont.TTF", listOf("ttf", "otf")))
        assertTrue(DesktopFileDialogs.matchesExtension("theme.shuatheme", listOf("shuatheme")))
        assertFalse(DesktopFileDialogs.matchesExtension("theme.json", listOf("shuatheme")))
        assertFalse(DesktopFileDialogs.matchesExtension("noext", listOf("ttf")))
        assertTrue(DesktopFileDialogs.matchesExtension("anything.bin", emptyList()))
        assertEquals("*.ttf;*.otf", DesktopFileDialogs.wildcardPattern(listOf(".ttf", "OTF")))
        assertEquals("*.*", DesktopFileDialogs.wildcardPattern(emptyList()))

        val filter = DesktopFileDialogs.filenameFilter(listOf("png", "jpg"))
        assertTrue(filter.accept(File("."), "wallpaper.PNG"))
        assertFalse(filter.accept(File("."), "notes.txt"))

        val ensured = DesktopFileDialogs.ensureExtension(File("my_theme"), listOf("shuatheme"))
        assertEquals("my_theme.shuatheme", ensured.name)
        val unchanged = DesktopFileDialogs.ensureExtension(File("my_theme.shuatheme"), listOf("shuatheme"))
        assertEquals("my_theme.shuatheme", unchanged.name)
    }

    @Test
    fun loadImageBitmapHandlesValidAndInvalidBytes() {
        assertNull(loadImageBitmap(ByteArray(0)))
        assertNull(loadImageBitmap("not an image".toByteArray()))
        assertNull(loadImageBitmap(ByteArray(64) { 0x7F }))

        val bitmap = loadImageBitmap(png1x1())
        assertNotNull(bitmap)
        assertEquals(1, bitmap.width)
        assertEquals(1, bitmap.height)
    }

    private fun katexFont(name: String): ByteArray {
        val stream = javaClass.classLoader.getResourceAsStream("fonts/$name")
        assertNotNull(stream, "缺少字体资源 fonts/$name")
        return stream.use { it.readBytes() }
    }

    private fun png1x1(): ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAAXNSR0IArs4c6QAAAARnQU1BAACxjwv8YQUAAAAJcEhZcwAADsMAAA7DAcdvqGQAAAANSURBVBhXY6gIOPEfAAVkApDw6TspAAAAAElFTkSuQmCC"
    )
}
