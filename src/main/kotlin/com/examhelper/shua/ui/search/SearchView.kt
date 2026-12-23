package com.examhelper.shua.ui.search

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionDao
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.model.JudgeOptions
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.QuestionChoices
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.CompactTopBar
import com.examhelper.shua.ui.theme.FrostedDialog
import com.examhelper.shua.ui.theme.FrostedGlassPanel
import com.examhelper.shua.ui.theme.GlassIconButton
import com.examhelper.shua.ui.theme.Latex
import com.examhelper.shua.ui.theme.Markdown
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import com.examhelper.shua.ui.theme.springInteractive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SearchSnippet(val label: String, val preview: String)

/** 题干没命中时，找出解析或选项里的命中位置，返回带上下文的预览。 */
fun searchSnippet(row: QuestionDao.SearchRow, keyword: String): SearchSnippet? {
    val kw = keyword.trim()
    if (kw.isEmpty()) return null
    if (row.stem.contains(kw, ignoreCase = true)) return null
    row.analysis?.takeIf { it.contains(kw, ignoreCase = true) }?.let {
        return SearchSnippet("匹配解析", matchWindow(it, kw))
    }
    val optionHit = JsonCodec.decodeOptions(row.optionsJson)
        .firstOrNull { it.text.contains(kw, ignoreCase = true) }
    if (optionHit != null) {
        return SearchSnippet("匹配选项", "${optionHit.key}. ${matchWindow(optionHit.text, kw)}")
    }
    return null
}

/** 提取关键词附近的一段文本，过长时两端加省略号。 */
fun matchWindow(text: String, keyword: String, radius: Int = 36): String {
    val collapsed = text.replace(Regex("\\s+"), " ").trim()
    if (collapsed.isEmpty()) return ""
    val idx = collapsed.indexOf(keyword, ignoreCase = true)
    if (idx < 0) {
        return if (collapsed.length <= radius * 2) collapsed else collapsed.take(radius * 2) + "…"
    }
    val start = (idx - radius).coerceAtLeast(0)
    val end = (idx + keyword.length + radius).coerceAtMost(collapsed.length)
    return buildString {
        if (start > 0) append('…')
        append(collapsed.substring(start, end))
        if (end < collapsed.length) append('…')
    }
}

@Composable
fun SearchView(
    container: AppContainer,
    onOpenQuestion: (bankId: Long, questionId: Long) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val scope = rememberCoroutineScope()
    var keyword by remember { mutableStateOf("") }
    var includeArchived by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<QuestionDao.SearchRow>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<Question?>(null) }

    LaunchedEffect(keyword, includeArchived) {
        val kw = keyword.trim()
        if (kw.isEmpty()) {
            results = emptyList()
            searched = false
            searching = false
            return@LaunchedEffect
        }
        searching = true
        delay(180)
        val rows = try {
            withContext(Dispatchers.IO) {
                container.bankRepo.searchAll(kw, includeArchived = includeArchived)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        results = rows
        searched = true
        searching = false
    }

    fun openDetail(row: QuestionDao.SearchRow) {
        scope.launch {
            val loaded = runCatching {
                withContext(Dispatchers.IO) {
                    container.bankRepo.getQuestionsByIds(listOf(row.id)).firstOrNull()
                }
            }.getOrNull()
            detail = loaded ?: Question(
                id = row.id,
                bankId = row.bankId,
                orderInBank = 0,
                chapter = row.chapter,
                type = row.type,
                stem = row.stem,
                optionsJson = row.optionsJson,
                answer = row.answer,
                analysis = row.analysis
            )
        }
    }

    Column(modifier.fillMaxSize()) {
        CompactTopBar(
            title = "全库搜索",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it.take(80) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("搜索题干、选项与解析…", style = MaterialTheme.typography.bodyMedium) },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = null, tint = extra.inkFaint)
                    },
                    trailingIcon = if (keyword.isNotEmpty()) {
                        {
                            IconButton(onClick = { keyword = "" }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "清空",
                                    modifier = Modifier.size(17.dp),
                                    tint = extra.inkFaint
                                )
                            }
                        }
                    } else null,
                    shape = RoundedCornerShape(14.dp)
                )
                ArchivedToggle(
                    includeArchived = includeArchived,
                    onToggle = { includeArchived = !includeArchived }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when {
                    keyword.isBlank() -> Text(
                        "输入关键词，即时检索全部题库的题干、选项与解析",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.inkFaint
                    )
                    searching -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.8.dp,
                            color = extra.terracotta
                        )
                        Text("搜索中…", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                    }
                    searched -> Text(
                        "找到 ${results.size} 条 · " + if (includeArchived) "含归档题库" else "仅活动题库",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.inkFaint
                    )
                }
                Spacer(Modifier.weight(1f))
                if (searched && results.isNotEmpty()) {
                    Text(
                        "点击卡片预览详情",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.inkFaint
                    )
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    keyword.isBlank() -> SearchEmptyState(
                        icon = Icons.Filled.Search,
                        title = "全库搜索",
                        subtitle = "输入关键词，即时检索题干、选项与解析"
                    )
                    results.isEmpty() && (searching || !searched) -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = extra.terracotta)
                    }
                    results.isEmpty() -> SearchEmptyState(
                        icon = Icons.Filled.Search,
                        title = "没有找到匹配「${keyword.trim()}」的题目",
                        subtitle = if (includeArchived) "换个关键词试试" else "换个关键词，或开启「含归档」再试"
                    )
                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 2.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        items(results, key = { it.id }) { row ->
                            SearchResultCard(
                                row = row,
                                keyword = keyword.trim(),
                                onClick = { openDetail(row) }
                            )
                        }
                    }
                }
            }
        }
    }

    detail?.let { question ->
        val bankName = results.firstOrNull { it.id == question.id }?.bankName
        SearchDetailDialog(
            question = question,
            bankName = bankName,
            onDismiss = { detail = null },
            onOpenQuestion = {
                detail = null
                onOpenQuestion(question.bankId, question.id)
            }
        )
    }
}

