package com.examhelper.shua.ui.exam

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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.model.JudgeOptions
import com.examhelper.shua.data.model.QuestionChoices
import com.examhelper.shua.data.model.QuestionOption
import com.examhelper.shua.data.repo.StudyRepository
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.CompactTopBar
import com.examhelper.shua.ui.theme.FrostedDialog
import com.examhelper.shua.ui.theme.FrostedGlassPanel
import com.examhelper.shua.ui.theme.Latex
import com.examhelper.shua.ui.theme.Markdown
import com.examhelper.shua.ui.theme.MonoText
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.QuestionNumberBadge
import com.examhelper.shua.ui.theme.SectionLabel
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
import java.util.UUID
import kotlin.math.roundToLong

data class ExamChapterStat(val chapter: String, val total: Int, val correct: Int) {
    val accuracy: Int get() = if (total <= 0) 0 else (correct * 100.0 / total).roundToLong().toInt()
}

data class ExamGrade(
    val total: Int,
    val answered: Int,
    val correct: Int,
    val accuracyPercent: Int,
    val chapterStats: List<ExamChapterStat>,
    val wrongQuestions: List<Question>,
    val userAnswers: Map<Long, String>,
    val correctById: Map<Long, Boolean>
)

/**
 * 纯判分：未作答视为答错（不计入 answered）；章节按「未分章」兜底，
 * 统计按题量降序、章节名升序排列。userAnswers 保持题目原始顺序。
 */
fun gradeExam(questions: List<Question>, answers: Map<Long, String>): ExamGrade {
    val userAnswers = LinkedHashMap<Long, String>(questions.size)
    val correctById = LinkedHashMap<Long, Boolean>(questions.size)
    val wrong = ArrayList<Question>()
    val chapterTotals = LinkedHashMap<String, IntArray>()
    var answered = 0
    var correctCount = 0

    for (question in questions) {
        val raw = answers[question.id]?.trim().orEmpty()
        userAnswers[question.id] = raw
        if (raw.isNotEmpty()) answered += 1
        val correct = raw.isNotEmpty() && StudyRepository.judgeAnswer(question, raw)
        correctById[question.id] = correct
        if (correct) correctCount += 1 else wrong += question
        val chapter = question.chapter?.trim()?.takeIf { it.isNotEmpty() } ?: "未分章"
        val bucket = chapterTotals.getOrPut(chapter) { IntArray(2) }
        bucket[0] += 1
        if (correct) bucket[1] += 1
    }

    val total = questions.size
    val accuracy = if (total == 0) 0 else (correctCount * 100.0 / total).roundToLong().toInt()
    val stats = chapterTotals.map { (chapter, counts) -> ExamChapterStat(chapter, counts[0], counts[1]) }
        .sortedWith(compareByDescending<ExamChapterStat> { it.total }.thenBy { it.chapter })
    return ExamGrade(
        total = total,
        answered = answered,
        correct = correctCount,
        accuracyPercent = accuracy,
        chapterStats = stats,
        wrongQuestions = wrong,
        userAnswers = userAnswers,
        correctById = correctById
    )
}

