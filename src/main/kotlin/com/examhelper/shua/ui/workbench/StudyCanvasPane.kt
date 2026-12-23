package com.examhelper.shua.ui.workbench

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.JudgeOptions
import com.examhelper.shua.data.model.QuestionChoices
import com.examhelper.shua.data.model.QuestionOption
import com.examhelper.shua.data.repo.StudySession
import com.examhelper.shua.ui.platform.loadImageBitmap
import com.examhelper.shua.ui.pomodoro.PomodoroStudyBar
import com.examhelper.shua.ui.study.StudyController
import com.examhelper.shua.ui.study.StudyUiState
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.Latex
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.FrostedGlassPanel
import com.examhelper.shua.ui.theme.QuestionNumberBadge
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.ShuaMotion
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import com.examhelper.shua.ui.theme.springInteractive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun StudyCanvasPane(
    container: AppContainer,
    controller: StudyController,
    state: StudyUiState,
    focusTracker: WorkbenchFocusTracker,
    banks: List<QuestionBank> = emptyList(),
    onOpenBank: (Long) -> Unit = {},
    onImportDocument: () -> Unit = {},
    onImportShua: () -> Unit,
    onImportQbk: () -> Unit,
    onOpenPomodoro: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val pomodoroState by container.pomodoro.state.collectAsState()
    var confettiMilestone by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(state.streakMilestone) { confettiMilestone = state.streakMilestone }

    Box(modifier.background(Color.Transparent)) {
        val currentKey = when {
            state.loading -> "loading"
            state.session == null -> "welcome"
            state.session?.finished == true -> "finished"
            state.session?.question == null -> "empty"
            else -> "q-${state.session?.question?.id}"
        }
        AnimatedContent(
            targetState = currentKey,
            transitionSpec = {
                val dir = state.lastNavigationDirection
                if (targetState.startsWith("q-") && initialState.startsWith("q-") && dir != 0) {
                    (slideInHorizontally(ShuaMotion.snappySpring()) { width -> dir * (width / 5) } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(140)) { width -> -dir * (width / 7) } + fadeOut(tween(120)))
                } else {
                    fadeIn(tween(220)) togetherWith fadeOut(tween(140))
                }
            },
            label = "studyCanvasTransition",
            modifier = Modifier.fillMaxSize()
        ) { key ->
            when {
                key == "loading" -> LoadingView()
                key == "welcome" -> WelcomeDashboardView(banks, onOpenBank, onImportDocument, onImportShua, onImportQbk)
                key == "finished" -> FinishedView(state, controller)
                key == "empty" -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("这个筛选条件下没有题目", style = MaterialTheme.typography.bodyMedium, color = extra.inkFaint)
                    }
                }
                else -> QuestionView(container, controller, state, focusTracker)
            }
        }

        if (pomodoroState.phase.isActive) {
            PomodoroStudyBar(
                state = pomodoroState,
                onTogglePause = { container.pomodoro.togglePause() },
                onSkip = { container.pomodoro.skipPhase() },
                onOpenDialog = onOpenPomodoro,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
            )
        }

        val milestone = confettiMilestone
        if (milestone != null) {
            EdgeConfettiOverlay(milestone = milestone, modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun LoadingView() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp, color = shuaColors.terracotta)
            Text("正在载入题库…", style = MaterialTheme.typography.bodySmall, color = shuaColors.inkFaint)
        }
    }
}

