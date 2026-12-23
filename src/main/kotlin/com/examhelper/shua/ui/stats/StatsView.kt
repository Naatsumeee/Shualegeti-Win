package com.examhelper.shua.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.AttemptRecord
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.model.StudyFilter
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.CompactTopBar
import com.examhelper.shua.ui.theme.FrostedGlassPanel
import com.examhelper.shua.ui.theme.Latex
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.SectionLabel
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import kotlin.math.roundToLong

data class HeatmapCell(
    val dayKey: String,
    val count: Int,
    val level: Int,
    val weekIndex: Int,
    val dayIndex: Int,
    val isFuture: Boolean
)

/** 生成周一为第一行、最后一列为当前周的 N 周热力图网格（含当前周尚未到来的日期占位）。 */
fun buildHeatmapCells(
    heat: Map<String, Int>,
    weeks: Int,
    today: LocalDate = LocalDate.now()
): List<HeatmapCell> {
    val normalizedWeeks = weeks.coerceIn(1, 53)
    val thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val startMonday = thisMonday.minusWeeks((normalizedWeeks - 1).toLong())
    return buildList(normalizedWeeks * 7) {
        for (column in 0 until normalizedWeeks) {
            for (row in 0..6) {
                val date = startMonday.plusDays(column * 7L + row)
                val future = date.isAfter(today)
                val count = if (future) 0 else (heat[date.toString()] ?: 0).coerceAtLeast(0)
                add(
                    HeatmapCell(
                        dayKey = date.toString(),
                        count = count,
                        level = heatLevel(count),
                        weekIndex = column,
                        dayIndex = row,
                        isFuture = future
                    )
                )
            }
        }
    }
}

private fun heatLevel(count: Int): Int = when {
    count <= 0 -> 0
    count < 10 -> 1
    count < 40 -> 2
    else -> 3
}

private data class BankBreakdown(
    val bankId: Long,
    val name: String,
    val total: Int,
    val correct: Int
) {
    val accuracy: Int get() = if (total <= 0) 0 else (correct * 100.0 / total).roundToLong().toInt()
}

