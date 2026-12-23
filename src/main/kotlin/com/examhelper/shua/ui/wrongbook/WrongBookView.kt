package com.examhelper.shua.ui.wrongbook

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.db.WrongRecord
import com.examhelper.shua.data.model.StudyFilter
import com.examhelper.shua.ui.platform.DesktopFileDialogs
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.CompactTopBar
import com.examhelper.shua.ui.theme.GlassIconButton
import com.examhelper.shua.ui.theme.Latex
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.SectionLabel
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

enum class WrongBookTab(val label: String) {
    ALL("全部"),
    WRONG("错题"),
    MASTERED("已掌握"),
    FLAGGED("重点")
}

data class WrongBookEntry(
    val record: WrongRecord,
    val question: Question,
    val bank: QuestionBank
)

/**
 * 纯过滤：只保留活动题库（自身未归档且所属题库组未归档）中的记录，再按标签筛选。
 * 展示层分组和单测共用同一套口径，避免统计数与列表数不一致。
 */
fun filterWrongEntries(
    records: List<WrongRecord>,
    questionsById: Map<Long, Question>,
    banks: List<QuestionBank>,
    tab: WrongBookTab,
    selectedBankId: Long? = null
): List<WrongBookEntry> {
    val bankById = banks.associateBy { it.id }
    val archivedIds = banks.asSequence().filter { it.archived }.map { it.id }.toSet()
    val activeBankIds = banks.asSequence()
        .filter { bank -> !bank.archived && (bank.groupId == null || bank.groupId !in archivedIds) }
        .map { it.id }
        .toSet()

    return records.mapNotNull { record ->
        val question = questionsById[record.questionId] ?: return@mapNotNull null
        val bank = bankById[question.bankId] ?: return@mapNotNull null
        if (bank.id !in activeBankIds) return@mapNotNull null
        if (selectedBankId != null && bank.id != selectedBankId) return@mapNotNull null
        val tabMatches = when (tab) {
            WrongBookTab.ALL -> true
            WrongBookTab.WRONG -> !record.mastered
            WrongBookTab.MASTERED -> record.mastered
            WrongBookTab.FLAGGED -> record.flagged
        }
        if (!tabMatches) return@mapNotNull null
        WrongBookEntry(record = record, question = question, bank = bank)
    }
}