/** 倒计时/用时展示：不足 1 小时用 mm:ss，超过则用 h:mm:ss。 */
fun formatExamTime(totalSeconds: Long): String {
    val sec = totalSeconds.coerceAtLeast(0L)
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private enum class ExamPhase { SETUP, RUNNING, REPORT }

private fun examTypeLabel(type: QuestionType): String = when (type) {
    QuestionType.SINGLE -> "单选"
    QuestionType.MULTIPLE -> "多选"
    QuestionType.JUDGE -> "判断"
    QuestionType.FILL -> "填空"
    QuestionType.SHORT_ANSWER -> "简答"
    QuestionType.TERM -> "名词解释"
}

private fun String.chipText(max: Int): String = if (length <= max) this else take(max) + "…"

@Composable
fun ExamView(
    container: AppContainer,
    onOpenQuestion: (bankId: Long, questionId: Long) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val banks by container.bankRepo.observeBanks().collectAsState(initial = emptyList())
    val activeBanks = remember(banks) {
        val archivedIds = banks.asSequence().filter { it.archived }.map { it.id }.toSet()
        banks.filter { !it.archived && !it.isGroup && (it.groupId == null || it.groupId !in archivedIds) }
            .sortedWith(compareByDescending<QuestionBank> { it.pinned }.thenBy { it.sortOrder }.thenBy { it.name })
    }

    var phase by remember { mutableStateOf(ExamPhase.SETUP) }
    var selectedBankId by remember { mutableStateOf<Long?>(null) }
    var bankPool by remember { mutableStateOf<List<Question>>(emptyList()) }
    var chapters by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingPool by remember { mutableStateOf(false) }
    var selectedChapters by remember { mutableStateOf<Set<String>>(emptySet()) }
    var countText by remember { mutableStateOf("20") }
    var minutesText by remember { mutableStateOf("30") }

    var examQuestions by remember { mutableStateOf<List<Question>>(emptyList()) }
    var currentIndex by remember { mutableStateOf(0) }
    val selectedOptions = remember { mutableStateMapOf<Long, Set<String>>() }
    val textInputs = remember { mutableStateMapOf<Long, String>() }
    val durations = remember { mutableStateMapOf<Long, Long>() }
    var runId by remember { mutableStateOf("") }
    var startedAt by remember { mutableStateOf(0L) }
    var shownAt by remember { mutableStateOf(0L) }
    var elapsedSec by remember { mutableStateOf(0L) }
    var timeLimitSec by remember { mutableStateOf(0L) }
    var remainingSec by remember { mutableStateOf(0L) }
    var submitRequested by remember { mutableStateOf(false) }
    var showSubmitConfirm by remember { mutableStateOf(false) }
    var showExitConfirm by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var gradeResult by remember { mutableStateOf<ExamGrade?>(null) }
    var totalElapsedSec by remember { mutableStateOf(0L) }

    LaunchedEffect(activeBanks, selectedBankId) {
        if (selectedBankId == null || activeBanks.none { it.id == selectedBankId }) {
            selectedBankId = activeBanks.firstOrNull()?.id
        }
    }

    LaunchedEffect(selectedBankId) {
        val bankId = selectedBankId
        selectedChapters = emptySet()
        if (bankId == null) {
            bankPool = emptyList()
            chapters = emptyList()
            loadingPool = false
            return@LaunchedEffect
        }
        loadingPool = true
        val loaded = try {
            withContext(Dispatchers.IO) { container.studyRepo.filteredQuestions(bankId, null) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        bankPool = loaded
        chapters = loaded.mapNotNull { q -> q.chapter?.trim()?.takeIf { it.isNotEmpty() } }.distinct()
        countText = minOf(20, loaded.size).coerceAtLeast(1).toString()
        loadingPool = false
    }

    val selectedBank = remember(activeBanks, selectedBankId) { activeBanks.firstOrNull { it.id == selectedBankId } }
    val filteredPool = remember(bankPool, selectedChapters) {
        if (selectedChapters.isEmpty()) {
            bankPool
        } else {
            bankPool.filter { q -> q.chapter?.trim().orEmpty() in selectedChapters }
        }
    }
    val answeredIds: Set<Long> = remember(examQuestions, selectedOptions.toMap(), textInputs.toMap()) {
        examQuestions.asSequence().filter { q ->
            when (q.type) {
                QuestionType.SINGLE, QuestionType.MULTIPLE, QuestionType.JUDGE ->
                    selectedOptions[q.id].orEmpty().isNotEmpty()
                else -> textInputs[q.id]?.isNotBlank() == true
            }
        }.map { it.id }.toSet()
    }

    fun answerFor(q: Question): String = when (q.type) {
        QuestionType.SINGLE, QuestionType.MULTIPLE, QuestionType.JUDGE ->
            selectedOptions[q.id]?.sorted()?.joinToString("").orEmpty()
        else -> textInputs[q.id]?.trim().orEmpty()
    }

    fun leaveCurrent() {
        val q = examQuestions.getOrNull(currentIndex) ?: return
        val now = System.currentTimeMillis()
        if (shownAt > 0L) {
            durations[q.id] = (durations[q.id] ?: 0L) + (now - shownAt).coerceAtLeast(0L)
        }
        shownAt = now
    }

    fun goTo(index: Int) {
        if (index !in examQuestions.indices || index == currentIndex) return
        leaveCurrent()
        currentIndex = index
    }

    fun startExam() {
        val pool = filteredPool
        if (pool.isEmpty()) return
        val requested = countText.toIntOrNull() ?: pool.size
        val picked = pool.shuffled().take(requested.coerceIn(1, pool.size))
        runId = UUID.randomUUID().toString()
        examQuestions = picked
        currentIndex = 0
        selectedOptions.clear()
        textInputs.clear()
        durations.clear()
        val now = System.currentTimeMillis()
        startedAt = now
        shownAt = now
        elapsedSec = 0L
        timeLimitSec = (minutesText.toIntOrNull() ?: 0).coerceIn(0, 600) * 60L
        remainingSec = timeLimitSec
        totalElapsedSec = 0L
        gradeResult = null
        submitRequested = false
        showSubmitConfirm = false
        showExitConfirm = false
        submitting = false
        phase = ExamPhase.RUNNING
    }

    fun resetToSetup() {
        showExitConfirm = false
        showSubmitConfirm = false
        phase = ExamPhase.SETUP
    }

    fun submitExam() {
        if (phase != ExamPhase.RUNNING || submitting) return
        submitting = true
        showSubmitConfirm = false
        leaveCurrent()
        val snapshot = examQuestions
        val answers = snapshot.associate { it.id to answerFor(it) }
        val snapshotDurations = durations.toMap()
        val snapshotRunId = runId
        val snapshotElapsed = ((System.currentTimeMillis() - startedAt) / 1000L).coerceAtLeast(0L)
        scope.launch {
            val grade = gradeExam(snapshot, answers)
            try {
                withContext(Dispatchers.IO) {
                    snapshot.forEach { q ->
                        container.studyRepo.submitAnswer(
                            question = q,
                            mode = StudyMode.EXAM,
                            userAnswer = answers[q.id].orEmpty(),
                            correct = grade.correctById[q.id] == true,
                            runId = snapshotRunId,
                            durationMs = snapshotDurations[q.id]
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 入库失败不阻断报告展示
            }
            gradeResult = grade
            totalElapsedSec = snapshotElapsed
            submitting = false
            phase = ExamPhase.REPORT
        }
    }

    LaunchedEffect(phase, runId) {
        if (phase != ExamPhase.RUNNING) return@LaunchedEffect
        val start = startedAt
        while (phase == ExamPhase.RUNNING) {
            delay(200)
            val now = System.currentTimeMillis()
            elapsedSec = ((now - start) / 1000L).coerceAtLeast(0L)
            if (timeLimitSec > 0L) {
                val leftMs = start + timeLimitSec * 1000L - now
                remainingSec = ((leftMs + 999L) / 1000L).coerceAtLeast(0L)
                if (leftMs <= 0L) {
                    submitRequested = true
                    break
                }
            }
        }
    }

    LaunchedEffect(submitRequested) {
        if (submitRequested && phase == ExamPhase.RUNNING) {
            submitRequested = false
            submitExam()
        }
    }

    fun toggleOption(question: Question, key: String) {
        when (question.type) {
            QuestionType.SINGLE, QuestionType.JUDGE -> selectedOptions[question.id] = setOf(key)
            QuestionType.MULTIPLE -> {
                val current = selectedOptions[question.id].orEmpty()
                selectedOptions[question.id] = if (key in current) current - key else current + key
            }
            else -> Unit
        }
    }

    Box(modifier.fillMaxSize()) {
        when (phase) {
            ExamPhase.SETUP -> ExamSetupContent(
                activeBanks = activeBanks,
                selectedBank = selectedBank,
                onSelectBank = { bank ->
                    if (selectedBankId != bank.id) selectedBankId = bank.id
                },
                loadingPool = loadingPool,
                poolSize = bankPool.size,
                chapters = chapters,
                selectedChapters = selectedChapters,
                onToggleChapter = { chapter ->
                    selectedChapters = if (chapter in selectedChapters) selectedChapters - chapter else selectedChapters + chapter
                },
                onClearChapters = { selectedChapters = emptySet() },
                countText = countText,
                onCountTextChange = { countText = it.filter(Char::isDigit).take(4) },
                minutesText = minutesText,
                onMinutesTextChange = { minutesText = it.filter(Char::isDigit).take(3) },
                filteredCount = filteredPool.size,
                onStart = { startExam() }
            )
            ExamPhase.RUNNING -> {
                val question = examQuestions.getOrNull(currentIndex)
                if (question == null) {
                    LaunchedEffect(Unit) { phase = ExamPhase.SETUP }
                } else {
                    ExamRunningContent(
                        bankName = selectedBank?.name.orEmpty(),
                        questions = examQuestions,
                        index = currentIndex,
                        question = question,
                        selectedOptions = selectedOptions[question.id].orEmpty(),
                        textInput = textInputs[question.id].orEmpty(),
                        onOptionTap = { key -> toggleOption(question, key) },
                        onTextChange = { textInputs[question.id] = it.take(2000) },
                        onNavigate = { goTo(it) },
                        onBack = { showExitConfirm = true },
                        elapsedSec = elapsedSec,
                        remainingSec = remainingSec,
                        timeLimitSec = timeLimitSec,
                        submitting = submitting,
                        onSubmit = { showSubmitConfirm = true },
                        answeredIds = answeredIds
                    )
                }
            }
            ExamPhase.REPORT -> {
                val grade = gradeResult
                if (grade == null) {
                    LaunchedEffect(Unit) { phase = ExamPhase.SETUP }
                } else {
                    ExamReportContent(
                        bankName = selectedBank?.name.orEmpty(),
                        grade = grade,
                        elapsedSec = totalElapsedSec,
                        onRetake = { startExam() },
                        onBackToSetup = { resetToSetup() },
                        onOpenQuestion = onOpenQuestion
                    )
                }
            }
        }
    }

    if (showSubmitConfirm) {
        ExamConfirmDialog(
            title = "确认交卷",
            message = "已作答 ${answeredIds.size} / ${examQuestions.size} 题，未作答 ${examQuestions.size - answeredIds.size} 题。交卷后不可修改。",
            confirmText = "确认交卷",
            dismissText = "再检查一下",
            onConfirm = { submitExam() },
            onDismiss = { showSubmitConfirm = false }
        )
    }
    if (showExitConfirm) {
        ExamConfirmDialog(
            title = "退出测试",
            message = "退出后本次作答不会保存，确定退出吗？",
            confirmText = "退出测试",
            dismissText = "继续答题",
            onConfirm = { resetToSetup() },
            onDismiss = { showExitConfirm = false }
        )
    }
}

@Composable
private fun ExamSetupContent(
    activeBanks: List<QuestionBank>,
    selectedBank: QuestionBank?,
    onSelectBank: (QuestionBank) -> Unit,
    loadingPool: Boolean,
    poolSize: Int,
    chapters: List<String>,
    selectedChapters: Set<String>,
    onToggleChapter: (String) -> Unit,
    onClearChapters: () -> Unit,
    countText: String,
    onCountTextChange: (String) -> Unit,
    minutesText: String,
    onMinutesTextChange: (String) -> Unit,
    filteredCount: Int,
    onStart: () -> Unit
) {
    val extra = shuaColors
    val scroll = rememberScrollState()
    val minutes = (minutesText.toIntOrNull() ?: 0).coerceIn(0, 600)
    val requested = countText.toIntOrNull() ?: filteredCount
    val actualCount = if (filteredCount <= 0) 0 else requested.coerceIn(1, filteredCount)

    Column(Modifier.fillMaxSize()) {
        CompactTopBar(title = "模拟测试", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        if (activeBanks.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                PaperCard(Modifier.widthIn(max = 520.dp).fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                    Column(
                        Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Filled.Apps,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                            tint = extra.terracotta.copy(alpha = 0.78f)
                        )
                        Text(
                            "暂无可用于测试的题库",
                            style = serifTitle(17.sp, FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            "请先在「题库」中导入或创建题库，再回来组卷。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            return@Column
        }
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            PaperCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel("选择题库", trailing = "${activeBanks.size} 个活动题库")
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        activeBanks.forEach { bank ->
                            BankPickChip(
                                bank = bank,
                                selected = bank.id == selectedBank?.id,
                                onClick = { onSelectBank(bank) }
                            )
                        }
                    }
                }
            }
            PaperCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(
                        "筛选章节",
                        trailing = if (loadingPool) "加载中…" else "已选 ${if (selectedChapters.isEmpty()) "全部" else "${selectedChapters.size} 章"} · ${filteredCount} 题"
                    )
                    when {
                        loadingPool -> Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = extra.terracotta)
                            Text(
                                "正在加载题目…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        chapters.isEmpty() -> Text(
                            if (poolSize == 0) "该题库暂无题目" else "该题库题目均未分章，将使用全部题目",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        else -> Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SelectChip(text = "全部章节", selected = selectedChapters.isEmpty(), onClick = onClearChapters)
                            chapters.forEach { chapter ->
                                SelectChip(
                                    text = chapter.chipText(16),
                                    selected = chapter in selectedChapters,
                                    onClick = { onToggleChapter(chapter) }
                                )
                            }
                        }
                    }
                }
            }
            PaperCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionLabel("题量与时限")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "题目数量",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = countText,
                                onValueChange = onCountTextChange,
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                suffix = { Text("题") },
                                shape = RoundedCornerShape(12.dp)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(10, 20, 30, 50).forEach { n ->
                                    SelectChip(
                                        text = "$n",
                                        selected = countText == n.toString() && filteredCount >= n,
                                        onClick = { onCountTextChange(n.coerceAtMost(filteredCount.coerceAtLeast(1)).toString()) }
                                    )
                                }
                                SelectChip(
                                    text = "全部",
                                    selected = filteredCount > 0 && (countText.toIntOrNull() ?: 0) >= filteredCount,
                                    onClick = { onCountTextChange(filteredCount.coerceAtLeast(1).toString()) }
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "时限（分钟）",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = minutesText,
                                onValueChange = onMinutesTextChange,
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                suffix = { Text("分钟") },
                                shape = RoundedCornerShape(12.dp)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(30, 60, 90, 120).forEach { n ->
                                    SelectChip(
                                        text = "$n",
                                        selected = minutes == n,
                                        onClick = { onMinutesTextChange(n.toString()) }
                                    )
                                }
                                SelectChip(
                                    text = "不限时",
                                    selected = minutes == 0,
                                    onClick = { onMinutesTextChange("0") }
                                )
                            }
                        }
                    }
                    Text(
                        "0 分钟表示不限时；倒计时结束将自动交卷。题目将从所选题库与章节中随机抽取。",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.inkFaint
                    )
                }
            }
            PaperCard(
                modifier = Modifier.fillMaxWidth(),
                container = extra.terracottaSoft.copy(alpha = 0.55f),
                borderColor = extra.terracotta.copy(alpha = 0.35f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            if (filteredCount == 0) "当前筛选下没有可用题目"
                            else "将抽取 $actualCount 题 · " + if (minutes == 0) "不限时" else "限时 $minutes 分钟",
                            style = serifTitle(16.sp, FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            "${selectedBank?.name.orEmpty()} · " +
                                if (selectedChapters.isEmpty()) "全部章节" else selectedChapters.joinToString("、").chipText(28),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = onStart,
                        enabled = filteredCount > 0 && !loadingPool,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = extra.terracotta)
                    ) {
                        Icon(Icons.Filled.Timer, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("开始测试")
                    }
                }
            }
        }
    }
}