@Composable
private fun ArchivedToggle(includeArchived: Boolean, onToggle: () -> Unit) {
    val extra = shuaColors
    val shape = RoundedCornerShape(14.dp)
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (includeArchived) extra.amberSoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        animationSpec = tween(150),
        label = "archiveToggleBg"
    )
    Row(
        modifier = Modifier
            .height(56.dp)
            .springInteractive(interaction, hoverScale = 1.02f, pressScale = 0.97f)
            .clip(shape)
            .background(bg)
            .border(
                1.dp,
                if (includeArchived) extra.amber.copy(alpha = 0.55f) else extra.creamLineStrong,
                shape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onToggle)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            Icons.Filled.Archive,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = if (includeArchived) extra.amber else extra.inkFaint
        )
        Text(
            "含归档",
            style = MaterialTheme.typography.labelMedium,
            color = if (includeArchived) extra.amber else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun SearchEmptyState(icon: ImageVector, title: String, subtitle: String) {
    val extra = shuaColors
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        PaperCard(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            shape = RoundedCornerShape(20.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                    tint = extra.terracotta.copy(alpha = 0.78f)
                )
                Text(
                    title,
                    style = serifTitle(17.sp, FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun SearchResultCard(row: QuestionDao.SearchRow, keyword: String, onClick: () -> Unit) {
    val extra = shuaColors
    val shape = RoundedCornerShape(16.dp)
    val match = remember(row.id, keyword) { searchSnippet(row, keyword) }
    FrostedGlassPanel(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        elevation = if (extra.flatSurface) 0.dp else 6.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SemanticChip(typeLabel(row.type), ChipTone.Brand)
                SemanticChip(row.bankName.chipText(14), ChipTone.Sage)
                row.chapter?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    SemanticChip(it.chipText(14), ChipTone.Neutral)
                }
                if (row.bankArchived) SemanticChip("已归档", ChipTone.Amber)
            }
            Latex.LatexText(
                text = row.stem,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3
            )
            match?.let { snippet ->
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        snippet.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.terracotta
                    )
                    Latex.LatexText(
                        text = snippet.preview,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        allowDisplay = false
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchDetailDialog(
    question: Question,
    bankName: String?,
    onDismiss: () -> Unit,
    onOpenQuestion: () -> Unit
) {
    val extra = shuaColors
    val scroll = rememberScrollState()
    val options = remember(question.id, question.optionsJson, question.sharedOptionsJson, question.answer) {
        JudgeOptions.displayFor(question.type, QuestionChoices.forQuestion(question))
    }
    FrostedDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(640.dp),
        shape = RoundedCornerShape(22.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SemanticChip(typeLabel(question.type), ChipTone.Brand)
                        question.subtype?.takeIf { it.isNotBlank() }?.let {
                            SemanticChip(it, ChipTone.Neutral)
                        }
                        question.chapter?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            SemanticChip(it.chipText(16), ChipTone.Sage)
                        }
                    }
                    bankName?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
                GlassIconButton(
                    icon = Icons.Filled.Close,
                    contentDescription = "关闭",
                    onClick = onDismiss
                )
            }
            HorizontalDivider(color = extra.creamLine)
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                question.sharedStem?.takeIf { it.isNotBlank() }?.let { shared ->
                    PaperCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        container = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        elevation = 0.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text("共用题干", style = MaterialTheme.typography.labelSmall, color = extra.amber)
                            Latex.LatexText(
                                text = shared,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                Latex.LatexText(
                    text = question.stem,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 23.sp),
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (options.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        options.forEach { option ->
                            PaperCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(11.dp),
                                container = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                                elevation = 0.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        option.key,
                                        style = monoStyle(12.sp, FontWeight.SemiBold),
                                        color = extra.terracotta
                                    )
                                    Latex.LatexText(
                                        text = option.text,
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        allowDisplay = false
                                    )
                                }
                            }
                        }
                    }
                }
                question.answer?.takeIf { it.isNotBlank() }?.let { answer ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SemanticChip("参考答案", ChipTone.Brand)
                        Latex.LatexText(
                            text = JudgeOptions.answerText(question.type, answer).ifBlank { answer },
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = extra.terracotta
                        )
                    }
                }
                question.analysis?.takeIf { it.isNotBlank() }?.let { analysis ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("解析", style = MaterialTheme.typography.labelMedium, color = extra.inkSoft)
                        Markdown.MarkdownText(
                            text = analysis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            HorizontalDivider(color = extra.creamLine)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "点击右侧按钮打开原题",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkFaint
                )
                TextButton(onClick = onDismiss) { Text("关闭") }
                Button(
                    onClick = onOpenQuestion,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = extra.terracotta)
                ) {
                    Text("打开题目")
                }
            }
        }
    }
}

private fun typeLabel(type: QuestionType): String = when (type) {
    QuestionType.SINGLE -> "单选"
    QuestionType.MULTIPLE -> "多选"
    QuestionType.JUDGE -> "判断"
    QuestionType.FILL -> "填空"
    QuestionType.SHORT_ANSWER -> "简答"
    QuestionType.TERM -> "名解"
}

private fun String.chipText(max: Int): String {
    val trimmed = trim()
    return if (trimmed.length <= max) trimmed else trimmed.take(max - 1) + "…"
}