@Composable
fun WrongBookView(
    container: AppContainer,
    onStartStudy: (bankId: Long, mode: StudyMode, filterJson: String) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val scope = rememberCoroutineScope()
    val banks by container.bankRepo.observeBanks().collectAsState(initial = emptyList())
    val wrongRecords by container.studyRepo.observeWrongBook().collectAsState(initial = emptyList())
    val masteredRecords by container.studyRepo.observeMasteredWrong().collectAsState(initial = emptyList())
    val favorites by container.studyRepo.observeFavorites().collectAsState(initial = emptyList())
    val kills by container.studyRepo.observeKills().collectAsState(initial = emptyList())

    val favoriteIds = remember(favorites) { favorites.map { it.questionId }.toSet() }
    val killedIds = remember(kills) { kills.map { it.questionId }.toSet() }
    val allRecords = remember(wrongRecords, masteredRecords) {
        (wrongRecords + masteredRecords).distinctBy { it.questionId }
    }
    val questionIds = remember(allRecords) { allRecords.map { it.questionId }.distinct() }
    var questionsById by remember { mutableStateOf<Map<Long, Question>>(emptyMap()) }
    var tab by remember { mutableStateOf(WrongBookTab.ALL) }
    var toast by remember { mutableStateOf<String?>(null) }

    val activeBanks = remember(banks) {
        val archivedIds = banks.asSequence().filter { it.archived }.map { it.id }.toSet()
        banks.filter { !it.archived && (it.groupId == null || it.groupId !in archivedIds) }
    }

    LaunchedEffect(questionIds) {
        questionsById = if (questionIds.isEmpty()) {
            emptyMap()
        } else {
            runCatching { container.bankRepo.getQuestionsByIds(questionIds).associateBy { it.id } }
                .getOrDefault(emptyMap())
        }
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            delay(2_800)
            toast = null
        }
    }

    val allEntries = remember(allRecords, questionsById, banks) {
        filterWrongEntries(allRecords, questionsById, banks, WrongBookTab.ALL)
    }
    val visibleEntries = remember(allEntries, tab) {
        when (tab) {
            WrongBookTab.ALL -> allEntries
            WrongBookTab.WRONG -> allEntries.filter { !it.record.mastered }
            WrongBookTab.MASTERED -> allEntries.filter { it.record.mastered }
            WrongBookTab.FLAGGED -> allEntries.filter { it.record.flagged }
        }
    }
    val wrongPool = allEntries.filter { !it.record.mastered }
    val flaggedPool = allEntries.filter { it.record.flagged }

    fun toggleMastered(entry: WrongBookEntry) {
        scope.launch {
            runCatching { container.studyRepo.toggleMastered(entry.question.id) }
                .onFailure { toast = it.message ?: "操作失败" }
        }
    }

    fun toggleFlag(entry: WrongBookEntry) {
        scope.launch {
            runCatching { container.studyRepo.toggleFlag(entry.question.id) }
                .onFailure { toast = it.message ?: "操作失败" }
        }
    }

    fun toggleFavorite(entry: WrongBookEntry) {
        scope.launch {
            runCatching { container.studyRepo.toggleFavorite(entry.question) }
                .onFailure { toast = it.message ?: "操作失败" }
        }
    }

    fun toggleKill(entry: WrongBookEntry) {
        scope.launch {
            runCatching { container.studyRepo.toggleKill(entry.question) }
                .onFailure { toast = it.message ?: "操作失败" }
        }
    }

    fun removeWrong(entry: WrongBookEntry) {
        scope.launch {
            runCatching { container.studyRepo.removeWrong(entry.question.id) }
                .onFailure { toast = it.message ?: "删除失败" }
        }
    }

    fun startRebrush(entries: List<WrongBookEntry>) {
        if (entries.isEmpty()) return
        val ids = entries.map { it.question.id }.distinct()
        val filterJson = StudyFilter(questionIds = ids, freshAnswer = true).fingerprint()
        val singleBankId = entries.map { it.bank.id }.distinct().singleOrNull() ?: 0L
        onStartStudy(singleBankId, StudyMode.SEQUENTIAL, filterJson)
    }

    fun exportPdf() {
        val items = visibleEntries.map { it.question }.distinctBy { it.id }
        if (items.isEmpty()) return
        scope.launch {
            try {
                val target = DesktopFileDialogs.pickSaveFile(
                    title = "导出错题 PDF",
                    suggestedFileName = "错题本-${tab.label}-${LocalDate.now()}.pdf",
                    extensions = listOf("pdf")
                ) ?: return@launch
                val bytes = withContext(Dispatchers.Default) {
                    container.pdfExporter.exportWrongBookPdf("错题本 · ${tab.label}", items)
                }
                withContext(Dispatchers.IO) {
                    target.parentFile?.mkdirs()
                    target.writeBytes(bytes)
                }
                toast = "已导出 ${items.size} 题：${target.name}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                toast = "导出失败：${e.message ?: "未知错误"}"
            }
        }
    }

    fun countOf(target: WrongBookTab): Int = when (target) {
        WrongBookTab.ALL -> allEntries.size
        WrongBookTab.WRONG -> wrongPool.size
        WrongBookTab.MASTERED -> allEntries.count { it.record.mastered }
        WrongBookTab.FLAGGED -> flaggedPool.size
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            CompactTopBar(
                title = "错题本",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                TextButton(
                    onClick = { startRebrush(wrongPool) },
                    enabled = wrongPool.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("复刷错题", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = { startRebrush(flaggedPool) },
                    enabled = flaggedPool.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Filled.Flag, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("复刷重点", style = MaterialTheme.typography.labelMedium)
                }
                GlassIconButton(
                    icon = Icons.Filled.PictureAsPdf,
                    contentDescription = "导出错题 PDF",
                    onClick = { exportPdf() },
                    tint = if (visibleEntries.isEmpty()) extra.inkFaint else extra.terracotta
                )
            }

            PaperCard(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    WrongBookTab.entries.forEach { target ->
                        val selected = tab == target
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else Color.Transparent
                                )
                                .clickable { tab = target }
                                .padding(horizontal = 8.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                target.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                countOf(target).toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) extra.terracotta else extra.inkFaint
                            )
                        }
                    }
                }
            }

            if (visibleEntries.isEmpty()) {
                Box(
                    Modifier.fillMaxSize().padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    PaperCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Filled.Flag,
                                contentDescription = null,
                                tint = extra.terracotta.copy(alpha = 0.75f),
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                when (tab) {
                                    WrongBookTab.ALL -> "还没有错题记录"
                                    WrongBookTab.WRONG -> "未掌握错题已经清空"
                                    WrongBookTab.MASTERED -> "还没有标记为已掌握的错题"
                                    WrongBookTab.FLAGGED -> "还没有重点标记的错题"
                                },
                                style = serifTitle(18.sp, FontWeight.Medium)
                            )
                            Text(
                                "在刷题页做错的题会自动进入错题本，逐题操作后可在这里按题库复刷。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                val grouped = visibleEntries.groupBy { it.bank.id }
                val orderedGroups = activeBanks.mapNotNull { bank ->
                    grouped[bank.id]?.takeIf { it.isNotEmpty() }?.let { bank to it }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    orderedGroups.forEach { (bank, entries) ->
                        item(key = "bank-${bank.id}") {
                            SectionLabel(
                                text = bank.name,
                                trailing = "${entries.size} 题",
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        items(entries, key = { it.question.id }) { entry ->
                            WrongBookItemCard(
                                entry = entry,
                                favorite = entry.question.id in favoriteIds,
                                killed = entry.question.id in killedIds,
                                onToggleFlag = { toggleFlag(entry) },
                                onToggleMastered = { toggleMastered(entry) },
                                onToggleFavorite = { toggleFavorite(entry) },
                                onToggleKill = { toggleKill(entry) },
                                onDelete = { removeWrong(entry) }
                            )
                        }
                    }
                }
            }
        }

        toast?.let { message ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(22.dp)
            ) {
                PaperCard(
                    shape = RoundedCornerShape(14.dp),
                    container = MaterialTheme.colorScheme.inverseSurface,
                    borderColor = Color.Transparent,
                    elevation = 8.dp
                ) {
                    Text(
                        message,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.inverseOnSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun WrongBookItemCard(
    entry: WrongBookEntry,
    favorite: Boolean,
    killed: Boolean,
    onToggleFlag: () -> Unit,
    onToggleMastered: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleKill: () -> Unit,
    onDelete: () -> Unit
) {
    val extra = shuaColors
    val question = entry.question
    val record = entry.record
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        borderColor = if (record.flagged) extra.amber.copy(alpha = 0.62f) else extra.creamLine
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SemanticChip(typeLabel(question.type), ChipTone.Brand)
                Text(
                    question.chapter?.takeIf { it.isNotBlank() } ?: "未分章",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (record.flagged) SemanticChip("重点", ChipTone.Amber)
                if (record.mastered) SemanticChip("已掌握", ChipTone.Sage)
                if (killed) SemanticChip("已斩", ChipTone.Verdant)
            }

            Latex.LatexText(
                text = question.stem,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3
            )

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WrongItemAction(
                    label = "重点",
                    icon = Icons.Filled.Flag,
                    active = record.flagged,
                    activeColor = extra.amber,
                    onClick = onToggleFlag
                )
                WrongItemAction(
                    label = "已掌握",
                    icon = Icons.Filled.CheckCircle,
                    active = record.mastered,
                    activeColor = extra.verdant,
                    onClick = onToggleMastered
                )
                WrongItemAction(
                    label = "收藏",
                    icon = Icons.Filled.Star,
                    active = favorite,
                    activeColor = extra.amber,
                    onClick = onToggleFavorite
                )
                WrongItemAction(
                    label = "斩题",
                    icon = Icons.Filled.ContentCut,
                    active = killed,
                    activeColor = extra.sage,
                    onClick = onToggleKill
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "错 ${record.wrongCount} 次",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
                WrongItemAction(
                    label = "删除错题",
                    icon = Icons.Filled.DeleteOutline,
                    active = false,
                    activeColor = extra.terracotta,
                    onClick = onDelete
                )
            }
        }
    }
}

@Composable
private fun WrongItemAction(
    label: String,
    icon: ImageVector,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(9.dp)
    val tint = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (active) activeColor.copy(alpha = 0.13f) else Color.Transparent)
            .border(1.dp, if (active) activeColor.copy(alpha = 0.42f) else extra.creamLine, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = tint)
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1)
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