@Composable
private fun BankPickChip(bank: QuestionBank, selected: Boolean, onClick: () -> Unit) {
    val extra = shuaColors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(14.dp)
    val bg by animateColorAsState(
        if (selected) extra.terracottaSoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        tween(160),
        label = "bankPickBg"
    )
    val border by animateColorAsState(
        if (selected) extra.terracotta else extra.creamLineStrong,
        tween(160),
        label = "bankPickBorder"
    )
    Row(
        modifier = Modifier
            .springInteractive(interaction, hoverScale = 1.02f, pressScale = 0.97f)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (selected) {
            Icon(
                Icons.Filled.CheckCircle,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = extra.terracotta
            )
        }
        Text(
            bank.name.chipText(16),
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) extra.terracotta else MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

@Composable
private fun SelectChip(text: String, selected: Boolean, onClick: () -> Unit) {
    val extra = shuaColors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    val bg by animateColorAsState(
        if (selected) extra.terracottaSoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        tween(150),
        label = "selectChipBg"
    )
    val border by animateColorAsState(
        if (selected) extra.terracotta else extra.creamLineStrong,
        tween(150),
        label = "selectChipBorder"
    )
    Box(
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) extra.terracotta else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun ExamRunningContent(
    bankName: String,
    questions: List<Question>,
    index: Int,
    question: Question,
    selectedOptions: Set<String>,
    textInput: String,
    onOptionTap: (String) -> Unit,
    onTextChange: (String) -> Unit,
    onNavigate: (Int) -> Unit,
    onBack: () -> Unit,
    elapsedSec: Long,
    remainingSec: Long,
    timeLimitSec: Long,
    submitting: Boolean,
    onSubmit: () -> Unit,
    answeredIds: Set<Long>
) {
    val extra = shuaColors
    val scroll = rememberScrollState()
    LaunchedEffect(question.id) { scroll.scrollTo(0) }
    val options = remember(question.id, question.optionsJson, question.sharedOptionsJson, question.answer) {
        JudgeOptions.displayFor(question.type, QuestionChoices.forQuestion(question))
    }
    val choiceQuestion = question.type == QuestionType.SINGLE ||
        question.type == QuestionType.MULTIPLE ||
        question.type == QuestionType.JUDGE
    val currentSelected = if (choiceQuestion) selectedOptions else emptySet()
    val overtime = timeLimitSec > 0L && remainingSec <= 30L

    Column(Modifier.fillMaxSize()) {
        CompactTopBar(
            title = "模拟测试" + if (bankName.isNotBlank()) " · ${bankName.chipText(14)}" else "",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            onBack = onBack
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (overtime) extra.sageSoft else extra.terracottaSoft.copy(alpha = 0.7f))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    Icons.Filled.Timer,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = if (overtime) extra.sage else extra.terracotta
                )
                Text(
                    if (timeLimitSec > 0L) formatExamTime(remainingSec) else formatExamTime(elapsedSec),
                    style = monoStyle(13.sp, FontWeight.SemiBold),
                    color = if (overtime) extra.sage else extra.terracotta
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FrostedGlassPanel(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                shape = RoundedCornerShape(20.dp),
                elevation = if (extra.flatSurface) 0.dp else 8.dp
            ) {
                Column(
                    Modifier.fillMaxSize().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QuestionNumberBadge(index + 1)
                        SemanticChip(examTypeLabel(question.type), ChipTone.Brand)
                        question.subtype?.takeIf { it.isNotBlank() }?.let { SemanticChip(it, ChipTone.Neutral) }
                        question.chapter?.trim()?.takeIf { it.isNotEmpty() }?.let {
                            SemanticChip(it.chipText(12), ChipTone.Sage)
                        }
                        Spacer(Modifier.weight(1f))
                        MonoText("${index + 1} / ${questions.size}", size = 12.sp, color = extra.inkFaint)
                    }
                    HorizontalDivider(color = extra.creamLine)
                    Column(
                        modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll),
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
                                    Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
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
                            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (choiceQuestion) {
                            if (options.isEmpty()) {
                                Text(
                                    "本题暂无选项",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (question.type == QuestionType.MULTIPLE) {
                                        Text(
                                            "多选题 · 可选择多个选项",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = extra.inkFaint
                                        )
                                    }
                                    options.forEach { option ->
                                        ExamOptionRow(
                                            option = option,
                                            selected = option.key in currentSelected,
                                            multiple = question.type == QuestionType.MULTIPLE,
                                            onClick = { onOptionTap(option.key) }
                                        )
                                    }
                                }
                            }
                        } else {
                            OutlinedTextField(
                                value = textInput,
                                onValueChange = onTextChange,
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !submitting,
                                placeholder = { Text("输入你的答案…", style = MaterialTheme.typography.bodyMedium) },
                                minLines = 3,
                                maxLines = 8,
                                textStyle = MaterialTheme.typography.bodyLarge,
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                    HorizontalDivider(color = extra.creamLine)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onNavigate(index - 1) },
                            enabled = index > 0 && !submitting,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("上一题")
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "已答 ${answeredIds.size} / ${questions.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = { onNavigate(index + 1) },
                            enabled = index < questions.lastIndex && !submitting,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = extra.terracotta)
                        ) {
                            Text("下一题")
                        }
                    }
                }
            }
            AnswerSheetPanel(
                modifier = Modifier.width(228.dp).fillMaxHeight(),
                questions = questions,
                index = index,
                answeredIds = answeredIds,
                submitting = submitting,
                onNavigate = onNavigate,
                onSubmit = onSubmit
            )
        }
    }
}