@Composable
private fun WelcomeDashboardView(
    banks: List<QuestionBank>,
    onOpenBank: (Long) -> Unit,
    onImportDocument: () -> Unit,
    onImportShua: () -> Unit,
    onImportQbk: () -> Unit
) {
    val extra = shuaColors
    val recentBanks = remember(banks) {
        banks.filterNot { it.archived }
            .sortedWith(compareByDescending<QuestionBank> { it.pinned }.thenByDescending { it.id })
            .take(6)
    }
    Box(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 780.dp).padding(horizontal = 32.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(
                "刷了个题",
                style = serifTitle(40.sp, FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                if (recentBanks.isEmpty()) "把手机里的题库或文档拖进来，认真刷完每一道。"
                else "选择一个题库继续练习，或导入新文档开始整理。",
                style = MaterialTheme.typography.bodyLarge,
                color = extra.inkSoft,
                textAlign = TextAlign.Center
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onImportDocument,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 13.dp)
                ) {
                    Text("+ 导入文档 / 扫描件")
                }
                OutlinedButton(
                    onClick = onImportShua,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 13.dp)
                ) {
                    Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("导入 .shua 备份")
                }
                OutlinedButton(
                    onClick = onImportQbk,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 13.dp)
                ) {
                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("导入 .qbk")
                }
            }
            if (recentBanks.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "快速继续",
                        style = MaterialTheme.typography.labelLarge,
                        color = extra.inkSoft
                    )
                    recentBanks.chunked(2).forEach { rowBanks ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            rowBanks.forEach { bank ->
                                val interaction = remember { MutableInteractionSource() }
                                FrostedGlassPanel(
                                    shape = RoundedCornerShape(14.dp),
                                    elevation = 6.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .springInteractive(interaction, hoverScale = 1.02f, pressScale = 0.97f)
                                        .clickable(interactionSource = interaction, indication = null) {
                                            onOpenBank(bank.id)
                                        }
                                ) {
                                    Column(
                                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                bank.name,
                                                style = serifTitle(15.sp, FontWeight.SemiBold),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (bank.pinned) SemanticChip("置顶", ChipTone.Brand)
                                        }
                                        Text(
                                            bank.sourceFileName?.ifBlank { null } ?: "本地题库 · 点击开始练习",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = extra.inkFaint,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            if (rowBanks.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            Spacer(Modifier.height(2.dp))
            ShortcutCheatSheet()
        }
    }
}

@Composable
private fun ShortcutCheatSheet() {
    val extra = shuaColors
    val shortcuts = remember {
        listOf(
            "A–E / 1–5" to "选择或切换选项",
            "← / →" to "上一题 / 下一题",
            "Space" to "提交答案 / 显示解析",
            "F / X" to "收藏 / 斩题",
            "Ctrl + 1–4" to "解析 / 笔记 / 问 AI / 答题卡",
            "Ctrl + K" to "打开问 AI 并聚焦输入框",
            "Ctrl + B / I" to "收起题库 / 解析面板",
            "Esc" to "退出输入框"
        )
    }
    PaperCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("键盘快捷键", style = serifTitle(15.sp, FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
            shortcuts.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    pair.forEach { (keys, desc) ->
                        Row(
                            Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            KeyCap(keys)
                            Text(desc, style = MaterialTheme.typography.labelMedium, color = extra.inkSoft)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun KeyCap(text: String) {
    val extra = shuaColors
    val shape = RoundedCornerShape(6.dp)
    Box(
        Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, extra.creamLineStrong, shape)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = monoStyle(10.sp, FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun QuestionView(
    container: AppContainer,
    controller: StudyController,
    state: StudyUiState,
    focusTracker: WorkbenchFocusTracker
) {
    val q = state.session?.question ?: return
    val session = state.session ?: return
    val extra = shuaColors
    val focusManager = LocalFocusManager.current
    val scrollState = rememberScrollState()
    var lightbox by remember { mutableStateOf<Pair<String, ImageBitmap>?>(null) }

    LaunchedEffect(q.id) { scrollState.scrollTo(0) }

    val choices = remember(q.id, q.optionsJson, q.sharedOptionsJson) { QuestionChoices.forQuestion(q) }
    val expected = remember(q.id, q.answer, choices) { StudyController.expectedKeys(q, choices) }
    val choiceQuestion = q.type == QuestionType.SINGLE || q.type == QuestionType.MULTIPLE || q.type == QuestionType.JUDGE
    val showResult = state.revealed || state.answered || state.mode == StudyMode.RECITE
    val progress = if (session.total > 0) (session.indexInQueue.toFloat() / session.total).coerceIn(0f, 1f) else 0f

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 840.dp)
                    .align(Alignment.TopCenter)
                    .verticalScroll(scrollState)
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    QuestionNumberBadge(session.indexInQueue)
                    Text(
                        "第 ${session.indexInQueue} / ${session.total} 题",
                        style = MaterialTheme.typography.labelMedium,
                        color = extra.inkSoft
                    )
                    Spacer(Modifier.weight(1f))
                    q.chapter?.takeIf { it.isNotBlank() }?.let { SemanticChip(it, ChipTone.Neutral) }
                    q.subtype?.takeIf { it.isNotBlank() }?.let { SemanticChip(it, ChipTone.Neutral) }
                    SemanticChip(StudyController.typeCn(q.type), ChipTone.Brand)
                    q.sourcePage?.let { SemanticChip("P$it", ChipTone.Neutral) }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(extra.creamLine)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(progress)
                            .fillMaxHeight()
                            .background(extra.terracotta)
                    )
                }

                q.sharedStem?.takeIf { it.isNotBlank() }?.let { shared ->
                    PaperCard(container = extra.ivorySunken.copy(alpha = 0.7f), borderColor = extra.creamLine) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text("共用题干", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                            Latex.LatexText(
                                text = shared,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Latex.LatexText(
                    text = q.stem,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 18.sp,
                        lineHeight = 31.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )

                QuestionImages(container, q) { name, bitmap -> lightbox = name to bitmap }

                if (choices.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        choices.forEach { option ->
                            OptionRow(
                                option = option,
                                selected = option.key in state.selected,
                                isExpected = option.key in expected,
                                showResult = showResult,
                                enabled = !state.answered,
                                onClick = {
                                    focusManager.clearFocus()
                                    if (q.type == QuestionType.MULTIPLE) {
                                        controller.toggleMultiOption(option.key)
                                    } else {
                                        controller.selectOption(option.key)
                                    }
                                }
                            )
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = state.textInput,
                        onValueChange = controller::updateInputAnswer,
                        enabled = !state.answered,
                        modifier = Modifier.fillMaxWidth().trackTextFocus(focusTracker, "canvas-answer"),
                        placeholder = { Text("输入你的答案…", style = MaterialTheme.typography.bodyMedium) },
                        minLines = 3,
                        maxLines = 8,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        shape = RoundedCornerShape(12.dp)
                    )
                }

                if (state.answered || state.revealed) {
                    AnswerFeedbackCard(q = q, state = state, controller = controller, choiceQuestion = choiceQuestion)
                }

                if (state.mode == StudyMode.RECITE && !state.answered) {
                    Text(
                        "背题模式：参考答案已展示，可点击选项或按 Space 记录掌握情况。",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.inkFaint
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
        }

        BottomActionBar(
            controller = controller,
            state = state,
            session = session,
            choiceQuestion = choiceQuestion
        )
    }

    lightbox?.let { (name, bitmap) ->
        Dialog(
            onDismissRequest = { lightbox = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.86f))
                    .clickable { lightbox = null },
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = bitmap,
                    contentDescription = name,
                    modifier = Modifier.fillMaxWidth(0.9f).fillMaxHeight(0.9f),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }
}

@Composable
private fun QuestionImages(
    container: AppContainer,
    q: Question,
    onOpen: (String, ImageBitmap) -> Unit
) {
    val names = remember(q.imagesJson) { JsonCodec.decodeImages(q.imagesJson) }
    if (names.isEmpty()) return
    val items by produceState<List<Pair<String, ImageBitmap>>>(initialValue = emptyList(), names) {
        value = withContext(Dispatchers.IO) {
            names.mapNotNull { name ->
                val file = container.imageStore.resolveFile(name) ?: return@mapNotNull null
                val bitmap = runCatching { loadImageBitmap(file.readBytes()) }.getOrNull()
                    ?: return@mapNotNull null
                name to bitmap
            }
        }
    }
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEach { (name, bitmap) ->
            Image(
                bitmap = bitmap,
                contentDescription = name,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, shuaColors.creamLine, RoundedCornerShape(12.dp))
                    .clickable { onOpen(name, bitmap) },
                contentScale = ContentScale.Fit
            )
        }
    }
}

@Composable
private fun OptionRow(
    option: QuestionOption,
    selected: Boolean,
    isExpected: Boolean,
    showResult: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val extra = shuaColors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    val background by androidx.compose.animation.animateColorAsState(
        when {
            showResult && isExpected -> extra.verdantSoft
            showResult && selected && !isExpected -> extra.sageSoft
            selected -> extra.terracottaSoft
            else -> MaterialTheme.colorScheme.surface
        },
        tween(180),
        label = "optBg"
    )
    val borderColor by androidx.compose.animation.animateColorAsState(
        when {
            showResult && isExpected -> extra.verdant
            showResult && selected && !isExpected -> extra.sage
            selected -> extra.terracotta
            else -> extra.creamLineStrong
        },
        tween(180),
        label = "optBorder"
    )
    val keyBg by androidx.compose.animation.animateColorAsState(
        when {
            showResult && isExpected -> extra.verdant
            showResult && selected && !isExpected -> extra.sage
            selected -> extra.terracotta
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
        tween(180),
        label = "optKeyBg"
    )
    val keyFg = if (selected || (showResult && isExpected)) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .springInteractive(interaction, hoverScale = 1.008f, pressScale = 0.985f, enabled = enabled)
            .clip(shape)
            .background(background)
            .border(1.5.dp, borderColor, shape)
            .then(
                if (enabled) Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
                else Modifier
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(keyBg),
            contentAlignment = Alignment.Center
        ) {
            Text(option.key, style = monoStyle(12.sp, FontWeight.Bold), color = keyFg)
        }
        Latex.LatexText(
            text = option.text,
            modifier = Modifier.weight(1f).padding(top = 2.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            allowDisplay = false
        )
        if (showResult && isExpected) {
            Icon(Icons.Filled.CheckCircle, "正确答案", Modifier.size(18.dp), tint = extra.verdant)
        } else if (showResult && selected && !isExpected) {
            Icon(Icons.Filled.Cancel, "错误选项", Modifier.size(18.dp), tint = extra.sage)
        }
    }
}

@Composable
private fun AnswerFeedbackCard(
    q: Question,
    state: StudyUiState,
    controller: StudyController,
    choiceQuestion: Boolean
) {
    val extra = shuaColors
    val answered = state.answered
    val correct = state.correct
    val tone = when {
        answered && correct == true -> ChipTone.Verdant
        answered && correct == false -> ChipTone.Sage
        answered -> ChipTone.Amber
        else -> ChipTone.Brand
    }
    val title = when {
        answered && correct == true -> "回答正确"
        answered && correct == false -> "回答错误"
        answered -> "无参考答案 · 已记录"
        else -> "参考答案"
    }
    val answerText = JudgeOptions.answerText(q.type, q.answer).ifBlank { "暂无参考答案" }
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        container = if (answered && correct == false) extra.sageSoft.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface,
        borderColor = if (answered && correct == true) extra.verdant.copy(alpha = 0.45f) else extra.creamLine
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SemanticChip(title, tone)
                if (answered && correct == null) {
                    Text("不计入正确率", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                }
                if (state.correctStreak > 1) {
                    Text(
                        "连对 ×${state.correctStreak}",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.terracotta,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.End
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("参考答案", style = MaterialTheme.typography.labelMedium, color = extra.inkSoft)
                Text(
                    answerText,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (!choiceQuestion && !answered) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { controller.selfRate(true) }) { Text("我答对了") }
                    OutlinedButton(onClick = { controller.selfRate(false) }) { Text("我答错了") }
                }
            }
            if (q.answer.isNullOrBlank()) {
                Text(
                    "该题暂无参考答案，提交后仅记录作答，不计入正确率。",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkFaint
                )
            }
        }
    }
}

@Composable
private fun BottomActionBar(
    controller: StudyController,
    state: StudyUiState,
    session: StudySession,
    choiceQuestion: Boolean
) {
    val extra = shuaColors
    val focusManager = LocalFocusManager.current
    val canGoNext = !session.finished && (state.answered || state.revealed || state.mode == StudyMode.RECITE)
    val canSubmit = !state.answered && when {
        choiceQuestion -> state.selected.isNotEmpty() || !state.revealed
        else -> !state.revealed
    }
    val submitLabel = when {
        state.answered -> "已提交"
        choiceQuestion && state.selected.isEmpty() && !state.revealed -> "显示解析"
        choiceQuestion && state.selected.isEmpty() -> "选择答案"
        else -> "提交答案"
    }
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = extra.creamLine)
        Row(
            Modifier.fillMaxWidth().height(56.dp).background(extra.dockBgTop).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { focusManager.clearFocus(); controller.prev() },
                enabled = controller.currentCursor > 0,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) { Text("上一题", maxLines = 1) }
            Button(
                onClick = { focusManager.clearFocus(); controller.submitAnswer() },
                enabled = canSubmit,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp).weight(1f)
            ) { Text(submitLabel, maxLines = 1) }
            TextButton(
                onClick = { focusManager.clearFocus(); controller.toggleFavorite() },
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
            ) {
                Icon(
                    if (state.favorite) Icons.Filled.Star else Icons.Filled.StarBorder,
                    contentDescription = "收藏",
                    modifier = Modifier.size(17.dp),
                    tint = if (state.favorite) extra.amber else extra.inkSoft
                )
                Spacer(Modifier.width(4.dp))
                Text(if (state.favorite) "已收藏" else "收藏", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            TextButton(
                onClick = { focusManager.clearFocus(); controller.toggleKill() },
                modifier = Modifier.height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
            ) {
                Icon(
                    Icons.Filled.Block,
                    contentDescription = "斩题",
                    modifier = Modifier.size(17.dp),
                    tint = if (state.killed) extra.sage else extra.inkSoft
                )
                Spacer(Modifier.width(4.dp))
                Text(if (state.killed) "已斩" else "斩题", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            OutlinedButton(
                onClick = { focusManager.clearFocus(); controller.next() },
                enabled = canGoNext,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) { Text(if (session.indexInQueue >= session.total) "完成本轮" else "下一题", maxLines = 1) }
        }
    }
}

@Composable
private fun FinishedView(state: StudyUiState, controller: StudyController) {
    val extra = shuaColors
    val total = state.queueQuestionIds.size
    val answered = state.answeredQuestionIds.size
    val correct = state.correctQuestionIds.size
    val wrong = state.wrongQuestionIds.size
    val ungraded = (answered - correct - wrong).coerceAtLeast(0)
    val graded = correct + wrong
    val accuracy = if (graded > 0) (correct * 100f / graded).roundToInt() else 0
    Box(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 720.dp).padding(horizontal = 32.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text("本轮完成", style = serifTitle(32.sp, FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface)
            Text(
                if (state.roundWrongOnly) "本轮错题重刷结束" else "把错题留给下一轮，把手感留给今天。",
                style = MaterialTheme.typography.bodyMedium,
                color = extra.inkSoft
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("总题数", total.toString(), Modifier.weight(1f))
                StatTile("答对", correct.toString(), Modifier.weight(1f), valueColor = extra.verdant)
                StatTile("答错", wrong.toString(), Modifier.weight(1f), valueColor = extra.sage)
                StatTile(
                    "正确率",
                    if (graded > 0) "$accuracy%" else "—",
                    Modifier.weight(1f),
                    valueColor = extra.terracotta
                )
            }
            if (ungraded > 0) {
                Text(
                    "其中 $ungraded 题无参考答案，不计入正确率。",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkFaint
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = controller::brushRoundWrong,
                    enabled = state.roundWrongCount > 0,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                ) { Text("刷本轮错题 (${state.roundWrongCount})") }
                OutlinedButton(
                    onClick = controller::startNewRound,
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                ) { Text("再来一轮") }
            }
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    PaperCard(modifier) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(value, style = serifTitle(24.sp, FontWeight.SemiBold), color = valueColor)
            Text(label, style = MaterialTheme.typography.labelSmall, color = shuaColors.inkFaint)
        }
    }
}

private data class ConfettiPiece(
    val leftSide: Boolean,
    val startYFrac: Float,
    val vxFrac: Float,
    val vyFrac: Float,
    val gravityFrac: Float,
    val drag: Float,
    val flutterFreq: Float,
    val flutterAmpFrac: Float,
    val flutterPhase: Float,
    val rot0Deg: Float,
    val rotSpeedDeg: Float,
    val flipFreq: Float,
    val flipPhase: Float,
    val widthDp: Float,
    val heightDp: Float,
    val shape: Int,
    val color: Color,
    val delayFrac: Float
)

private data class SparkParticle(
    val leftSide: Boolean,
    val startYFrac: Float,
    val vxFrac: Float,
    val vyFrac: Float,
    val gravityFrac: Float,
    val radiusDp: Float,
    val color: Color,
    val phase: Float,
    val delayFrac: Float
)

@Composable
private fun EdgeConfettiOverlay(milestone: Int, modifier: Modifier = Modifier) {
    val confettiCount = if (milestone >= 5) 48 else 28
    val sparkCount = if (milestone >= 5) 24 else 14
    val progress = remember(milestone) { Animatable(0f) }
    LaunchedEffect(milestone) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = 1850, easing = LinearEasing))
    }
    val (pieces, sparks) = remember(milestone, confettiCount, sparkCount) {
        val rng = java.util.Random(milestone * 97L + 13L)
        val palette = listOf(
            Color(0xFFFF6B6B), Color(0xFFFFB84D), Color(0xFFFFD86B), Color(0xFF5CCB9D),
            Color(0xFF5FA8F5), Color(0xFFEC7CB5), Color(0xFFFF9A62), Color(0xFFB388EB)
        )
        val generatedPieces = List(confettiCount) { i ->
            val leftSide = i % 2 == 0
            val shape = when {
                i % 5 == 0 -> 1
                i % 7 == 0 -> 2
                else -> 0
            }
            val w = when (shape) {
                0 -> 7.5f + rng.nextFloat() * 4.5f
                1 -> 6.0f + rng.nextFloat() * 3.0f
                else -> 4.0f + rng.nextFloat() * 2.2f
            }
            val h = when (shape) {
                0 -> 3.0f + rng.nextFloat() * 2.2f
                else -> w
            }
            ConfettiPiece(
                leftSide = leftSide,
                startYFrac = 0.26f + rng.nextFloat() * 0.20f,
                vxFrac = 0.08f + rng.nextFloat() * 0.22f,
                vyFrac = -(0.22f + rng.nextFloat() * 0.34f),
                gravityFrac = 0.72f + rng.nextFloat() * 0.42f,
                drag = 2.6f + rng.nextFloat() * 1.4f,
                flutterFreq = 6.5f + rng.nextFloat() * 5.0f,
                flutterAmpFrac = 0.012f + rng.nextFloat() * 0.020f,
                flutterPhase = rng.nextFloat() * (Math.PI * 2).toFloat(),
                rot0Deg = rng.nextFloat() * 360f,
                rotSpeedDeg = (rng.nextFloat() - 0.5f) * 760f,
                flipFreq = 7.5f + rng.nextFloat() * 8.0f,
                flipPhase = rng.nextFloat() * (Math.PI * 2).toFloat(),
                widthDp = w,
                heightDp = h,
                shape = shape,
                color = palette[rng.nextInt(palette.size)],
                delayFrac = rng.nextFloat() * 0.14f
            )
        }
        val sparkPalette = listOf(Color(0xFFFFE699), Color(0xFFFFC163), Color.White, Color(0xFFFF9EC4))
        val generatedSparks = List(sparkCount) { i ->
            SparkParticle(
                leftSide = i % 2 == 0,
                startYFrac = 0.24f + rng.nextFloat() * 0.24f,
                vxFrac = 0.06f + rng.nextFloat() * 0.20f,
                vyFrac = -(0.16f + rng.nextFloat() * 0.28f),
                gravityFrac = 0.34f + rng.nextFloat() * 0.26f,
                radiusDp = 1.6f + rng.nextFloat() * 2.0f,
                color = sparkPalette[rng.nextInt(sparkPalette.size)],
                phase = rng.nextFloat() * (Math.PI * 2).toFloat(),
                delayFrac = rng.nextFloat() * 0.16f
            )
        }
        generatedPieces to generatedSparks
    }
    val diamondPath = remember { Path() }

    Canvas(modifier = modifier) {
        val tGlobal = progress.value
        val wPx = size.width
        val hPx = size.height
        if (wPx <= 0f || hPx <= 0f) return@Canvas
        val d = density

        pieces.forEach { p ->
            val localT = ((tGlobal - p.delayFrac) / (1f - p.delayFrac)).coerceIn(0f, 1f)
            if (localT <= 0f) return@forEach
            val fadeAlpha = if (localT < 0.65f) 1f else ((1f - localT) / 0.35f).coerceIn(0f, 1f)
            val edgeProgress = (1f - kotlin.math.exp((-p.drag * localT).toDouble()).toFloat()) / p.drag
            val flutter = kotlin.math.sin((p.flutterFreq * localT + p.flutterPhase).toDouble()).toFloat() * p.flutterAmpFrac
            val inwardFrac = (p.vxFrac * edgeProgress + flutter).coerceIn(0.005f, 0.24f)
            val x = if (p.leftSide) inwardFrac * wPx else wPx * (1f - inwardFrac)
            val y = (p.startYFrac + p.vyFrac * localT + 0.5f * p.gravityFrac * localT * localT) * hPx
            if (y < -24f || y > hPx + 24f) return@forEach

            val flip = kotlin.math.cos((p.flipFreq * localT + p.flipPhase).toDouble()).toFloat()
            val flipAbs = kotlin.math.abs(flip).coerceAtLeast(0.18f)
            val shadedColor = if (flip >= 0f) {
                p.color.copy(alpha = fadeAlpha * 0.94f)
            } else {
                lerp(p.color, Color.White, 0.22f).copy(alpha = fadeAlpha * 0.88f)
            }
            val rotDeg = p.rot0Deg + p.rotSpeedDeg * localT
            val pw = p.widthDp * d
            val ph = p.heightDp * d

            drawContext.canvas.save()
            drawContext.canvas.translate(x, y)
            drawContext.canvas.rotate(rotDeg)
            when (p.shape) {
                0 -> {
                    val drawnH = ph * flipAbs
                    drawRoundRect(
                        color = shadedColor,
                        topLeft = Offset(-pw / 2f, -drawnH / 2f),
                        size = Size(pw, drawnH),
                        cornerRadius = CornerRadius(1.2f * d, 1.2f * d)
                    )
                }
                1 -> {
                    val rx = pw * 0.5f
                    val ry = ph * 0.5f * flipAbs
                    diamondPath.reset()
                    diamondPath.moveTo(0f, -ry)
                    diamondPath.lineTo(rx, 0f)
                    diamondPath.lineTo(0f, ry)
                    diamondPath.lineTo(-rx, 0f)
                    diamondPath.close()
                    drawPath(diamondPath, color = shadedColor)
                }
                else -> drawCircle(color = shadedColor, radius = pw * 0.45f)
            }
            drawContext.canvas.restore()
        }

        sparks.forEach { sp ->
            val localT = ((tGlobal - sp.delayFrac) / (1f - sp.delayFrac)).coerceIn(0f, 1f)
            if (localT <= 0f) return@forEach
            val twinkle = 0.45f + 0.55f * kotlin.math.abs(
                kotlin.math.sin((localT * 14f + sp.phase).toDouble()).toFloat()
            )
            val fadeAlpha = (1f - localT).coerceIn(0f, 1f) * twinkle
            if (fadeAlpha <= 0.03f) return@forEach

            val edgeProgress = (1f - kotlin.math.exp((-2.8 * localT).toDouble()).toFloat()) / 2.8f
            val inwardFrac = (sp.vxFrac * edgeProgress).coerceIn(0.01f, 0.25f)
            val x = if (sp.leftSide) inwardFrac * wPx else wPx * (1f - inwardFrac)
            val y = (sp.startYFrac + sp.vyFrac * localT + 0.5f * sp.gravityFrac * localT * localT) * hPx
            val r = sp.radiusDp * d

            drawCircle(color = sp.color.copy(alpha = fadeAlpha * 0.35f), radius = r * 2.4f, center = Offset(x, y))
            drawCircle(color = sp.color.copy(alpha = fadeAlpha), radius = r, center = Offset(x, y))
            val ray = r * 2.2f
            val stroke = 0.9f * d
            drawLine(Color.White.copy(alpha = fadeAlpha * 0.85f), Offset(x - ray, y), Offset(x + ray, y), stroke)
            drawLine(Color.White.copy(alpha = fadeAlpha * 0.85f), Offset(x, y - ray), Offset(x, y + ray), stroke)
        }
    }
}
