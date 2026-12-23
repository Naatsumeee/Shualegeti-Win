package com.examhelper.shua

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.examhelper.shua.ui.platform.installWindowFileDropTarget
import com.examhelper.shua.ui.study.StudyController
import com.examhelper.shua.ui.theme.AppFonts
import com.examhelper.shua.ui.theme.AuroraGlassBackdrop
import com.examhelper.shua.ui.theme.ShuaTheme
import com.examhelper.shua.ui.theme.ThemeWallpaperLayer
import com.examhelper.shua.ui.workbench.DesktopWorkbench
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.awt.Dimension
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

private val KATEX_FONT_FILES = listOf(
    "katex_main_regular.ttf",
    "katex_main_bold.ttf",
    "katex_math_italic.ttf",
    "katex_ams_regular.ttf",
    "katex_size1_regular.ttf",
    "katex_size2_regular.ttf"
)

fun main(args: Array<String>) {
    if ("--smoke-test" in args) {
        runSmokeTest()
        return
    }
    runDesktopApp()
}

/** 无界面冒烟检查：打开真实数据库执行一次查询，并确认 6 个 KaTeX 字体资源可加载。 */
private fun runSmokeTest() {
    var exitCode = 0
    val container = AppContainer()
    try {
        val banks = runBlocking { container.db.bankDao().observeAll().first() }
        (KATEX_FONT_FILES.map { "fonts/$it" } + AppFonts.BUNDLED_FONT_FILES).forEach { path ->
            val stream = Thread.currentThread().contextClassLoader.getResourceAsStream(path)
                ?: error("缺少字体资源 $path")
            val size = stream.use { it.readBytes().size }
            check(size > 1024) { "字体资源过小：$path ($size bytes)" }
        }
        println("SMOKE_TEST_OK banks=${banks.size}")
    } catch (e: Throwable) {
        exitCode = 1
        System.err.println("SMOKE_TEST_FAILED: ${e.message}")
        e.printStackTrace()
    } finally {
        runCatching { container.close() }
    }
    if (exitCode != 0) exitProcess(exitCode)
}

private fun runDesktopApp() {
    application {
        val container = remember { AppContainer() }
        var droppedFiles by remember { mutableStateOf<List<File>>(emptyList()) }
        val controller = remember {
            StudyController(
                bankRepo = container.bankRepo,
                studyRepo = container.studyRepo,
                settingsStore = container.settings,
                llmClient = container.llmClient,
                providerDao = container.db.providerDao(),
                recordDao = container.db.recordDao()
            )
        }
        val cleanedUp = remember { AtomicBoolean(false) }
        val cleanup = {
            if (cleanedUp.compareAndSet(false, true)) {
                runCatching { controller.dispose() }
                runCatching { container.close() }
            }
        }
        DisposableEffect(Unit) {
            onDispose { cleanup() }
        }

        val settings by container.settings.settings.collectAsState()
        val customTheme = settings.customTheme.takeIf { settings.customThemeEnabled }
        val wallpaperFile = if (settings.customThemeEnabled) {
            container.themeAssetStore.resolveBackgroundFile(settings.customTheme?.backgroundImageFile)
        } else {
            null
        }
        val customFontFamily = if (settings.customThemeEnabled) {
            container.themeAssetStore.loadFontFamily(settings.customTheme?.customFontFile)
        } else {
            null
        }

        Window(
            onCloseRequest = {
                cleanup()
                exitApplication()
            },
            state = rememberWindowState(
                width = 1380.dp,
                height = 860.dp,
                position = WindowPosition(Alignment.Center)
            ),
            title = "刷了个题 · Desktop"
        ) {
            DisposableEffect(window) {
                val uninstall = installWindowFileDropTarget(window) { files ->
                    droppedFiles = files
                }
                onDispose { uninstall() }
            }
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(960, 640)
            }
            ShuaTheme(
                darkTheme = settings.darkMode,
                uiStyle = settings.uiStyle,
                customTheme = customTheme,
                customFontFamily = customFontFamily
            ) {
                AuroraGlassBackdrop(Modifier.fillMaxSize()) {
                    ThemeWallpaperLayer(
                        imageFile = wallpaperFile,
                        alpha = customTheme?.backgroundAlpha ?: 0.22f,
                        blurDp = customTheme?.backgroundBlurDp ?: 0f,
                        scrimAlpha = customTheme?.backgroundScrimAlpha ?: 0.25f,
                        modifier = Modifier.fillMaxSize()
                    )
                    DesktopWorkbench(
                        container = container,
                        controller = controller,
                        externalImportFiles = droppedFiles,
                        onExternalImportFilesConsumed = { droppedFiles = emptyList() },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}