@Composable
private fun AnswerSheetPanel(
    modifier: Modifier = Modifier,
    questions: List<Question>,
    index: Int,
    answeredIds: Set<Long>,
    submitting: Boolean,
    onNavigate: (Int) -> Unit,
    onSubmit: () -> Unit
) {
    val extra = shuaColors
    FrostedGlassPanel(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        elevation = if (extra.flatSurface) 0.dp else 8.dp
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionLabel("答题卡", trailing = "${answeredIds.size}/${questions.size}")
            LazyVerticalGrid(
                columns = GridCells.Fixed(5),
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 4.dp)
            ) {
                items(questions.size, key = { i -> questions[i].id }) { i ->
                    val q = questions[i]
                    val answered = q.id in answeredIds
                    val current = i == index
                    val cellShape = RoundedCornerShape(10.dp)
                    val bg = when {
                        current -> extra.terracotta
                        answered -> extra.terracottaSoft
                        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                    }
                    val fg = when {
                        current -> Color.White
                        answered -> extra.terracotta
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .clip(cellShape)
                            .background(bg)
                            .border(
                                1.dp,
                                if (current || answered) extra.terracotta.copy(alpha = 0.65f) else extra.creamLine,
                                cellShape
                            )
                            .clickable { onNavigate(i) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text("${i + 1}", style = monoStyle(12.sp, FontWeight.Medium), color = fg)
                    }
                }
            }
            HorizontalDivider(color = extra.creamLine)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnswerSheetLegend(extra.terracotta, "当前")
                AnswerSheetLegend(extra.terracottaSoft, "已答")
                AnswerSheetLegend(MaterialTheme.colorScheme.surfaceVariant, "未答")
            }
            Button(
                onClick = onSubmit,
                enabled = !submitting,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = extra.terracotta)
            ) {
                if (submitting) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (submitting) "交卷中…" else "交卷")
            }
        }
    }
}

