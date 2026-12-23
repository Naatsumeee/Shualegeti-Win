package com.examhelper.shua.ui.workbench

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.StudyFilter
import com.examhelper.shua.ui.dialogs.GenerateAnswersDialog
import com.examhelper.shua.ui.dialogs.ImportDocumentDialog
import com.examhelper.shua.ui.dialogs.ProvidersDialog
import com.examhelper.shua.ui.dialogs.ShuaBackupDialog
import com.examhelper.shua.ui.exam.ExamView
import com.examhelper.shua.ui.knowledge.KnowledgeView
import com.examhelper.shua.ui.search.SearchView
import com.examhelper.shua.ui.stats.StatsView
import com.examhelper.shua.ui.wrongbook.WrongBookView
import com.examhelper.shua.ui.platform.ClipboardPayload
import com.examhelper.shua.ui.platform.readClipboardPayload
import com.examhelper.shua.ui.pomodoro.PomodoroDialog
import com.examhelper.shua.ui.settings.AppearanceWorkbenchDialog
import com.examhelper.shua.ui.study.StudyController
import com.examhelper.shua.ui.theme.FrostedDialog
import com.examhelper.shua.ui.theme.FrostedGlassPanel
import com.examhelper.shua.ui.theme.ShuaMotion
import com.examhelper.shua.ui.theme.shuaColors
import com.examhelper.shua.ui.theme.serifTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Cursor
import java.io.File

enum class InspectorTab(val label: String) {
    ANALYSIS("解析"),
    NOTES("笔记"),
    ASK("问 AI"),
    SHEET("答题卡")
}

enum class BackupInitialAction { IMPORT_SHUA, IMPORT_QBK }

/** 记录哪些文本输入框正持有焦点；任何输入框聚焦时，全局单键快捷键暂停。 */
@Stable
class WorkbenchFocusTracker {
    private val focused = mutableStateMapOf<String, Boolean>()

    val isTextInputFocused: Boolean
        get() = focused.values.any { it }

    fun set(key: String, focusedNow: Boolean) {
        if (focusedNow) focused[key] = true else focused.remove(key)
    }
}

@Composable
internal fun Modifier.trackTextFocus(tracker: WorkbenchFocusTracker, key: String): Modifier {
    DisposableEffect(key) {
        onDispose { tracker.set(key, false) }
    }
    return onFocusChanged { tracker.set(key, it.isFocused) }
}

