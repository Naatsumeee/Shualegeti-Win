package com.examhelper.shua.ui.workbench

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.data.generate.AnswerGenerator
import com.examhelper.shua.data.model.ChatTurn
import com.examhelper.shua.data.model.JudgeOptions
import com.examhelper.shua.ui.study.StudyController
import com.examhelper.shua.ui.study.StudyUiState
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.Markdown
import com.examhelper.shua.ui.theme.MonoText
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable
fun InspectorPane(
    controller: StudyController,
    state: StudyUiState,
    selectedTab: InspectorTab,
    onSelectTab: (InspectorTab) -> Unit,
    askFocusSignal: Int,
    focusTracker: WorkbenchFocusTracker,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    Column(
        modifier.background(Color.Transparent)
    ) {
        Row(
            Modifier.fillMaxWidth().height(42.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            InspectorTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val shape = RoundedCornerShape(8.dp)
                val badge = when (tab) {
                    InspectorTab.NOTES -> state.notes.size.takeIf { it > 0 }
                    InspectorTab.ASK -> state.chat.size.takeIf { it > 0 }
                    InspectorTab.SHEET -> state.answeredQuestionIds.size.takeIf { it > 0 }
                    InspectorTab.ANALYSIS -> null
                }
                Row(
                    Modifier
                        .weight(1f)
                        .height(30.dp)
                        .clip(shape)
                        .background(if (selected) extra.terracottaSoft else Color.Transparent)
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) extra.terracottaDeep else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    if (badge != null) {
                        Spacer(Modifier.width(3.dp))
                        Text(
                            badge.toString(),
                            style = monoStyle(9.sp, FontWeight.SemiBold),
                            color = if (selected) extra.terracottaDeep else extra.inkFaint
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = extra.creamLine)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                    (slideInHorizontally(tween(200)) { dir * (it / 8) } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(140)) { -dir * (it / 10) } + fadeOut(tween(120)))
                },
                label = "inspectorTabContent"
            ) { tab ->
                when (tab) {
                    InspectorTab.ANALYSIS -> AnalysisTab(controller, state)
                    InspectorTab.NOTES -> NotesTab(controller, state, focusTracker)
                    InspectorTab.ASK -> AskTab(controller, state, askFocusSignal, focusTracker)
                    InspectorTab.SHEET -> AnswerSheetTab(controller, state)
                }
            }
        }
    }
}