@Composable
private fun AnswerSheetLegend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ExamOptionRow(
    option: QuestionOption,
    selected: Boolean,
    multiple: Boolean,
    onClick: () -> Unit
) {
    val extra = shuaColors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    val background by animateColorAsState(
        if (selected) extra.terracottaSoft else MaterialTheme.colorScheme.surface,
        tween(160),
        label = "examOptBg"
    )
    val borderColor by animateColorAsState(
        if (selected) extra.terracotta else extra.creamLineStrong,
        tween(160),
        label = "examOptBorder"
    )
    val keyBg by animateColorAsState(
        if (selected) extra.terracotta else MaterialTheme.colorScheme.surfaceVariant,
        tween(160),
        label = "examOptKeyBg"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .springInteractive(interaction, hoverScale = 1.008f, pressScale = 0.985f)
            .clip(shape)
            .background(background)
            .border(1.5.dp, borderColor, shape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier.size(28.dp).clip(if (multiple) RoundedCornerShape(8.dp) else CircleShape).background(keyBg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                option.key,
                style = monoStyle(12.sp, FontWeight.Bold),
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Latex.LatexText(
            text = option.text,
            modifier = Modifier.weight(1f).padding(top = 2.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            allowDisplay = false
        )
        if (selected) {
            Icon(Icons.Filled.CheckCircle, contentDescription = "已选", modifier = Modifier.size(18.dp), tint = extra.terracotta)
        }
    }
}

@Composable
private fun ExamReportContent(
    bankName: String,
    grade: ExamGrade,
    elapsedSec: Long,
    onRetake: () -> Unit,
    onBackToSetup: () -> Unit,
    onOpenQuestion: (bankId: Long, questionId: Long) -> Unit
) {
    val extra = shuaColors
    val wrongCount = grade.wrongQuestions.size
    val orderById = remember(grade) {
        grade.userAnswers.keys.withIndex().associate { (i, id) -> id to i + 1 }
    }
    Column(Modifier.fillMaxSize()) {
        CompactTopBar(
            title = "测试报告",
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            onBack = onBackToSetup
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ScoreHeaderCard(
                    bankName = bankName,
                    grade = grade,
                    elapsedSec = elapsedSec,
                    onRetake = onRetake,
                    onBackToSetup = onBackToSetup
                )
            }
            if (grade.chapterStats.isNotEmpty()) {
                item {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            SectionLabel("分章节正确率")
                            grade.chapterStats.forEach { stat -> ChapterStatRow(stat) }
                        }
                    }
                }
            }
            item {
                SectionLabel("错题回顾", trailing = if (wrongCount == 0) "全部答对" else "$wrongCount 题")
            }
            if (grade.wrongQuestions.isEmpty()) {
                item {
                    PaperCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = extra.verdant
                            )
                            Text(
                                "没有错题，全部答对了！",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
            items(grade.wrongQuestions.size, key = { i -> grade.wrongQuestions[i].id }) { i ->
                val q = grade.wrongQuestions[i]
                ExamWrongReviewCard(
                    number = orderById[q.id] ?: (i + 1),
                    question = q,
                    userAnswer = grade.userAnswers[q.id].orEmpty(),
                    onOpen = { onOpenQuestion(q.bankId, q.id) }
                )
            }
        }
    }
}

@Composable
private fun ScoreHeaderCard(
    bankName: String,
    grade: ExamGrade,
    elapsedSec: Long,
    onRetake: () -> Unit,
    onBackToSetup: () -> Unit
) {
    val extra = shuaColors
    val fraction = if (grade.total > 0) grade.correct.toFloat() / grade.total else 0f
    FrostedGlassPanel(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        elevation = if (extra.flatSurface) 0.dp else 10.dp
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("本场得分", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                    if (bankName.isNotBlank()) {
                        Text(
                            bankName.chipText(24),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                SemanticChip(
                    "正确率 ${grade.accuracyPercent}%",
                    if (grade.accuracyPercent >= 60) ChipTone.Verdant else ChipTone.Sage
                )
                SemanticChip("用时 ${formatExamTime(elapsedSec)}", ChipTone.Neutral)
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("${grade.correct}", style = serifTitle(40.sp, FontWeight.SemiBold), color = extra.terracotta)
                Text(
                    "/ ${grade.total}",
                    style = serifTitle(20.sp, FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    MonoText("${grade.accuracyPercent}%", size = 22.sp, color = extra.terracotta, weight = FontWeight.SemiBold)
                    Text("得分率", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                }
            }
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                color = extra.terracotta,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReportMetric("总题数", grade.total.toString(), Modifier.weight(1f))
                ReportMetric("已作答", grade.answered.toString(), Modifier.weight(1f))
                ReportMetric("答对", grade.correct.toString(), Modifier.weight(1f))
                ReportMetric("答错/未答", (grade.total - grade.correct).toString(), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onBackToSetup,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("返回设置")
                }
                Button(
                    onClick = onRetake,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = extra.terracotta)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("重新组卷")
                }
            }
        }
    }
}

@Composable
private fun ReportMetric(label: String, value: String, modifier: Modifier = Modifier) {
    val extra = shuaColors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        MonoText(value, size = 15.sp, color = MaterialTheme.colorScheme.onSurface, weight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = extra.inkFaint, maxLines = 1)
    }
}

@Composable
private fun ChapterStatRow(stat: ExamChapterStat) {
    val extra = shuaColors
    val fraction = if (stat.total > 0) stat.correct.toFloat() / stat.total else 0f
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stat.chapter.chipText(20),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            MonoText("${stat.correct}/${stat.total}", size = 11.sp, color = extra.inkFaint)
            Text(
                "${stat.accuracy}%",
                style = monoStyle(11.sp, FontWeight.SemiBold),
                color = if (stat.accuracy >= 60) extra.verdant else extra.sage
            )
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
            color = if (stat.accuracy >= 60) extra.verdant else extra.terracotta.copy(alpha = 0.75f),
            trackColor = MaterialTheme.colorScheme.surfaceVariant
        )
    }
}

