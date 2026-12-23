package com.examhelper.shua

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.examhelper.shua.data.ingest.PdfBoxFontBootstrap
import com.examhelper.shua.ui.platform.installWindowFileDropTarget
import com.examhelper.shua.ui.pomodoro.PomodoroFloatingOrbWindow
import com.examhelper.shua.ui.pomodoro.PomodoroSystemTray
import com.examhelper.shua.ui.study.StudyController
import com.examhelper.shua.ui.theme.AppFonts
import com.examhelper.shua.ui.theme.AuroraGlassBackdrop
import com.examhelper.shua.ui.theme.ShuaTheme
import com.examhelper.shua.ui.theme.ThemeWallpaperLayer
import com.examhelper.shua.ui.theme.shuaColors
import com.examhelper.shua.ui.workbench.DesktopWorkbench
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.awt.Frame
import java.awt.Dimension
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities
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
    PdfBoxFontBootstrap.installOnce()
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
        val pomodoroState by container.pomodoro.state.collectAsState()
        val orbVisible by container.pomodoro.orbVisible.collectAsState()
        val leftAppAlert by container.pomodoro.leftAppAlert.collectAsState()
        val mainWindowRef = remember { AtomicReference<ComposeWindow?>(null) }
        val restoreMainWindow: () -> Unit = remember {
            {
                mainWindowRef.get()?.let { mainWindow ->
                    SwingUtilities.invokeLater {
                        runCatching {
                            if (mainWindow.extendedState and Frame.ICONIFIED != 0) {
                                mainWindow.extendedState = Frame.NORMAL
                            }
                            mainWindow.isVisible = true
                            mainWindow.toFront()
                            mainWindow.requestFocus()
                        }
                    }
                }
            }
        }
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
                mainWindowRef.set(window)
                val uninstall = installWindowFileDropTarget(window) { files ->
                    droppedFiles = files
                }
                onDispose {
                    mainWindowRef.set(null)
                    uninstall()
                }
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
                Box(Modifier.fillMaxSize()) {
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
                    AnimatedVisibility(
                        visible = leftAppAlert,
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp),
                        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut()
                    ) {
                        FocusLeftAppBanner(
                            onReturn = {
                                restoreMainWindow()
                                container.pomodoro.dismissAlert()
                            },
                            onDismiss = { container.pomodoro.dismissAlert() }
                        )
                    }
                }
            }
        }

        if (orbVisible && pomodoroState.phase.isActive) {
            PomodoroFloatingOrbWindow(
                controller = container.pomodoro,
                onRestoreMainWindow = restoreMainWindow
            )
        }
        PomodoroSystemTray(
            controller = container.pomodoro,
            onOpenMainWindow = restoreMainWindow,
            onExit = {
                cleanup()
                exitApplication()
            }
        )
    }
}

@Composable
private fun FocusLeftAppBanner(
    onReturn: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = if (extra.isDark) Color(0xFF43301A) else Color(0xFFFFF4D6),
        border = BorderStroke(1.dp, extra.amber.copy(alpha = 0.55f)),
        shadowElevation = 10.dp
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.WarningAmber,
                contentDescription = null,
                tint = extra.amber,
                modifier = Modifier.size(18.dp)
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "检测到离开了刷题窗口",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = extra.ink
                )
                Text(
                    text = "增强专注模式已开启，回到题目继续这一轮番茄钟。",
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.inkSoft
                )
            }
            TextButton(onClick = onReturn) { Text("回到主窗口") }
            TextButton(onClick = onDismiss) { Text("知道了") }
        }
    }
}