private fun statsDayKey(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().toString()

private fun statsDayRange(dayKey: String): Pair<Long, Long> {
    val date = runCatching { LocalDate.parse(dayKey) }.getOrElse { LocalDate.now() }
    val zone = ZoneId.systemDefault()
    val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
    val end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return start to end
}

private fun formatFocusMinutes(ms: Long): String {
    if (ms <= 0L) return "0"
    return ((ms + 30_000L) / 60_000L).coerceAtLeast(1L).toString()
}

private val HEAT_RANGES = listOf(8 to "8 周", 16 to "16 周", 32 to "32 周")

@Composable
fun StatsView(
    container: AppContainer,
    onStartStudy: (bankId: Long, mode: StudyMode, filterJson: String) -> Unit = { _, _, _ -> },
    onOpenQuestion: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val recordDao = remember(container) { container.db.recordDao() }
    val today = remember { LocalDate.now() }
    val todayKey = remember(today) { today.toString() }
    val todayStart = remember(today) { statsDayRange(todayKey).first }
    val heatSince = remember { System.currentTimeMillis() - 240L * 24 * 3600 * 1000 }

    val todayCount by recordDao.observeAttemptCountSince(todayStart).collectAsState(initial = 0)
    val todayKnown by recordDao.observeKnownAttemptCountSince(todayStart).collectAsState(initial = 0)
    val todayCorrect by recordDao.observeCorrectCountSince(todayStart).collectAsState(initial = 0)
    val totalCount by recordDao.observeTotalAttempts().collectAsState(initial = 0)
    val totalDurationMs by recordDao.observeTotalDurationMs().collectAsState(initial = 0L)
    val bankStats by recordDao.observeBankStats().collectAsState(initial = emptyList())
    val timestamps by recordDao.observeTimestampsSince(heatSince).collectAsState(initial = emptyList())
    val banks by container.bankRepo.observeBanks().collectAsState(initial = emptyList())

    var weeks by remember { mutableIntStateOf(8) }
    var selectedDay by remember { mutableStateOf(todayKey) }
    var hoveredCell by remember { mutableStateOf<HeatmapCell?>(null) }

    val heat = remember(timestamps) {
        timestamps.groupingBy(::statsDayKey).eachCount()
    }
    val cells = remember(heat, weeks, today) { buildHeatmapCells(heat, weeks, today) }
    val dayRange = remember(selectedDay) { statsDayRange(selectedDay) }
    val attemptsFlow = remember(selectedDay) {
        recordDao.observeAttemptsInRange(dayRange.first, dayRange.second)
    }
    val dayAttempts by attemptsFlow.collectAsState(initial = emptyList())
    val dayKnown = remember(dayAttempts) { dayAttempts.count { it.correctKnown } }
    val dayCorrect = remember(dayAttempts) { dayAttempts.count { it.correctKnown && it.correct } }
    val dayWrongIds = remember(dayAttempts) {
        dayAttempts.asSequence()
            .filter { it.correctKnown && !it.correct }
            .map { it.questionId }
            .distinct()
            .toList()
    }
    var dayWrongQuestions by remember { mutableStateOf<List<Question>>(emptyList()) }
    LaunchedEffect(dayWrongIds) {
        dayWrongQuestions = if (dayWrongIds.isEmpty()) {
            emptyList()
        } else {
            runCatching { container.bankRepo.getQuestionsByIds(dayWrongIds) }.getOrDefault(emptyList())
        }
    }

    val activeBanks = remember(banks) {
        val archivedIds = banks.asSequence().filter { it.archived }.map { it.id }.toSet()
        banks.filter { !it.archived && (it.groupId == null || it.groupId !in archivedIds) }
    }
    val activeBankById = remember(activeBanks) { activeBanks.associateBy { it.id } }
    val breakdowns = remember(bankStats, activeBankById) {
        bankStats.mapNotNull { row ->
            val bank = activeBankById[row.bankId] ?: return@mapNotNull null
            BankBreakdown(bankId = bank.id, name = bank.name, total = row.cnt, correct = row.ok)
        }.sortedWith(compareByDescending<BankBreakdown> { it.total }.thenBy { it.name })
    }

    fun rebrushDay() {
        if (dayWrongIds.isEmpty()) return
        val filterJson = StudyFilter(questionIds = dayWrongIds, freshAnswer = true).fingerprint()
        onStartStudy(0L, StudyMode.SEQUENTIAL, filterJson)
    }

    Column(modifier.fillMaxSize()) {
        CompactTopBar(
            title = "学习统计",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "metrics") {
                MetricGrid(
                    todayCount = todayCount,
                    todayAccuracy = if (todayKnown <= 0) null else todayCorrect * 100 / todayKnown,
                    totalCount = totalCount,
                    totalMinutes = formatFocusMinutes(totalDurationMs)
                )
            }

            item(key = "heat-title") {
                SectionLabel(
                    text = "学习热力图",
                    trailing = "近 $weeks 周 · ${heat.values.count { it > 0 }} 天有作答"
                )
            }
            item(key = "heatmap") {
                HeatmapCard(
                    cells = cells,
                    weeks = weeks,
                    selectedDay = selectedDay,
                    hoveredCell = hoveredCell,
                    onWeeksChange = {
                        weeks = it
                        hoveredCell = null
                    },
                    onSelectDay = { selectedDay = it },
                    onHover = { hoveredCell = it },
                    onHoverEnd = { cell ->
                        if (hoveredCell?.dayKey == cell.dayKey) hoveredCell = null
                    }
                )
            }

            item(key = "daily") {
                DailySummaryCard(
                    dayKey = selectedDay,
                    isToday = selectedDay == todayKey,
                    attempts = dayAttempts,
                    known = dayKnown,
                    correct = dayCorrect,
                    wrongQuestions = dayWrongQuestions,
                    bankNameOf = { id -> activeBankById[id]?.name ?: "已删除题库" },
                    onRebrush = ::rebrushDay,
                    onOpenQuestion = onOpenQuestion
                )
            }

            item(key = "bank-title") {
                SectionLabel(text = "各题库正确率", trailing = "${breakdowns.size} 个活动题库")
            }
            item(key = "bank-list") {
                if (breakdowns.isEmpty()) {
                    PaperCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                        Text(
                            "还没有刷题记录，完成一组练习后这里会展示各题库正确率。",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    PaperCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp)) {
                            breakdowns.forEachIndexed { index, row ->
                                BankBreakdownRow(row)
                                if (index != breakdowns.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 10.dp),
                                        color = extra.creamLine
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

@Composable
private fun MetricGrid(
    todayCount: Int,
    todayAccuracy: Int?,
    totalCount: Int,
    totalMinutes: String
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 720.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard("今日作答", todayCount.toString(), "题", Modifier.weight(1f))
                    MetricCard("今日正确率", todayAccuracy?.toString() ?: "—", if (todayAccuracy != null) "%" else "", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard("累计刷题", totalCount.toString(), "题", Modifier.weight(1f))
                    MetricCard("累计专注时长", totalMinutes, "分钟", Modifier.weight(1f), accent = true)
                }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("今日作答", todayCount.toString(), "题", Modifier.weight(1f))
                MetricCard("今日正确率", todayAccuracy?.toString() ?: "—", if (todayAccuracy != null) "%" else "", Modifier.weight(1f))
                MetricCard("累计刷题", totalCount.toString(), "题", Modifier.weight(1f))
                MetricCard("累计专注时长", totalMinutes, "分钟", Modifier.weight(1f), accent = true)
            }
        }
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false
) {
    val extra = shuaColors
    FrostedGlassPanel(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        elevation = 8.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    value,
                    style = serifTitle(30.sp, FontWeight.Medium),
                    color = if (accent) extra.terracotta else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                if (unit.isNotBlank()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        unit,
                        modifier = Modifier.padding(bottom = 5.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (accent) extra.terracotta else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun HeatmapCard(
    cells: List<HeatmapCell>,
    weeks: Int,
    selectedDay: String,
    hoveredCell: HeatmapCell?,
    onWeeksChange: (Int) -> Unit,
    onSelectDay: (String) -> Unit,
    onHover: (HeatmapCell) -> Unit,
    onHoverEnd: (HeatmapCell) -> Unit
) {
    val extra = shuaColors
    val primary = extra.terracotta
    val emptyColor = MaterialTheme.colorScheme.surfaceVariant
    val colors = listOf(emptyColor, primary.copy(alpha = 0.30f), primary.copy(alpha = 0.62f), primary)
    val cellsByWeek = remember(cells) { cells.groupBy { it.weekIndex } }

    PaperCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HEAT_RANGES.forEach { (rangeWeeks, label) ->
                    val selected = weeks == rangeWeeks
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (selected) primary.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { onWeeksChange(rangeWeeks) }
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) primary else MaterialTheme.colorScheme.outline
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                val hover = hoveredCell
                if (hover != null) {
                    PaperCard(
                        shape = RoundedCornerShape(9.dp),
                        container = extra.amberSoft,
                        borderColor = extra.amber.copy(alpha = 0.38f),
                        elevation = 0.dp
                    ) {
                        Text(
                            "${hover.dayKey} · ${hover.count} 题",
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.amber
                        )
                    }
                } else {
                    Text(
                        "悬停预览 · 点击查看当日错题",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val gap = 3.dp
                val labelWidth = 18.dp
                val maxCell = when (weeks) {
                    8 -> 24.dp
                    16 -> 18.dp
                    else -> 14.dp
                }
                val usable = (maxWidth - labelWidth - 8.dp).coerceAtLeast(80.dp)
                val fitted = (usable - gap * (weeks - 1)) / weeks
                val cellSize = fitted.coerceIn(9.dp, maxCell)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier.width(labelWidth),
                        verticalArrangement = Arrangement.spacedBy(gap)
                    ) {
                        listOf("一", "", "三", "", "五", "", "日").forEach { label ->
                            Box(Modifier.height(cellSize), contentAlignment = Alignment.CenterStart) {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    fontSize = 9.sp
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (column in 0 until weeks) {
                            val weekCells = cellsByWeek[column].orEmpty()
                            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                                for (row in 0..6) {
                                    val cell = weekCells.firstOrNull { it.dayIndex == row }
                                    if (cell == null) {
                                        Spacer(Modifier.size(cellSize))
                                    } else {
                                        HeatCell(
                                            cell = cell,
                                            size = cellSize,
                                            colors = colors,
                                            selected = cell.dayKey == selectedDay,
                                            onClick = { if (!cell.isFuture) onSelectDay(cell.dayKey) },
                                            onHover = onHover,
                                            onHoverEnd = onHoverEnd
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    "每日作答量",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.weight(1f)
                )
                Text("少", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                colors.forEach { color ->
                    Box(
                        Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(color)
                    )
                }
                Text("多", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
private fun HeatCell(
    cell: HeatmapCell,
    size: Dp,
    colors: List<Color>,
    selected: Boolean,
    onClick: () -> Unit,
    onHover: (HeatmapCell) -> Unit,
    onHoverEnd: (HeatmapCell) -> Unit
) {
    val extra = shuaColors
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(4.dp)
    LaunchedEffect(hovered) {
        if (hovered) onHover(cell) else onHoverEnd(cell)
    }
    DisposableEffect(Unit) {
        onDispose { onHoverEnd(cell) }
    }
    Box(
        modifier = Modifier
            .size(size)
            .alpha(if (cell.isFuture) 0.36f else 1f)
            .clip(shape)
            .background(colors[cell.level.coerceIn(0, colors.lastIndex)])
            .then(
                if (selected) Modifier.border(1.5.dp, extra.terracottaDeep, shape)
                else if (hovered) Modifier.border(1.dp, extra.terracotta.copy(alpha = 0.62f), shape)
                else Modifier
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
    )
}

@Composable
private fun DailySummaryCard(
    dayKey: String,
    isToday: Boolean,
    attempts: List<AttemptRecord>,
    known: Int,
    correct: Int,
    wrongQuestions: List<Question>,
    bankNameOf: (Long) -> String,
    onRebrush: () -> Unit,
    onOpenQuestion: (Long) -> Unit
) {
    val extra = shuaColors
    val accuracy = if (known <= 0) null else (correct * 100.0 / known).roundToLong().toInt()
    PaperCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(dayKey, style = serifTitle(17.sp, FontWeight.Medium))
                        if (isToday) SemanticChip("今日", ChipTone.Brand)
                    }
                    Text(
                        buildString {
                            append("作答 ${attempts.size} 题")
                            if (known > 0) append(" · 正确 $correct / $known · $accuracy%")
                            if (wrongQuestions.isNotEmpty()) append(" · 错题 ${wrongQuestions.size} 道")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = onRebrush,
                    enabled = wrongQuestions.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = extra.terracotta)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("复刷当日错题", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (wrongQuestions.isEmpty()) {
                Text(
                    if (attempts.isEmpty()) "这一天没有作答记录" else "这一天没有新增错题",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    wrongQuestions.forEach { question ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f))
                                .clickable { onOpenQuestion(question.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SemanticChip(typeLabel(question.type), ChipTone.Brand)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Latex.LatexText(
                                    text = question.stem,
                                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2
                                )
                                Text(
                                    bankNameOf(question.bankId),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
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
private fun BankBreakdownRow(row: BankBreakdown) {
    val extra = shuaColors
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                row.name,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${row.correct}/${row.total}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "${row.accuracy}%",
                style = serifTitle(16.sp, FontWeight.Medium),
                color = extra.terracotta
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(
                Modifier
                    .fillMaxWidth((row.accuracy.coerceIn(0, 100)) / 100f)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(extra.terracotta)
            )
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