@Composable
private fun ExamWrongReviewCard(
    number: Int,
    question: Question,
    userAnswer: String,
    onOpen: () -> Unit
) {
    val extra = shuaColors
    val yourAnswer = JudgeOptions.answerText(question.type, userAnswer).ifBlank { "未作答" }
    val correctAnswer = JudgeOptions.answerText(question.type, question.answer).ifBlank { "无" }
    PaperCard(modifier = Modifier.fillMaxWidth(), onClick = onOpen) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QuestionNumberBadge(number, compact = true)
                SemanticChip(examTypeLabel(question.type), ChipTone.Brand)
                question.chapter?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    SemanticChip(it.chipText(12), ChipTone.Neutral)
                }
                Spacer(Modifier.weight(1f))
                Text("查看原题", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
            }
            Latex.LatexText(
                text = question.stem,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SemanticChip("你的答案 $yourAnswer", ChipTone.Sage)
                SemanticChip("参考答案 $correctAnswer", ChipTone.Verdant)
            }
            question.analysis?.takeIf { it.isNotBlank() }?.let { analysis ->
                Markdown.MarkdownText(
                    text = analysis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ExamConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    dismissText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val extra = shuaColors
    FrostedDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(420.dp),
        shape = RoundedCornerShape(22.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = serifTitle(18.sp, FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) { Text(dismissText) }
                Button(
                    onClick = onConfirm,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = extra.terracotta)
                ) {
                    Text(confirmText)
                }
            }
        }
    }
}