@Composable
private fun AnalysisTab(controller: StudyController, state: StudyUiState) {
    val q = state.session?.question
    if (q == null) {
        InspectorEmptyHint("开始刷题后，这里会显示参考答案、解析与深度解题。")
        return
    }
    val extra = shuaColors
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PaperCard(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SemanticChip("参考答案", ChipTone.Brand)
                    if (q.deepSolved) SemanticChip("深度解题", ChipTone.Verdant)
                    if (q.aiGenerated) SemanticChip("AI 生成", ChipTone.Amber)
                    q.confidence?.let { SemanticChip("置信 $it", ChipTone.Neutral) }
                }
                val answerText = JudgeOptions.answerText(q.type, q.answer).ifBlank { "暂无参考答案" }
                Text(
                    answerText,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (q.answerVerified) {
                    Text("AI 答案与参考答案一致", style = MaterialTheme.typography.labelSmall, color = extra.verdant)
                }
            }
        }

        val original = q.originalAnswer?.trim().orEmpty()
        val ai = q.aiAnswer?.trim().orEmpty()
        if (original.isNotEmpty() && ai.isNotEmpty() && !AnswerGenerator.answersMatch(original, ai, q.type)) {
            PaperCard(
                modifier = Modifier.fillMaxWidth(),
                container = extra.amberSoft.copy(alpha = 0.55f),
                borderColor = extra.amber.copy(alpha = 0.45f)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "原题库答案与 AI 答案冲突",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = extra.amber
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("原题库", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                            Text(
                                JudgeOptions.answerText(q.type, original),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text("AI 答案", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                            Text(
                                JudgeOptions.answerText(q.type, ai),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        PaperCard(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("解析", style = serifTitle(14.sp, FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
                val analysis = q.analysis?.trim().orEmpty()
                if (analysis.isEmpty()) {
                    Text(
                        "还没有解析。点击下方「深度解题」，让 AI 逐项拆解这道题。",
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.inkFaint
                    )
                } else {
                    Markdown.MarkdownText(
                        text = analysis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        PaperCard(Modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = controller::deepSolve,
                        enabled = !state.deepSolving,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        if (state.deepSolving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(if (q.deepSolved) "重新深度解题" else "深度解题")
                    }
                    if (state.deepSolving) {
                        OutlinedButton(
                            onClick = controller::stopDeepSolve,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) { Text("停止") }
                    }
                }
                if (state.deepSolving || state.deepStream.isNotBlank() || state.deepReasoning.isNotBlank()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(extra.ivorySunken.copy(alpha = 0.65f))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (state.deepReasoning.isNotBlank()) {
                            Text("思考过程", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                            Text(
                                state.deepReasoning.takeLast(1400),
                                style = monoStyle(11.sp, FontWeight.Normal),
                                color = extra.inkSoft
                            )
                        }
                        if (state.deepStream.isNotBlank()) {
                            Markdown.MarkdownText(
                                text = state.deepStream,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                tight = true
                            )
                        } else if (state.deepReasoning.isBlank()) {
                            Text("正在连接模型…", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                        }
                    }
                }
                state.deepError?.let { err ->
                    Text(err, style = MaterialTheme.typography.labelSmall, color = extra.sage)
                }
                Text(
                    "AI 生成内容仅供参考，请结合教材核对。",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkFaint
                )
            }
        }
    }
}

private val noteTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun formatNoteTime(ts: Long): String =
    Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(noteTimeFormatter)

@Composable
private fun InspectorEmptyHint(message: String) {
    val extra = shuaColors
    Box(
        Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = extra.inkFaint,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun NotesTab(
    controller: StudyController,
    state: StudyUiState,
    focusTracker: WorkbenchFocusTracker
) {
    val q = state.session?.question
    if (q == null) {
        InspectorEmptyHint("开始刷题后，可以为当前题目添加带时间戳的笔记。")
        return
    }
    val extra = shuaColors
    var draft by remember(q.id) { mutableStateOf("") }
    var editingId by remember(q.id) { mutableStateOf<String?>(null) }
    var editingText by remember(q.id) { mutableStateOf("") }
    val notes = state.notes

    Column(
        Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "题目笔记",
                style = serifTitle(14.sp, FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            MonoText("${notes.size} 条", size = 11.sp, color = extra.inkFaint)
            Spacer(Modifier.weight(1f))
            Text("自动保存到本题", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
        }
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.take(2000) },
            modifier = Modifier.fillMaxWidth().trackTextFocus(focusTracker, "note-draft"),
            placeholder = { Text("写下你的记忆点、易错点…", style = MaterialTheme.typography.bodySmall) },
            textStyle = MaterialTheme.typography.bodyMedium,
            minLines = 3,
            maxLines = 6,
            shape = RoundedCornerShape(12.dp)
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(
                onClick = {
                    val text = draft.trim()
                    if (text.isNotEmpty()) {
                        controller.addNote(q.id, text)
                        draft = ""
                    }
                },
                enabled = draft.isNotBlank(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp)
            ) { Text("添加笔记") }
        }
        HorizontalDivider(color = extra.creamLine)
        if (notes.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    "还没有笔记。每次添加都会带上时间戳，切换题目或重启后仍会保留。",
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.inkFaint,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                items(notes, key = { it.id }) { note ->
                    val editing = editingId == note.id
                    PaperCard(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    formatNoteTime(note.createdAt),
                                    style = monoStyle(10.sp, FontWeight.Medium),
                                    color = extra.inkFaint,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!editing) {
                                    IconButton(
                                        onClick = {
                                            editingId = note.id
                                            editingText = note.content
                                        },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Edit,
                                            contentDescription = "编辑笔记",
                                            modifier = Modifier.size(14.dp),
                                            tint = extra.inkSoft
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { controller.deleteNote(q.id, note.id) },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "删除笔记",
                                        modifier = Modifier.size(14.dp),
                                        tint = extra.sage
                                    )
                                }
                            }
                            if (editing) {
                                OutlinedTextField(
                                    value = editingText,
                                    onValueChange = { editingText = it.take(2000) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .trackTextFocus(focusTracker, "note-edit-${note.id}"),
                                    textStyle = MaterialTheme.typography.bodySmall,
                                    minLines = 2,
                                    maxLines = 5,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)
                                ) {
                                    TextButton(onClick = { editingId = null }) { Text("取消") }
                                    Button(
                                        onClick = {
                                            controller.updateNote(q.id, note.id, editingText)
                                            editingId = null
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) { Text("保存") }
                                }
                            } else {
                                Text(
                                    note.content,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AskTab(
    controller: StudyController,
    state: StudyUiState,
    askFocusSignal: Int,
    focusTracker: WorkbenchFocusTracker
) {
    val q = state.session?.question
    if (q == null) {
        InspectorEmptyHint("开始刷题后，可以就当前题目向 AI 追问。")
        return
    }
    val extra = shuaColors
    var draft by remember(q.id) { mutableStateOf("") }
    val listState = rememberLazyListState()
    val inputFocus = remember(q.id) { FocusRequester() }

    LaunchedEffect(askFocusSignal) {
        if (askFocusSignal > 0) runCatching { inputFocus.requestFocus() }
    }
    LaunchedEffect(state.chat.size, state.asking, state.askStream.length / 80) {
        val target = when {
            state.asking && state.askStream.isNotBlank() -> state.chat.size
            state.chat.isNotEmpty() -> state.chat.lastIndex
            else -> -1
        }
        if (target >= 0) runCatching { listState.scrollToItem(target) }
    }

    fun send() {
        val text = draft.trim()
        if (text.isNotEmpty() && !state.asking) {
            controller.askAi(text)
            draft = ""
        }
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "问 AI",
                style = serifTitle(14.sp, FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                state.askModelName ?: "未配置模型",
                style = monoStyle(11.sp, FontWeight.Medium),
                color = extra.terracotta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (state.chat.isNotEmpty() && !state.asking) {
                IconButton(onClick = controller::clearAsk, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "清空对话",
                        modifier = Modifier.size(15.dp),
                        tint = extra.inkFaint
                    )
                }
            }
        }
        HorizontalDivider(color = extra.creamLine)

        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (state.chat.isEmpty() && state.askStream.isBlank() && !state.asking) {
                Box(
                    Modifier.fillMaxSize().padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (state.deepSolved) {
                            "已深度解题，可以继续追问考点、易错点或相似题。"
                        } else {
                            "对这道题有疑问？直接提问，AI 会结合题干、选项与当前作答状态回答。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.inkFaint,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 6.dp)
                ) {
                    items(state.chat, key = { it.id }) { turn -> AskBubble(turn) }
                    if (state.asking) {
                        item(key = "ask-stream") {
                            val streamText = state.askStream
                            if (streamText.isNotBlank()) {
                                AskBubble(ChatTurn(role = "assistant", text = streamText))
                            } else {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = extra.terracotta
                                    )
                                    Text(
                                        "模型思考中…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = extra.terracotta
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        state.askError?.let { err ->
            Text(err, style = MaterialTheme.typography.labelSmall, color = extra.sage)
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(500) },
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(inputFocus)
                    .trackTextFocus(focusTracker, "ask-input"),
                placeholder = {
                    Text(
                        if (state.deepSolved) "继续追问这道题…" else "追问这道题…",
                        style = MaterialTheme.typography.bodySmall
                    )
                },
                textStyle = MaterialTheme.typography.bodySmall,
                minLines = 1,
                maxLines = 3,
                shape = RoundedCornerShape(12.dp),
                enabled = !state.asking
            )
            if (state.asking) {
                OutlinedButton(
                    onClick = controller::stopAskAi,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp)
                ) { Text("停止") }
            } else {
                Button(
                    onClick = { send() },
                    enabled = draft.isNotBlank(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = "发送",
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("发送")
                }
            }
        }
    }
}

@Composable
private fun AskBubble(turn: ChatTurn) {
    val extra = shuaColors
    val isUser = turn.isUser
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Box(
            Modifier
                .fillMaxWidth(if (isUser) 0.86f else 1f)
                .clip(
                    RoundedCornerShape(
                        topStart = 12.dp,
                        topEnd = 12.dp,
                        bottomStart = if (isUser) 12.dp else 3.dp,
                        bottomEnd = if (isUser) 3.dp else 12.dp
                    )
                )
                .background(if (isUser) extra.terracottaSoft else extra.ivorySunken.copy(alpha = 0.85f))
                .padding(horizontal = 11.dp, vertical = 8.dp)
        ) {
            if (isUser) {
                Text(
                    turn.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            } else {
                Markdown.MarkdownText(
                    text = turn.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    tight = true
                )
            }
        }
    }
}

@Composable
private fun AnswerSheetTab(controller: StudyController, state: StudyUiState) {
    val session = state.session
    if (session == null) {
        InspectorEmptyHint("开始刷题后，答题卡会按题号显示作答状态，点击即可跳题。")
        return
    }
    val extra = shuaColors
    val total = session.total.coerceAtLeast(0)
    val columns = 6
    val rows = remember(total) { (0 until total).toList().chunked(columns) }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "答题卡",
                style = serifTitle(14.sp, FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            MonoText("${state.answeredQuestionIds.size}/$total", color = extra.terracotta)
            Spacer(Modifier.weight(1f))
            if (state.roundWrongOnly) {
                SemanticChip("本轮错题重刷", ChipTone.Brand)
            } else if (state.roundWrongCount > 0) {
                SemanticChip("错 ${state.roundWrongCount}", ChipTone.Sage)
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LegendDot(extra.terracotta, "当前")
            LegendDot(MaterialTheme.colorScheme.primaryContainer, "已答")
            LegendDot(extra.verdant, "答对")
            LegendDot(extra.sage, "答错")
        }
        if (state.roundWrongCount > 0 && !state.roundWrongOnly) {
            Button(
                onClick = controller::brushRoundWrong,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text("只刷本轮错题（${state.roundWrongCount}）")
            }
        }
        HorizontalDivider(color = extra.creamLine)
        if (total == 0) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    "当前筛选条件下没有题目。",
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.inkFaint
                )
            }
        } else {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                items(rows) { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        row.forEach { index ->
                            val number = index + 1
                            val qid = state.queueQuestionIds.getOrNull(index)
                            val isCurrent = number == session.indexInQueue
                            val isAnswered = if (qid != null) {
                                qid in state.answeredQuestionIds
                            } else {
                                index < session.doneCount
                            }
                            val isCorrect = qid != null && qid in state.correctQuestionIds
                            val isWrong = qid != null && qid in state.wrongQuestionIds
                            val bg = when {
                                isCurrent -> extra.terracotta
                                isWrong -> extra.sageSoft
                                isCorrect -> extra.verdantSoft
                                isAnswered -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                            val fg = when {
                                isCurrent -> Color.White
                                isWrong -> extra.sage
                                isCorrect -> extra.verdant
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            val cellShape = RoundedCornerShape(9.dp)
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(cellShape)
                                    .background(bg)
                                    .border(
                                        1.dp,
                                        if (isCurrent) extra.terracotta.copy(alpha = 0.4f) else extra.creamLine,
                                        cellShape
                                    )
                                    .clickable { controller.seek(index) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    number.toString(),
                                    style = monoStyle(
                                        if (number >= 1000) 9.sp else 11.sp,
                                        FontWeight.Medium
                                    ),
                                    color = fg,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = shuaColors.inkFaint)
    }
}