@Composable
fun DesktopWorkbench(
    container: AppContainer,
    controller: StudyController,
    externalImportFiles: List<File> = emptyList(),
    onExternalImportFilesConsumed: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by controller.state.collectAsState()
    val banks by container.bankRepo.observeBanks().collectAsState(initial = emptyList())
    val settings by container.settings.settings.collectAsState()
    val pomodoroState by container.pomodoro.state.collectAsState()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val rootFocusRequester = remember { FocusRequester() }
    val focusTracker = remember { WorkbenchFocusTracker() }

    var destination by remember { mutableStateOf(WorkbenchDestination.STUDY) }
    var leftCollapsed by remember { mutableStateOf(false) }
    var rightCollapsed by remember { mutableStateOf(false) }
    var leftWidthDp by remember { mutableFloatStateOf(260f) }
    var rightWidthDp by remember { mutableFloatStateOf(390f) }
    var inspectorTab by remember { mutableStateOf(InspectorTab.ANALYSIS) }
    var askFocusSignal by remember { mutableIntStateOf(0) }
    var selectedBankId by remember { mutableStateOf<Long?>(null) }
    var showBackup by remember { mutableStateOf(false) }
    var backupInitialAction by remember { mutableStateOf<BackupInitialAction?>(null) }
    var showProviders by remember { mutableStateOf(false) }
    var showAppearance by remember { mutableStateOf(false) }
    var showPomodoro by remember { mutableStateOf(false) }
    var showExam by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var pendingImportFiles by remember { mutableStateOf<List<File>>(emptyList()) }
    var pendingImportText by remember { mutableStateOf("") }
    var generateTargetBank by remember { mutableStateOf<QuestionBank?>(null) }

    LaunchedEffect(Unit) { runCatching { rootFocusRequester.requestFocus() } }
    LaunchedEffect(state.bankId) { if (state.bankId >= 0) selectedBankId = state.bankId }
    LaunchedEffect(externalImportFiles) {
        if (externalImportFiles.isNotEmpty()) {
            pendingImportFiles = externalImportFiles
            pendingImportText = ""
            showImport = true
            onExternalImportFilesConsumed()
        }
    }
    LaunchedEffect(state.toast) {
        if (state.toast != null) {
            delay(2600)
            controller.clearToast()
        }
    }

    val activeBankId: Long? = state.bankId.takeIf { it >= 0 } ?: selectedBankId
    val activeMode = if (state.mode == StudyMode.SEQUENTIAL) StudyMode.STANDARD else state.mode

    val openBank: (Long) -> Unit = { id ->
        focusManager.clearFocus()
        selectedBankId = id
        controller.loadSession(id, activeMode, StudyFilter())
    }
    val openChapter: (Long, String) -> Unit = { id, chapter ->
        focusManager.clearFocus()
        selectedBankId = id
        controller.loadSession(id, activeMode, StudyFilter(chapters = listOf(chapter)))
    }
    val switchMode: (StudyMode) -> Unit = { mode ->
        val id = activeBankId
        if (id != null) {
            focusManager.clearFocus()
            controller.loadSession(id, mode, state.filter)
        }
    }
    val resetFocus: () -> Unit = {
        focusManager.clearFocus()
        runCatching { rootFocusRequester.requestFocus() }
    }
    val openImportDialog: (List<File>, String) -> Unit = { files, text ->
        pendingImportFiles = files
        pendingImportText = text
        showImport = true
    }
    val closeImportDialog: () -> Unit = {
        showImport = false
        pendingImportFiles = emptyList()
        pendingImportText = ""
    }

    val onKeyEvent: (KeyEvent) -> Boolean = { event ->
        if (event.type != KeyEventType.KeyDown) {
            false
        } else if (event.isCtrlPressed && !event.isAltPressed) {
            when (event.key) {
                Key.One -> { resetFocus(); inspectorTab = InspectorTab.ANALYSIS; true }
                Key.Two -> { resetFocus(); inspectorTab = InspectorTab.NOTES; true }
                Key.Three -> { resetFocus(); inspectorTab = InspectorTab.ASK; true }
                Key.Four -> { resetFocus(); inspectorTab = InspectorTab.SHEET; true }
                Key.K -> {
                    rightCollapsed = false
                    inspectorTab = InspectorTab.ASK
                    askFocusSignal++
                    true
                }
                Key.B -> { leftCollapsed = !leftCollapsed; true }
                Key.I -> { rightCollapsed = !rightCollapsed; true }
                Key.V -> {
                    if (focusTracker.isTextInputFocused) {
                        false
                    } else {
                        resetFocus()
                        scope.launch {
                            val payload = withContext(Dispatchers.IO) {
                                readClipboardPayload(container.storage.importsDir)
                            }
                            when (payload) {
                                is ClipboardPayload.ImageFile -> openImportDialog(listOf(payload.file), "")
                                is ClipboardPayload.Files -> {
                                    if (payload.files.isNotEmpty()) openImportDialog(payload.files, "")
                                }
                                is ClipboardPayload.Text -> {
                                    if (payload.text.isNotBlank()) openImportDialog(emptyList(), payload.text)
                                }
                                ClipboardPayload.Empty -> Unit
                            }
                        }
                        true
                    }
                }
                else -> false
            }
        } else if (event.key == Key.Escape) {
            resetFocus()
            true
        } else if (destination != WorkbenchDestination.STUDY || showExam) {
            false
        } else if (focusTracker.isTextInputFocused) {
            false
        } else if (state.session?.question == null) {
            false
        } else {
            when (event.key) {
                Key.A, Key.One -> { controller.selectOption("A"); true }
                Key.B, Key.Two -> { controller.selectOption("B"); true }
                Key.C, Key.Three -> { controller.selectOption("C"); true }
                Key.D, Key.Four -> { controller.selectOption("D"); true }
                Key.E, Key.Five -> { controller.selectOption("E"); true }
                Key.DirectionLeft -> { controller.prev(); true }
                Key.DirectionRight -> { controller.next(); true }
                Key.Spacebar -> {
                    if (!state.answered) {
                        controller.submitAnswer()
                    } else if (state.session?.finished == false) {
                        controller.next()
                    }
                    true
                }
                Key.F -> { controller.toggleFavorite(); true }
                Key.X -> { controller.toggleKill(); true }
                else -> false
            }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .focusRequester(rootFocusRequester)
            .onPreviewKeyEvent(onKeyEvent)
            .focusable()
    ) {
        Row(Modifier.fillMaxSize()) {
            DesktopActivityBar(
                active = destination,
                onSelect = { destination = it },
                onOpenPomodoro = { showPomodoro = true },
                onOpenImport = { openImportDialog(emptyList(), "") },
                onOpenBackup = {
                    backupInitialAction = null
                    showBackup = true
                },
                onOpenProviders = { showProviders = true },
                onOpenAppearance = { showAppearance = true },
                pomodoroActive = pomodoroState.phase.isActive
            )

            AnimatedContent(
                targetState = destination,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInVertically(ShuaMotion.gentleSpring()) { it / 28 }) togetherWith
                        (fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 36 })
                },
                label = "workbenchDestination",
                modifier = Modifier.weight(1f).fillMaxHeight()
            ) { currentDest ->
                when (currentDest) {
                    WorkbenchDestination.WRONGBOOK -> WrongBookView(
                        container = container,
                        onStartStudy = { bankId, mode, filterJson ->
                            val filter = StudyFilter.fromFingerprint(filterJson) ?: StudyFilter()
                            controller.loadSession(bankId, mode, filter)
                            selectedBankId = bankId
                            destination = WorkbenchDestination.STUDY
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    WorkbenchDestination.STATS -> StatsView(
                        container = container,
                        onStartStudy = { bankId, mode, filterJson ->
                            val filter = StudyFilter.fromFingerprint(filterJson) ?: StudyFilter()
                            controller.loadSession(bankId, mode, filter)
                            selectedBankId = bankId
                            destination = WorkbenchDestination.STUDY
                        },
                        onOpenQuestion = { qId ->
                            scope.launch {
                                val q = withContext(Dispatchers.IO) { container.db.questionDao().getById(qId) }
                                if (q != null) {
                                    controller.loadSession(q.bankId, StudyMode.STANDARD, StudyFilter())
                                    selectedBankId = q.bankId
                                    destination = WorkbenchDestination.STUDY
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    WorkbenchDestination.KNOWLEDGE -> KnowledgeView(
                        container = container,
                        onOpenBank = { bankId ->
                            controller.loadSession(bankId, StudyMode.STANDARD, StudyFilter())
                            selectedBankId = bankId
                            destination = WorkbenchDestination.STUDY
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    WorkbenchDestination.SEARCH -> SearchView(
                        container = container,
                        onOpenQuestion = { bankId, _ ->
                            controller.loadSession(bankId, StudyMode.STANDARD, StudyFilter())
                            selectedBankId = bankId
                            destination = WorkbenchDestination.STUDY
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    WorkbenchDestination.STUDY -> {
                        Column(Modifier.fillMaxSize()) {
                        WorkbenchTopBar(
                            bankName = state.bankName,
                            chapter = state.filter.chapters.singleOrNull(),
                            mode = activeMode,
                            hasActiveBank = activeBankId != null,
                            correctStreak = state.correctStreak,
                            streakPaused = state.streakPaused,
                            shieldReady = state.streakShieldReady,
                            leftCollapsed = leftCollapsed,
                            rightCollapsed = rightCollapsed,
                            onToggleLeft = { leftCollapsed = !leftCollapsed },
                            onToggleRight = { rightCollapsed = !rightCollapsed },
                            onSwitchMode = switchMode,
                            onOpenExam = { showExam = true },
                            onOpenImport = { openImportDialog(emptyList(), "") },
                            onOpenBackup = {
                                backupInitialAction = null
                                showBackup = true
                            },
                            onOpenProviders = { showProviders = true },
                            onOpenAppearance = { showAppearance = true }
                        )

                        Row(Modifier.fillMaxWidth().weight(1f).padding(start = 8.dp, end = 8.dp, bottom = 8.dp, top = 4.dp)) {
                            AnimatedVisibility(
                                visible = !leftCollapsed,
                                enter = expandHorizontally(ShuaMotion.gentleSpring()) + fadeIn(tween(200)),
                                exit = shrinkHorizontally(ShuaMotion.gentleSpring()) + fadeOut(tween(150))
                            ) {
                                Row(Modifier.fillMaxHeight()) {
                                    FrostedGlassPanel(
                                        shape = RoundedCornerShape(16.dp),
                                        elevation = 10.dp,
                                        modifier = Modifier.width(leftWidthDp.dp).fillMaxHeight()
                                    ) {
                                        BankTreePane(
                                            container = container,
                                            banks = banks,
                                            selectedBankId = selectedBankId,
                                            activeBankId = state.bankId.takeIf { it >= 0 },
                                            activeChapter = state.filter.chapters.singleOrNull(),
                                            focusTracker = focusTracker,
                                            onOpenBank = openBank,
                                            onOpenChapter = openChapter,
                                            onImportShua = {
                                                backupInitialAction = BackupInitialAction.IMPORT_SHUA
                                                showBackup = true
                                            },
                                            onImportQbk = {
                                                backupInitialAction = BackupInitialAction.IMPORT_QBK
                                                showBackup = true
                                            },
                                            onImportDocument = { openImportDialog(emptyList(), "") },
                                            onGenerateAnswers = { generateTargetBank = it },
                                            onBankDeleted = { id ->
                                                if (state.bankId == id) {
                                                    controller.closeSession()
                                                    selectedBankId = null
                                                }
                                            },
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    VerticalSplitter(
                                        onDrag = { dx ->
                                            leftWidthDp = (leftWidthDp + dx / density.density).coerceIn(200f, 400f)
                                        }
                                    )
                                }
                            }

                            FrostedGlassPanel(
                                shape = RoundedCornerShape(16.dp),
                                elevation = 12.dp,
                                alphaScale = 0.90f,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            ) {
                                StudyCanvasPane(
                                    container = container,
                                    controller = controller,
                                    state = state,
                                    focusTracker = focusTracker,
                                    banks = banks,
                                    onOpenBank = openBank,
                                    onImportDocument = { openImportDialog(emptyList(), "") },
                                    onImportShua = {
                                        backupInitialAction = BackupInitialAction.IMPORT_SHUA
                                        showBackup = true
                                    },
                                    onImportQbk = {
                                        backupInitialAction = BackupInitialAction.IMPORT_QBK
                                        showBackup = true
                                    },
                                    onOpenPomodoro = { showPomodoro = true },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            AnimatedVisibility(
                                visible = !rightCollapsed,
                                enter = expandHorizontally(ShuaMotion.gentleSpring()) + fadeIn(tween(200)),
                                exit = shrinkHorizontally(ShuaMotion.gentleSpring()) + fadeOut(tween(150))
                            ) {
                                Row(Modifier.fillMaxHeight()) {
                                    VerticalSplitter(
                                        onDrag = { dx ->
                                            rightWidthDp = (rightWidthDp - dx / density.density).coerceIn(300f, 560f)
                                        }
                                    )
                                    FrostedGlassPanel(
                                        shape = RoundedCornerShape(16.dp),
                                        elevation = 10.dp,
                                        modifier = Modifier.width(rightWidthDp.dp).fillMaxHeight()
                                    ) {
                                        InspectorPane(
                                            controller = controller,
                                            state = state,
                                            selectedTab = inspectorTab,
                                            onSelectTab = {
                                                resetFocus()
                                                inspectorTab = it
                                            },
                                            askFocusSignal = askFocusSignal,
                                            focusTracker = focusTracker,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
        }

        state.toast?.let { message ->
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    tonalElevation = 3.dp,
                    shadowElevation = 8.dp
                ) {
                    Text(
                        message,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }

    if (showBackup) {
        ShuaBackupDialog(
            container = container,
            banks = banks,
            initialAction = backupInitialAction,
            onBankImported = { id ->
                if (id >= 0) {
                    selectedBankId = id
                    controller.loadSession(id, activeMode, StudyFilter())
                }
            },
            onRestored = {
                selectedBankId = null
                controller.closeSession()
            },
            onDismiss = {
                showBackup = false
                backupInitialAction = null
            }
        )
    }
    if (showProviders) {
        ProvidersDialog(
            container = container,
            onProviderChanged = { controller.refreshAskModelName() },
            onDismiss = { showProviders = false }
        )
    }
    if (showExam) {
        FrostedDialog(
            onDismissRequest = { showExam = false },
            modifier = Modifier.width(1080.dp).height(760.dp),
            shape = RoundedCornerShape(22.dp)
        ) {
            ExamView(
                container = container,
                onOpenQuestion = { bankId, _ ->
                    showExam = false
                    controller.loadSession(bankId, StudyMode.STANDARD, StudyFilter())
                    selectedBankId = bankId
                    destination = WorkbenchDestination.STUDY
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    if (showAppearance) {
        AppearanceWorkbenchDialog(
            settings = settings,
            settingsStore = container.settings,
            themeAssetStore = container.themeAssetStore,
            onDismiss = { showAppearance = false }
        )
    }
    if (showImport) {
        ImportDocumentDialog(
            container = container,
            initialFiles = pendingImportFiles,
            onInitialFilesConsumed = { pendingImportFiles = emptyList() },
            onBankImported = { id ->
                closeImportDialog()
                if (id >= 0) {
                    selectedBankId = id
                    controller.loadSession(id, activeMode, StudyFilter())
                }
            },
            onDismiss = { closeImportDialog() },
            initialText = pendingImportText
        )
    }
    generateTargetBank?.let { bank ->
        GenerateAnswersDialog(
            container = container,
            bank = bank,
            onDismiss = { generateTargetBank = null }
        )
    }
    if (showPomodoro) {
        PomodoroDialog(
            controller = container.pomodoro,
            onDismiss = { showPomodoro = false }
        )
    }
}

@Composable
private fun WorkbenchTopBar(
    bankName: String,
    chapter: String?,
    mode: StudyMode,
    hasActiveBank: Boolean,
    correctStreak: Int,
    streakPaused: Boolean,
    shieldReady: Boolean,
    leftCollapsed: Boolean,
    rightCollapsed: Boolean,
    onToggleLeft: () -> Unit,
    onToggleRight: () -> Unit,
    onSwitchMode: (StudyMode) -> Unit,
    onOpenExam: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenAppearance: () -> Unit
) {
    val extra = shuaColors
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(extra.dockBgTop)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TopToggle(
            icon = Icons.Filled.Menu,
            label = "题库",
            active = !leftCollapsed,
            onClick = onToggleLeft
        )
        Column(Modifier.widthIn(min = 120.dp, max = 260.dp)) {
            Text(
                text = bankName.ifBlank { "刷了个题" },
                style = serifTitle(14.sp, FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = buildString {
                    if (chapter != null) {
                        append(chapter)
                        append(" · ")
                    }
                    append(modeLabel(mode))
                },
                style = MaterialTheme.typography.labelSmall,
                color = extra.inkFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.weight(1f))

        ModeSegmentedPills(
            activeMode = mode,
            enabled = hasActiveBank,
            onSelect = onSwitchMode
        )

        StreakPill(
            streak = correctStreak,
            paused = streakPaused,
            shieldReady = shieldReady
        )

        TopToggle(
            icon = Icons.AutoMirrored.Filled.Notes,
            label = "解析",
            active = !rightCollapsed,
            onClick = onToggleRight
        )

        Spacer(Modifier.width(2.dp))

        TopAction(Icons.Filled.UploadFile, "模拟测试", onOpenExam)
        TopAction(Icons.Filled.UploadFile, "+ 导入文档", onOpenImport)
        TopAction(Icons.Filled.Save, "导入/备份", onOpenBackup)
        TopAction(Icons.Filled.Settings, "AI 模型", onOpenProviders)
        TopAction(Icons.Filled.Palette, "外观主题", onOpenAppearance)
    }
}

@Composable
private fun TopToggle(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier
            .height(30.dp)
            .clip(shape)
            .background(if (active) extra.terracottaSoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, if (active) extra.terracotta.copy(alpha = 0.45f) else extra.creamLine, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            icon,
            contentDescription = label,
            modifier = Modifier.size(14.dp),
            tint = if (active) extra.terracottaDeep else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) extra.terracottaDeep else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun ModeSegmentedPills(
    activeMode: StudyMode,
    enabled: Boolean,
    onSelect: (StudyMode) -> Unit
) {
    val extra = shuaColors
    val options = remember {
        listOf(
            StudyMode.STANDARD to "标准",
            StudyMode.SPEED to "速刷",
            StudyMode.RECITE to "背题",
            StudyMode.RANDOM to "随机"
        )
    }
    val containerShape = RoundedCornerShape(10.dp)
    Row(
        Modifier
            .clip(containerShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .border(1.dp, extra.creamLine, containerShape)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (mode, label) ->
            val selected = mode == activeMode
            val pillShape = RoundedCornerShape(8.dp)
            Box(
                Modifier
                    .height(26.dp)
                    .clip(pillShape)
                    .background(if (selected) extra.terracotta else Color.Transparent)
                    .then(if (enabled) Modifier.clickable { onSelect(mode) } else Modifier)
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = when {
                        selected -> Color.White
                        enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> extra.inkFaint.copy(alpha = 0.6f)
                    },
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun StreakPill(streak: Int, paused: Boolean, shieldReady: Boolean) {
    val extra = shuaColors
    val hot = streak > 0 && !paused
    val bg = if (hot) extra.terracotta else extra.terracottaSoft.copy(alpha = 0.55f)
    val fg = if (hot) Color.White else extra.terracottaDeep
    Row(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .then(
                if (shieldReady) Modifier.border(1.dp, extra.amber, CircleShape)
                else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = if (hot) "手感火热 ×$streak" else "火苗待续",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            maxLines = 1
        )
        if (shieldReady) {
            Text(
                text = "护盾",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = if (hot) Color(0xFFFFE7A3) else extra.amber,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun TopAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    val extra = shuaColors
    val shape = RoundedCornerShape(8.dp)
    Row(
        Modifier
            .height(30.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .border(1.dp, extra.creamLine, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(14.dp), tint = extra.inkSoft)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun VerticalSplitter(onDrag: (Float) -> Unit) {
    val extra = shuaColors
    val hoverIcon = remember { PointerIcon(Cursor(Cursor.E_RESIZE_CURSOR)) }
    Box(
        Modifier
            .fillMaxHeight()
            .width(8.dp)
            .pointerHoverIcon(hoverIcon)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(extra.creamLine)
        )
    }
}

private fun modeLabel(mode: StudyMode): String = when (mode) {
    StudyMode.STANDARD, StudyMode.SEQUENTIAL -> "标准"
    StudyMode.SPEED -> "速刷"
    StudyMode.RECITE -> "背题"
    StudyMode.RANDOM -> "随机"
    StudyMode.EXAM -> "测试"
}
