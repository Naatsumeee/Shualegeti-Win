package com.examhelper.shua.ui.study

import com.examhelper.shua.data.db.LlmProvider
import com.examhelper.shua.data.db.ProviderDao
import com.examhelper.shua.data.db.Question
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.db.RecordDao
import com.examhelper.shua.data.db.StudyMode
import com.examhelper.shua.data.llm.AiUsageCategory
import com.examhelper.shua.data.llm.AiUsageContext
import com.examhelper.shua.data.llm.ChatMessage
import com.examhelper.shua.data.llm.LlmClient
import com.examhelper.shua.data.llm.Prompts
import com.examhelper.shua.data.model.ChatTurn
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.JudgeOptions
import com.examhelper.shua.data.model.QuestionNote
import com.examhelper.shua.data.model.QuestionOption
import com.examhelper.shua.data.model.StudyFilter
import com.examhelper.shua.data.repo.BankRepository
import com.examhelper.shua.data.repo.RoundAnswer
import com.examhelper.shua.data.repo.StudyRepository
import com.examhelper.shua.data.repo.StudySession
import com.examhelper.shua.data.settings.AppSettings
import com.examhelper.shua.data.settings.SettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

data class StudyUiState(
    val loading: Boolean = false,
    val bankId: Long = -1L,
    val bankName: String = "",
    val mode: StudyMode = StudyMode.STANDARD,
    val filter: StudyFilter = StudyFilter(),
    val session: StudySession? = null,
    val answered: Boolean = false,
    val correct: Boolean? = null,
    val selected: Set<String> = emptySet(),
    val textInput: String = "",
    val revealed: Boolean = false,
    val favorite: Boolean = false,
    val killed: Boolean = false,
    val wrongFlagged: Boolean = false,
    val deepSolved: Boolean = false,
    val deepSolving: Boolean = false,
    val deepError: String? = null,
    val deepStream: String = "",
    val deepReasoning: String = "",
    val chat: List<ChatTurn> = emptyList(),
    val asking: Boolean = false,
    val askStream: String = "",
    val askError: String? = null,
    val askModelName: String? = null,
    val roundWrongCount: Int = 0,
    val roundWrongOnly: Boolean = false,
    val answeredQuestionIds: Set<Long> = emptySet(),
    val correctQuestionIds: Set<Long> = emptySet(),
    val wrongQuestionIds: Set<Long> = emptySet(),
    val queueQuestionIds: List<Long> = emptyList(),
    val correctStreak: Int = 0,
    val streakMilestone: Int? = null,
    val streakPaused: Boolean = false,
    val streakShieldReady: Boolean = false,
    val streakRewardEnabled: Boolean = true,
    val notes: List<QuestionNote> = emptyList(),
    val lastNavigationDirection: Int = 0,
    val toast: String? = null
)

/** 深度解题返回的 JSON 结构 */
@Serializable
internal data class DeepSolvePayload(
    val answer: String? = null,
    val analysis: String? = null,
    val confidence: Int? = null
)

/** 兼容模型误用批量结构 {"results":[...]} 的情况 */
@Serializable
private data class DeepSolveBatchPayload(
    val results: List<DeepSolvePayload> = emptyList()
)

internal data class RestoredStudyAnswer(
    val selected: Set<String>,
    val textInput: String,
    val answered: Boolean,
    val correct: Boolean?
)

internal fun restoreStudyAnswer(questionType: QuestionType?, answer: RoundAnswer?): RestoredStudyAnswer {
    if (answer == null) return RestoredStudyAnswer(emptySet(), "", false, null)
    val choice = questionType == QuestionType.SINGLE ||
        questionType == QuestionType.MULTIPLE ||
        questionType == QuestionType.JUDGE
    return RestoredStudyAnswer(
        selected = if (choice) {
            answer.userAnswer.filter { it.isLetter() }
                .map { it.uppercaseChar().toString() }
                .toSet()
        } else {
            emptySet()
        },
        textInput = if (choice) "" else answer.userAnswer,
        answered = true,
        correct = answer.correct
    )
}

internal fun stepQueueIndex(currentIndex: Int, delta: Int, total: Int, allowFinish: Boolean): Int {
    if (total <= 0) return 0
    val maxIdx = if (allowFinish) total else (total - 1).coerceAtLeast(0)
    return (currentIndex + delta).coerceIn(0, maxIdx)
}

/** Tracks in-flight Ask AI requests per question so stale streams cannot overwrite a cleared chat. */
internal class AskRevisionState {
    private val revisions = ConcurrentHashMap<Long, AtomicLong>()

    fun begin(questionId: Long): Long =
        revisions.computeIfAbsent(questionId) { AtomicLong() }.incrementAndGet()

    fun invalidate(questionId: Long): Long = begin(questionId)

    fun isCurrent(questionId: Long, revision: Long): Boolean =
        revisions[questionId]?.get() == revision
}

/**
 * 桌面端做题控制器：从 Android 版 StudyViewModel 移植，去掉 ViewModel/SavedStateHandle 依赖。
 * 会话、流式深度解题、问 AI、笔记与学习时长全部经由仓库/DAO 落库。
 */
class StudyController(
    private val bankRepo: BankRepository,
    private val studyRepo: StudyRepository,
    private val settingsStore: SettingsStore,
    private val llmClient: LlmClient,
    private val providerDao: ProviderDao,
    private val recordDao: RecordDao,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _state = MutableStateFlow(StudyUiState())
    val state: StateFlow<StudyUiState> = _state.asStateFlow()

    private var bankId: Long = -1L
    private var mode: StudyMode = StudyMode.STANDARD
    private var filter: StudyFilter = StudyFilter()
    private var filterJson: String = StudyFilter().fingerprint()

    private var questions: List<Question> = emptyList()
    private var queue: List<Question> = emptyList()
    private var cursor: Int = 0

    val sessionQueue: List<Question> get() = queue
    val currentCursor: Int get() = cursor

    private var appSettings: AppSettings = AppSettings()
    private var questionShownAt: Long = 0L
    private var trackingPaused: Boolean = false
    private var pendingDurationMs: Long = 0L
    private var disposed: Boolean = false

    private var deepJob: Job? = null
    private var askJob: Job? = null
    private var answerWriteJob: Job? = null

    private val askRevisions = AskRevisionState()
    private val activeAskQuestions = ConcurrentHashMap.newKeySet<Long>()
    private val askBaseContexts = mutableMapOf<Long, String>()

    /** 本轮做错的题号集合（完成页「刷本轮错题」用；开始新一轮即清空） */
    private val roundWrongIds: MutableSet<Long> = mutableSetOf()

    /** 非空 = 当前在「刷本轮错题」子会话里，题目只取这些 id */
    private var roundWrongFilter: Set<Long>? = null

    /** 主轮总题数（错题子会话结束后要回到主轮完成页，得知道它是几题） */
    private var mainRoundTotal: Int = 0

    private val isWrongRebrushRound: Boolean
        get() = roundWrongFilter != null ||
            filter.status == "WRONG" ||
            filter.chapters.contains(StudyRepository.REBRUSH_UNMASTERED_CHAPTER)

    /** 当前轮次内答过的题：questionId -> (userAnswer, correct)。correct == null 表示未判分（无参考答案） */
    private val roundAnswers: MutableMap<Long, Pair<String, Boolean?>> = mutableMapOf()

    /** 当前轮次的连对状态（含 ≥10 题一次容错护盾） */
    private var streakState: StreakState = StreakState()

    init {
        scope.launch {
            appSettings = settingsStore.settings.value
            _state.value = _state.value.copy(streakRewardEnabled = appSettings.streakRewardEnabled)
            settingsStore.settings.collect { latest ->
                appSettings = latest
                _state.value = _state.value.copy(streakRewardEnabled = latest.streakRewardEnabled)
            }
        }
    }

    // ------------------------------------------------------------------
    // 会话装载与导航
    // ------------------------------------------------------------------

    fun loadSession(bankId: Long, mode: StudyMode, filter: StudyFilter = StudyFilter()) {
        flushDuration()
        cancelTransientWork()
        this.bankId = bankId
        this.mode = mode
        this.filter = filter
        this.filterJson = filter.fingerprint()
        roundWrongFilter = null
        roundWrongIds.clear()
        mainRoundTotal = 0
        roundAnswers.clear()
        streakState = StreakState()
        questions = emptyList()
        queue = emptyList()
        cursor = 0
        _state.value = StudyUiState(
            loading = true,
            bankId = bankId,
            mode = mode,
            filter = filter,
            streakRewardEnabled = appSettings.streakRewardEnabled
        )
        scope.launch {
            runCatching { reload() }.onFailure { e ->
                if (e is CancellationException) throw e
                _state.value = _state.value.copy(loading = false, toast = e.message ?: "加载失败")
            }
        }
    }

    private suspend fun reload() {
        val bank = bankRepo.getBank(bankId)
        val base = studyRepo.filteredQuestions(bankId, filter)
        val wrongOnly = roundWrongFilter
        questions = if (wrongOnly == null) base else base.filter { it.id in wrongOnly }
        if (wrongOnly == null && mainRoundTotal == 0) mainRoundTotal = questions.size
        val sessionFilter = if (wrongOnly == null) filterJson else roundFilterKey()
        val session = studyRepo.currentSession(bankId, mode, questions, sessionFilter)
        queue = session.queueQuestions.ifEmpty { questions }
        cursor = if (session.finished) queue.size else (session.indexInQueue - 1).coerceIn(0, queue.size)
        questionShownAt = clock()
        val q = session.question
        val dbAnswers = studyRepo.latestAnswersByRound(session.roundId)
        if (session.finished && questions.isNotEmpty()) {
            if (isWrongRebrushRound) {
                val masteredIds = dbAnswers.filterValues { it.correct == true }.keys.toList()
                runCatching { studyRepo.finalizeRoundMastered(masteredIds) }
            }
            runCatching { studyRepo.clearRound(bankId, mode) }
        }
        roundAnswers.clear()
        roundWrongIds.clear()
        dbAnswers.forEach { (questionId, answer) ->
            roundAnswers[questionId] = answer.userAnswer to answer.correct
            if (answer.correct == false) roundWrongIds.add(questionId)
        }
        streakState = StreakState()
        val restored = restoreStudyAnswer(q?.type, q?.let { dbAnswers[it.id] })
        val favorite = q?.let { studyRepo.isFavorite(it.id) } ?: false
        val killed = q?.let { studyRepo.isKilled(it.id) } ?: false
        val wrongFlagged = q?.let { recordDao.getWrong(it.id)?.flagged } ?: false
        val chat = q?.let(studyRepo::loadChat).orEmpty()
        val askModel = runCatching { resolveModelName() }.getOrNull() ?: "未配置模型"
        _state.value = StudyUiState(
            loading = false,
            bankId = bankId,
            bankName = bank?.name ?: "",
            mode = mode,
            filter = filter,
            session = session,
            answered = restored.answered,
            correct = restored.correct,
            selected = restored.selected,
            textInput = restored.textInput,
            revealed = restored.answered || mode == StudyMode.RECITE,
            favorite = favorite,
            killed = killed,
            wrongFlagged = wrongFlagged,
            deepSolved = q?.deepSolved ?: false,
            chat = chat,
            asking = q?.id?.let(activeAskQuestions::contains) == true,
            askModelName = askModel,
            roundWrongCount = roundWrongIds.size,
            roundWrongOnly = roundWrongFilter != null,
            answeredQuestionIds = roundAnswers.keys.toSet(),
            correctQuestionIds = correctIds(),
            wrongQuestionIds = wrongIds(),
            queueQuestionIds = queue.map { it.id },
            correctStreak = 0,
            streakMilestone = null,
            streakPaused = false,
            streakShieldReady = false,
            streakRewardEnabled = appSettings.streakRewardEnabled,
            notes = q?.let { JsonCodec.decodeNotes(it.notesJson) }.orEmpty()
        )
    }

    private fun correctIds(): Set<Long> = roundAnswers.filterValues { it.second == true }.keys
    private fun wrongIds(): Set<Long> = roundAnswers.filterValues { it.second == false }.keys

    private fun elapsedMs(): Long = (clock() - questionShownAt).coerceAtLeast(0L)

    // ------------------------------------------------------------------
    // 作答
    // ------------------------------------------------------------------

    fun selectOption(letter: String) {
        val s = _state.value
        val q = s.session?.question ?: return
        if (s.answered) return
        val key = letter.trim().uppercase()
        if (key.isEmpty()) return
        when (q.type) {
            QuestionType.SINGLE, QuestionType.JUDGE -> {
                if (s.selected.isNotEmpty()) return
                submitChoice(setOf(key))
            }
            QuestionType.MULTIPLE -> toggleMultiOption(key)
            else -> Unit
        }
    }

    fun toggleMultiOption(letter: String) {
        val s = _state.value
        val q = s.session?.question ?: return
        if (s.answered) return
        if (q.type != QuestionType.MULTIPLE) return
        val key = letter.trim().uppercase()
        if (key.isEmpty()) return
        _state.value = s.copy(
            selected = if (key in s.selected) s.selected - key else s.selected + key
        )
    }

    fun updateInputAnswer(text: String) {
        val s = _state.value
        if (s.session?.question == null || s.answered) return
        _state.value = s.copy(textInput = text)
    }

    fun revealAnswer() {
        val s = _state.value
        if (s.session?.question == null || s.revealed) return
        _state.value = s.copy(revealed = true)
    }

    /** 空格/按钮统一入口：选择题有选项则提交，否则揭示；主观题先揭示参考答案 */
    fun submitAnswer() {
        val s = _state.value
        val q = s.session?.question ?: return
        if (s.answered) return
        when (q.type) {
            QuestionType.SINGLE, QuestionType.MULTIPLE, QuestionType.JUDGE -> {
                if (s.selected.isEmpty()) revealAnswer() else submitChoice(s.selected)
            }
            QuestionType.FILL, QuestionType.SHORT_ANSWER, QuestionType.TERM -> revealAnswer()
        }
    }

    private fun submitChoice(selected: Set<String>) {
        val s = _state.value
        val q = s.session?.question ?: return
        if (s.answered) return
        val answerStr = selected.sorted().joinToString("")
        val hasAnswer = !q.answer.isNullOrBlank()
        val correct: Boolean? = if (hasAnswer) studyRepo.judge(q, answerStr) else null
        val duration = elapsedMs()
        _state.value = s.copy(
            answered = true,
            correct = correct,
            revealed = true,
            selected = selected
        )
        roundAnswers[q.id] = answerStr to correct
        val (nextStreak, milestone) = advanceStreak(streakState, correct)
        streakState = nextStreak
        val emitMilestone = if (appSettings.streakRewardEnabled && mode != StudyMode.RECITE) milestone else null
        if (correct == false) roundWrongIds.add(q.id)
        _state.value = _state.value.copy(
            answeredQuestionIds = roundAnswers.keys.toSet(),
            correctQuestionIds = correctIds(),
            wrongQuestionIds = wrongIds(),
            roundWrongCount = roundWrongIds.size,
            correctStreak = nextStreak.streak,
            streakMilestone = emitMilestone,
            streakPaused = nextStreak.paused,
            streakShieldReady = nextStreak.shieldReady
        )
        persistAnswer(q, answerStr, correct == true, hasAnswer, selfRated = false, durationMs = duration, roundId = s.session?.roundId)
    }

    /** 填空/简答/名词解释自评 */
    fun selfRate(correct: Boolean) {
        val s = _state.value
        val q = s.session?.question ?: return
        if (s.answered) return
        val duration = elapsedMs()
        val text = s.textInput.trim().take(2000)
        _state.value = s.copy(answered = true, correct = correct, revealed = true)
        roundAnswers[q.id] = text to correct
        val (nextStreak, milestone) = advanceStreak(streakState, correct)
        streakState = nextStreak
        val emitMilestone = if (appSettings.streakRewardEnabled && mode != StudyMode.RECITE) milestone else null
        if (!correct) roundWrongIds.add(q.id)
        _state.value = _state.value.copy(
            answeredQuestionIds = roundAnswers.keys.toSet(),
            correctQuestionIds = correctIds(),
            wrongQuestionIds = wrongIds(),
            roundWrongCount = roundWrongIds.size,
            correctStreak = nextStreak.streak,
            streakMilestone = emitMilestone,
            streakPaused = nextStreak.paused,
            streakShieldReady = nextStreak.shieldReady
        )
        persistAnswer(q, text, correct, correctKnown = true, selfRated = true, durationMs = duration, roundId = s.session?.roundId)
    }

    private fun persistAnswer(
        q: Question,
        answerStr: String,
        correct: Boolean,
        correctKnown: Boolean,
        selfRated: Boolean,
        durationMs: Long,
        roundId: String?
    ) {
        answerWriteJob = scope.launch {
            runCatching {
                studyRepo.submitAnswer(
                    question = q,
                    mode = mode,
                    userAnswer = answerStr,
                    correct = correct,
                    correctKnown = correctKnown,
                    selfRated = selfRated,
                    runId = roundId,
                    durationMs = durationMs,
                    deferMastered = isWrongRebrushRound,
                    isRebrush = isWrongRebrushRound
                )
                studyRepo.touchProgress(bankId, mode)
            }
        }
    }

    // ------------------------------------------------------------------
    // 翻页 / 跳题
    // ------------------------------------------------------------------

    fun next() {
        val s = _state.value
        if (s.session == null || s.session.finished) return
        val allowFinish = s.answered || s.revealed || mode == StudyMode.RECITE
        val target = stepQueueIndex(cursor, +1, queue.size, allowFinish)
        navigateToCursor(target)
    }

    fun prev() {
        if (queue.isEmpty()) return
        val target = stepQueueIndex(cursor, -1, queue.size, allowFinish = false)
        navigateToCursor(target)
    }

    /** 答题卡跳题（0-based 下标） */
    fun seek(index: Int) {
        if (queue.isEmpty()) return
        val target = index.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        navigateToCursor(target)
    }

    private fun navigateToCursor(target: Int) {
        if (target == cursor) return
        flushDuration()
        deepJob?.cancel()
        deepJob = null
        val direction = when {
            target > cursor -> +1
            target < cursor -> -1
            else -> 0
        }
        cursor = target
        questionShownAt = clock()
        val curSession = _state.value.session ?: return
        val newQ = queue.getOrNull(target)
        val finished = target >= queue.size
        val nextSession = curSession.copy(
            question = newQ,
            indexInQueue = target + 1,
            total = queue.size,
            doneCount = target,
            finished = finished,
            prevQuestion = queue.getOrNull(target - 1),
            nextQuestion = queue.getOrNull(target + 1),
            queueQuestions = queue
        )
        val roundAns = newQ?.let { q ->
            roundAnswers[q.id]?.let { (ans, cor) -> RoundAnswer(ans, cor, 0L, 0L) }
        }
        val restored = restoreStudyAnswer(newQ?.type, roundAns)
        val chat = newQ?.let(studyRepo::loadChat).orEmpty()
        _state.value = _state.value.copy(
            session = nextSession,
            answered = restored.answered,
            correct = restored.correct,
            selected = restored.selected,
            textInput = restored.textInput,
            revealed = restored.answered || mode == StudyMode.RECITE,
            favorite = false,
            killed = false,
            wrongFlagged = false,
            deepSolved = newQ?.deepSolved ?: false,
            deepSolving = false,
            deepError = null,
            deepStream = "",
            deepReasoning = "",
            chat = chat,
            asking = newQ?.id?.let(activeAskQuestions::contains) == true,
            askError = null,
            askStream = "",
            roundWrongCount = roundWrongIds.size,
            answeredQuestionIds = roundAnswers.keys.toSet(),
            correctQuestionIds = correctIds(),
            wrongQuestionIds = wrongIds(),
            queueQuestionIds = queue.map { it.id },
            streakMilestone = null,
            lastNavigationDirection = direction,
            notes = newQ?.let { JsonCodec.decodeNotes(it.notesJson) }.orEmpty()
        )
        scope.launch {
            runCatching { answerWriteJob?.join() }
            runCatching { studyRepo.seek(bankId, mode, target) }
            if (finished && queue.isNotEmpty()) {
                if (isWrongRebrushRound) {
                    val masteredIds = roundAnswers.filterValues { it.second == true }.keys.toList()
                    runCatching { studyRepo.finalizeRoundMastered(masteredIds) }
                }
                runCatching { studyRepo.clearRound(bankId, mode) }
            }
        }
        if (newQ != null) {
            scope.launch {
                val fav = runCatching { studyRepo.isFavorite(newQ.id) }.getOrDefault(false)
                val killed = runCatching { studyRepo.isKilled(newQ.id) }.getOrDefault(false)
                val flagged = runCatching { recordDao.getWrong(newQ.id)?.flagged == true }.getOrDefault(false)
                val modelName = runCatching { resolveModelName() }.getOrNull() ?: "未配置模型"
                if (_state.value.session?.question?.id == newQ.id) {
                    _state.value = _state.value.copy(
                        favorite = fav,
                        killed = killed,
                        wrongFlagged = flagged,
                        askModelName = modelName
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 轮次控制
    // ------------------------------------------------------------------

    private fun beginNewRound() {
        roundAnswers.clear()
        roundWrongIds.clear()
        mainRoundTotal = 0
        streakState = StreakState()
    }

    fun startNewRound() {
        if (bankId < 0) return
        flushDuration()
        roundWrongFilter = null
        beginNewRound()
        _state.value = _state.value.copy(
            roundWrongCount = 0,
            roundWrongOnly = false,
            streakMilestone = null,
            streakPaused = false,
            streakShieldReady = false,
            correctStreak = 0
        )
        scope.launch {
            runCatching { answerWriteJob?.join() }
            val base = runCatching { studyRepo.filteredQuestions(bankId, filter) }.getOrDefault(questions)
            questions = base
            runCatching { studyRepo.startNewRound(bankId, mode, base.map { it.id }) }
            runCatching { reload() }
        }
    }

    /** 只刷本轮做错的题：独立进度指纹开一条子会话 */
    fun brushRoundWrong() {
        val ids = roundWrongIds.toSet()
        if (ids.isEmpty() || bankId < 0) return
        flushDuration()
        roundWrongFilter = ids
        roundWrongIds.clear()
        roundAnswers.clear()
        streakState = StreakState()
        _state.value = _state.value.copy(
            roundWrongCount = 0,
            streakMilestone = null,
            streakPaused = false,
            streakShieldReady = false,
            correctStreak = 0
        )
        scope.launch {
            runCatching { answerWriteJob?.join() }
            runCatching { studyRepo.resetRoundWrong(bankId, mode, roundFilterKey(), ids.toList()) }
            runCatching { reload() }
        }
    }

    private fun roundFilterKey(): String {
        val ids = roundWrongFilter.orEmpty().sorted().joinToString(",")
        return """{"roundWrong":[$ids]}"""
    }

    /** 关闭当前会话：保存游标与时长，清空界面状态（不删除本轮进度，下次可续） */
    fun closeSession() {
        if (bankId < 0) return
        flushDuration()
        cancelTransientWork()
        val id = bankId
        val m = mode
        val at = cursor
        scope.launch {
            runCatching { answerWriteJob?.join() }
            runCatching { studyRepo.seek(id, m, at) }
        }
        bankId = -1L
        questions = emptyList()
        queue = emptyList()
        cursor = 0
        roundAnswers.clear()
        roundWrongIds.clear()
        roundWrongFilter = null
        streakState = StreakState()
        _state.value = StudyUiState(
            loading = false,
            streakRewardEnabled = appSettings.streakRewardEnabled
        )
    }

    // ------------------------------------------------------------------
    // 收藏 / 斩题 / 错题重点
    // ------------------------------------------------------------------

    fun toggleFavorite() {
        val q = _state.value.session?.question ?: return
        scope.launch {
            val fav = runCatching { studyRepo.toggleFavorite(q) }.getOrNull() ?: return@launch
            if (_state.value.session?.question?.id == q.id) {
                _state.value = _state.value.copy(favorite = fav)
            }
        }
    }

    fun toggleKill() {
        val q = _state.value.session?.question ?: return
        scope.launch {
            val killed = runCatching { studyRepo.toggleKill(q) }.getOrNull() ?: return@launch
            if (_state.value.session?.question?.id == q.id) {
                _state.value = _state.value.copy(killed = killed)
            }
        }
    }

    fun toggleWrongFlag() {
        val q = _state.value.session?.question ?: return
        scope.launch {
            val rec = runCatching { recordDao.getWrong(q.id) }.getOrNull() ?: return@launch
            val next = !rec.flagged
            runCatching { recordDao.setFlagged(q.id, next) }
            if (_state.value.session?.question?.id == q.id) {
                _state.value = _state.value.copy(wrongFlagged = next)
            }
        }
    }

    // ------------------------------------------------------------------
    // 笔记（带时间戳，notesJson）
    // ------------------------------------------------------------------

    private fun findQuestion(questionId: Long): Question? =
        questions.firstOrNull { it.id == questionId }
            ?: _state.value.session?.question?.takeIf { it.id == questionId }

    fun addNote(questionId: Long, content: String) {
        val text = content.trim()
        if (text.isEmpty()) return
        val q = findQuestion(questionId) ?: return
        val existing = JsonCodec.decodeNotes(q.notesJson)
        val note = QuestionNote(content = text, createdAt = clock())
        persistNotes(q, existing + note, "笔记已保存")
    }

    fun updateNote(questionId: Long, noteId: String, newContent: String) {
        val q = findQuestion(questionId) ?: return
        val existing = JsonCodec.decodeNotes(q.notesJson)
        val text = newContent.trim()
        val next = if (text.isEmpty()) {
            existing.filterNot { it.id == noteId }
        } else {
            existing.map { if (it.id == noteId) it.copy(content = text) else it }
        }
        persistNotes(q, next, if (text.isEmpty()) "笔记已删除" else "笔记已更新")
    }

    fun deleteNote(questionId: Long, noteId: String) {
        val q = findQuestion(questionId) ?: return
        val next = JsonCodec.decodeNotes(q.notesJson).filterNot { it.id == noteId }
        persistNotes(q, next, "笔记已删除")
    }

    private fun persistNotes(q: Question, notes: List<QuestionNote>, toastMsg: String) {
        val updated = q.copy(notesJson = JsonCodec.encodeNotes(notes))
        questions = questions.map { if (it.id == updated.id) updated else it }
        queue = queue.map { if (it.id == updated.id) updated else it }
        val cur = _state.value.session
        val stillHere = cur?.question?.id == updated.id
        _state.value = _state.value.copy(
            session = cur?.copy(
                question = if (cur.question?.id == updated.id) updated else cur.question,
                prevQuestion = if (cur.prevQuestion?.id == updated.id) updated else cur.prevQuestion,
                nextQuestion = if (cur.nextQuestion?.id == updated.id) updated else cur.nextQuestion,
                queueQuestions = queue
            ),
            notes = if (stillHere) JsonCodec.decodeNotes(updated.notesJson) else _state.value.notes,
            toast = toastMsg
        )
        scope.launch {
            withContext(NonCancellable) {
                runCatching { bankRepo.updateQuestion(updated) }
            }
        }
    }

    // ------------------------------------------------------------------
    // 深度解题（流式 + 3 次退避重试）
    // ------------------------------------------------------------------

    fun deepSolve() {
        val s = _state.value
        val q = s.session?.question ?: return
        if (s.deepSolving) return
        deepJob?.cancel()
        _state.value = s.copy(deepSolving = true, deepError = null, deepStream = "", deepReasoning = "")
        deepJob = scope.launch {
            val result = requestDeepSolveWithRetry(q)
            result.fold(
                onSuccess = { payload ->
                    val analysis = payload.analysis?.takeIf { it.isNotBlank() }
                    if (analysis == null) {
                        _state.value = _state.value.copy(
                            deepSolving = false,
                            deepError = "模型未返回解析内容，请重试",
                            deepStream = "",
                            deepReasoning = ""
                        )
                    } else {
                        val updated = runCatching { studyRepo.applyDeepSolve(q, analysis, payload.answer) }
                            .getOrElse { e ->
                                _state.value = _state.value.copy(
                                    deepSolving = false,
                                    deepError = e.message?.take(120) ?: "深度解题保存失败"
                                )
                                return@launch
                            }
                        questions = questions.map { if (it.id == updated.id) updated else it }
                        queue = queue.map { if (it.id == updated.id) updated else it }
                        val stillHere = _state.value.session?.question?.id == q.id
                        _state.value = _state.value.copy(
                            deepSolving = false,
                            deepSolved = if (stillHere) true else _state.value.deepSolved,
                            deepError = null,
                            deepStream = "",
                            deepReasoning = "",
                            session = if (stillHere) {
                                _state.value.session?.copy(question = updated, queueQuestions = queue)
                            } else {
                                _state.value.session
                            }
                        )
                    }
                },
                onFailure = { e ->
                    if (e is CancellationException) return@fold
                    _state.value = _state.value.copy(
                        deepSolving = false,
                        deepError = e.message?.take(120) ?: "深度解题失败"
                    )
                }
            )
        }
    }

    fun stopDeepSolve() {
        deepJob?.cancel()
        deepJob = null
        val s = _state.value
        if (s.deepSolving) {
            _state.value = s.copy(deepSolving = false, deepStream = "", deepReasoning = "")
        }
    }

    private suspend fun requestDeepSolveWithRetry(q: Question): Result<DeepSolvePayload> {
        var lastError: Throwable? = null
        val delays = longArrayOf(0L, 900L, 2200L)
        for ((attempt, wait) in delays.withIndex()) {
            if (wait > 0) delay(wait)
            _state.value = _state.value.copy(deepStream = "", deepReasoning = "")
            val r = try {
                Result.success(requestDeepSolve(q))
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            val payload = r.getOrNull()
            if (payload != null && !payload.analysis.isNullOrBlank()) return r
            val err = r.exceptionOrNull()
                ?: IllegalStateException("模型未返回解析内容（第 ${attempt + 1} 次尝试）")
            lastError = err
            if (!isRetryable(err)) break
        }
        return Result.failure(lastError ?: IllegalStateException("深度解题失败"))
    }

    private suspend fun requestDeepSolve(q: Question): DeepSolvePayload {
        val provider = resolveProvider()
        val options = JsonCodec.decodeOptions(q.optionsJson)
        val prompt = buildString {
            appendLine("题型：${typeCn(q.type)}" + (q.subtype?.let { "（$it）" } ?: ""))
            q.sharedStem?.takeIf { it.isNotBlank() }?.let { appendLine("【共用题干】$it") }
            appendLine("题干：${q.stem}")
            val sharedOpts = JsonCodec.decodeOptions(q.sharedOptionsJson)
            if (sharedOpts.isNotEmpty()) {
                appendLine("【共用选项】" + sharedOpts.joinToString("；") { "${it.key}.${it.text}" })
            }
            if (options.isNotEmpty()) {
                appendLine("选项：" + options.joinToString("；") { "${it.key}.${it.text}" })
            }
            val bank = q.answer?.takeIf { it.isNotBlank() }
            if (bank != null) appendLine("题库给出的参考答案：$bank（如你认为有误，请在解析中明确指出）")
            q.analysis?.takeIf { it.isNotBlank() }?.let {
                appendLine("现有简析（供参考，可推翻）：${it.take(300)}")
            }
        }
        val system = Prompts.DEEP_SOLVE_DEFAULT
        val streamBuf = StringBuilder()
        val reasoningBuf = StringBuilder()
        var lastPush = 0L
        fun push(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastPush < 40L) return
            lastPush = now
            _state.value = _state.value.copy(
                deepStream = streamBuf.toString(),
                deepReasoning = reasoningBuf.toString()
            )
        }
        val result = llmClient.chatStream(
            provider = provider,
            systemPrompt = system,
            userPrompt = prompt,
            jsonMode = false,
            maxTokens = DEEP_SOLVE_MAX_TOKENS,
            reasoningEffort = appSettings.reasoningEffort,
            usageContext = AiUsageContext(
                AiUsageCategory.DEEP_SOLVE,
                "deep:${q.id}:${UUID.randomUUID()}"
            ),
            onReasoning = { delta ->
                reasoningBuf.append(delta)
                push()
            },
            onDelta = { delta ->
                streamBuf.append(delta)
                push()
            }
        )
        push(force = true)
        val payload = parseDeepSolve(result.content)
        if (result.truncated && payload.analysis.isNullOrBlank()) {
            error("模型输出被长度限制截断，请重试")
        }
        return payload
    }

    // ------------------------------------------------------------------
    // 问 AI（流式多轮，持久化到 questions.askChatJson）
    // ------------------------------------------------------------------

    fun askAi(question: String) {
        val text = question.trim()
        if (text.isEmpty()) return
        val s = _state.value
        val q = s.session?.question ?: return
        if (s.asking) return
        if (!activeAskQuestions.add(q.id)) return

        val userTurn = ChatTurn("user", text)
        val history = s.chat + userTurn
        val revision = askRevisions.begin(q.id)
        val askedForId = q.id
        _state.value = s.copy(chat = history, asking = true, askError = null, askStream = "")
        askJob = scope.launch {
            try {
                withContext(NonCancellable) {
                    runCatching { studyRepo.saveChat(q.id, history) }
                }
                val buf = StringBuilder()
                var lastPush = 0L
                fun push(force: Boolean = false) {
                    val now = System.currentTimeMillis()
                    if (!force && now - lastPush < 40L) return
                    lastPush = now
                    if (!askRevisions.isCurrent(q.id, revision)) return
                    if (_state.value.session?.question?.id != askedForId) return
                    _state.value = _state.value.copy(askStream = buf.toString())
                }
                val reply = requestAsk(q, history) { delta ->
                    buf.append(delta)
                    push()
                }
                if (askRevisions.isCurrent(q.id, revision)) {
                    val assistantTurn = ChatTurn("assistant", reply)
                    withContext(NonCancellable) {
                        runCatching { studyRepo.saveChat(q.id, history + assistantTurn) }
                    }
                    if (_state.value.session?.question?.id == askedForId) {
                        _state.value = _state.value.copy(
                            chat = history + assistantTurn,
                            asking = false,
                            askError = null,
                            askStream = ""
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                if (_state.value.session?.question?.id == askedForId) {
                    _state.value = _state.value.copy(
                        asking = false,
                        askError = e.message?.take(140) ?: "追问失败，请重试",
                        askStream = ""
                    )
                }
            } finally {
                activeAskQuestions.remove(q.id)
                if (_state.value.session?.question?.id == askedForId && _state.value.asking) {
                    _state.value = _state.value.copy(asking = false, askStream = "")
                }
            }
        }
    }

    fun stopAskAi() {
        val q = _state.value.session?.question
        askJob?.cancel()
        askJob = null
        if (q != null) {
            askRevisions.invalidate(q.id)
            activeAskQuestions.remove(q.id)
        }
        _state.value = _state.value.copy(asking = false, askStream = "")
    }

    fun clearAsk() {
        val q = _state.value.session?.question
        askJob?.cancel()
        askJob = null
        if (q != null) {
            askRevisions.invalidate(q.id)
            activeAskQuestions.remove(q.id)
            askBaseContexts.remove(q.id)
            scope.launch {
                withContext(NonCancellable) {
                    runCatching { studyRepo.saveChat(q.id, emptyList()) }
                }
            }
        }
        _state.value = _state.value.copy(chat = emptyList(), asking = false, askStream = "", askError = null)
    }

    fun refreshAskModelName() {
        scope.launch {
            val name = runCatching { resolveModelName() }.getOrNull() ?: "未配置模型"
            if (!_state.value.askSolvingOrIdle()) return@launch
            _state.value = _state.value.copy(askModelName = name)
        }
    }

    private fun StudyUiState.askSolvingOrIdle(): Boolean = true

    private suspend fun requestAsk(
        q: Question,
        history: List<ChatTurn>,
        onDelta: (String) -> Unit = {}
    ): String {
        val provider = resolveProvider()
        val baseContext = askBaseContexts.getOrPut(q.id) { buildBaseAskContext(q) }
        val statusDelta = buildAskStatusDelta(q, baseContext)
        val messages = buildAskMessages(baseContext, history, statusDelta)
        return llmClient.chatStreamMessages(
            provider = provider,
            messages = messages,
            jsonMode = false,
            maxTokens = 1500,
            reasoningEffort = appSettings.reasoningEffort,
            usageContext = AiUsageContext(
                AiUsageCategory.ASK_AI,
                "ask:${q.id}:${UUID.randomUUID()}"
            ),
            onDelta = onDelta
        ).content.trim()
    }

    private fun buildBaseAskContext(q: Question): String = buildString {
        appendLine("【当前题目】")
        appendLine("题型：${typeCn(q.type)}" + (q.subtype?.let { "（$it）" } ?: ""))
        q.sharedStem?.takeIf { it.isNotBlank() }?.let { appendLine("共用题干：$it") }
        appendLine("题干：${q.stem}")
        val opts = JsonCodec.decodeOptions(q.optionsJson)
        val sharedOpts = JsonCodec.decodeOptions(q.sharedOptionsJson)
        if (sharedOpts.isNotEmpty()) {
            appendLine("共用选项：" + sharedOpts.joinToString("；") { "${it.key}.${it.text}" })
        }
        if (opts.isNotEmpty()) {
            appendLine("选项：" + opts.joinToString("；") { "${it.key}.${it.text}" })
        }
        q.answer?.takeIf { it.isNotBlank() }?.let { appendLine("参考答案：$it") }
        q.aiAnswer?.takeIf { it.isNotBlank() && !q.answerVerified }?.let { appendLine("AI 给出但存疑的答案：$it") }
        q.analysis?.takeIf { it.isNotBlank() }?.let { appendLine("现有解析：${it.take(1200)}") }
        val picked = _state.value.selected.sorted().joinToString("")
        if (_state.value.answered) {
            appendLine("学生的作答：${picked.ifBlank { _state.value.textInput.take(120) }}")
            _state.value.correct?.let { appendLine(if (it) "作答结果：正确" else "作答结果：错误") }
        }
    }

    private fun buildAskStatusDelta(q: Question, baseContext: String): String? {
        val parts = mutableListOf<String>()
        val analysisLine = q.analysis?.takeIf { it.isNotBlank() }?.let { "现有解析：${it.take(1200)}" }
        if (analysisLine != null && !baseContext.contains(analysisLine)) parts += analysisLine
        if (_state.value.answered && !baseContext.contains("学生的作答：")) {
            val picked = _state.value.selected.sorted().joinToString("")
            parts += "学生的作答：${picked.ifBlank { _state.value.textInput.take(120) }}"
            _state.value.correct?.let { parts += if (it) "作答结果：正确" else "作答结果：错误" }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    private suspend fun resolveProvider(): LlmProvider {
        return providerDao.getPrimary()
            ?: providerDao.observeAll().first().firstOrNull { it.enabled }
            ?: error("尚未配置 AI 模型，请到「AI 模型」中添加")
    }

    private suspend fun resolveModelName(): String? =
        runCatching { resolveProvider().let { "${it.name} · ${it.model}" } }.getOrNull()

    // ------------------------------------------------------------------
    // 学习时长追踪（StudyDailyDuration）
    // ------------------------------------------------------------------

    fun flushDuration() {
        val now = clock()
        if (trackingPaused) {
            questionShownAt = now
            return
        }
        val delta = (now - questionShownAt).coerceAtLeast(0L)
        questionShownAt = now
        if (delta <= 0L) return
        pendingDurationMs += delta
        persistPendingDuration(now)
    }

    private fun persistPendingDuration(now: Long) {
        val delta = pendingDurationMs
        if (delta <= 0L) return
        pendingDurationMs = 0L
        val key = dayKey(now)
        scope.launch {
            runCatching { recordDao.addStudyDuration(key, delta, now) }
        }
    }

    fun pause() {
        flushDuration()
        trackingPaused = true
    }

    fun resume() {
        trackingPaused = false
        questionShownAt = clock()
    }

    private fun dayKey(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    // ------------------------------------------------------------------
    // 杂项
    // ------------------------------------------------------------------

    fun clearToast() {
        if (_state.value.toast != null) _state.value = _state.value.copy(toast = null)
    }

    private fun cancelTransientWork() {
        deepJob?.cancel()
        deepJob = null
        askJob?.cancel()
        askJob = null
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        deepJob?.cancel()
        askJob?.cancel()
        val now = clock()
        val delta = if (trackingPaused) 0L else (now - questionShownAt).coerceAtLeast(0L)
        questionShownAt = now
        pendingDurationMs += delta
        val toWrite = pendingDurationMs
        pendingDurationMs = 0L
        if (toWrite > 0L) {
            val key = dayKey(now)
            runBlocking {
                runCatching { recordDao.addStudyDuration(key, toWrite, now) }
            }
        }
        scope.cancel()
    }

    companion object {
        const val DEEP_SOLVE_MAX_TOKENS = 4096
        const val STREAK_GRACE_THRESHOLD = 10

        internal data class StreakState(
            val streak: Int = 0,
            val pausedStreak: Int = 0,
            val shieldCharge: Int = 0
        ) {
            val paused: Boolean get() = pausedStreak > 0
            val shieldReady: Boolean get() = streak >= STREAK_GRACE_THRESHOLD && shieldCharge >= STREAK_GRACE_THRESHOLD
        }

        internal fun advanceStreak(current: StreakState, correct: Boolean?): Pair<StreakState, Int?> = when (correct) {
            null -> current to null
            true -> {
                if (current.pausedStreak > 0) {
                    val next = current.pausedStreak + 1
                    StreakState(streak = next, pausedStreak = 0, shieldCharge = 1) to resolveStreakMilestone(next)
                } else {
                    val next = current.streak + 1
                    val nextCharge = (current.shieldCharge + 1).coerceAtMost(STREAK_GRACE_THRESHOLD)
                    StreakState(streak = next, pausedStreak = 0, shieldCharge = nextCharge) to resolveStreakMilestone(next)
                }
            }
            false -> {
                when {
                    current.pausedStreak > 0 -> StreakState() to null
                    current.streak >= STREAK_GRACE_THRESHOLD && current.shieldCharge >= STREAK_GRACE_THRESHOLD ->
                        StreakState(streak = 0, pausedStreak = current.streak, shieldCharge = 0) to null
                    else -> StreakState() to null
                }
            }
        }

        /** 连对里程碑：3 题、5 题及后续每逢 5 的倍数（10/15/...） */
        internal fun resolveStreakMilestone(streak: Int): Int? = when {
            streak == 3 -> 3
            streak >= 5 && streak % 5 == 0 -> streak
            else -> null
        }

        /** 鉴权 / 配置 / 参数类错误重试多少次都一样，立刻失败（省时也省钱） */
        internal fun isRetryable(e: Throwable): Boolean {
            val msg = e.message.orEmpty()
            if (msg.contains("尚未配置 AI 模型")) return false
            if (msg.contains("HTTP 401") || msg.contains("HTTP 403")) return false
            if (msg.contains("HTTP 400") || msg.contains("HTTP 404") || msg.contains("HTTP 422")) return false
            if (msg.contains("无效") && msg.contains("API Key")) return false
            if (msg.contains("Insufficient Balance") || msg.contains("insufficient_quota")) return false
            if (msg.contains("Authentication") || msg.contains("Unauthorized")) return false
            return true
        }

        internal fun buildAskMessages(
            baseContext: String,
            history: List<ChatTurn>,
            statusDelta: String? = null
        ): List<ChatMessage> = buildList {
            add(ChatMessage("system", Prompts.ASK_DEFAULT))
            if (history.isEmpty()) {
                add(ChatMessage("user", baseContext))
                return@buildList
            }
            history.forEachIndexed { idx, turn ->
                val role = if (turn.isUser) "user" else "assistant"
                val baseText = if (idx == 0 && turn.isUser) {
                    "$baseContext\n\n【学生提问】\n${turn.text}"
                } else {
                    turn.text
                }
                val finalText = if (idx == history.lastIndex && turn.isUser && !statusDelta.isNullOrBlank()) {
                    "$baseText\n\n【最新作答状态】\n$statusDelta"
                } else {
                    baseText
                }
                add(ChatMessage(role, finalText))
            }
        }

        /** 容错解析深度解题返回：先试 JSON，再按 Markdown「答案：X」首行解析 */
        internal fun parseDeepSolve(raw: String): DeepSolvePayload {
            val json = Json { ignoreUnknownKeys = true; isLenient = true }
            val cleaned = raw.trim()
                .removePrefix("```markdown").removePrefix("```md").removePrefix("```")
                .removeSuffix("```").trim()
            if (cleaned.isEmpty()) return DeepSolvePayload(null, null, null)

            val start = cleaned.indexOfFirst { it == '{' || it == '[' }
            val end = maxOf(cleaned.lastIndexOf('}'), cleaned.lastIndexOf(']'))
            if (start >= 0 && end > start) {
                val body = cleaned.substring(start, end + 1)
                runCatching { json.decodeFromString<DeepSolvePayload>(body) }
                    .getOrNull()
                    ?.takeIf { !it.analysis.isNullOrBlank() }
                    ?.let { return it }
                runCatching {
                    json.decodeFromString<DeepSolveBatchPayload>(body).results.firstOrNull()
                }.getOrNull()
                    ?.takeIf { !it.analysis.isNullOrBlank() }
                    ?.let { return it }
            }

            val lines = cleaned.lines()
            val answerRe = Regex("""^\s*(?:\*\*)?(?:最终)?答案(?:\*\*)?\s*[:：]\s*(.+)$""")
            var answer: String? = null
            var consumed = 0
            for ((idx, line) in lines.withIndex()) {
                if (line.isBlank()) {
                    if (answer != null) {
                        consumed = idx + 1
                        break
                    }
                    continue
                }
                val m = answerRe.find(line)
                if (m != null) {
                    answer = m.groupValues[1].trim().trim('*', ' ', '`', '。')
                    consumed = idx + 1
                    break
                }
                break
            }
            val body = lines.drop(consumed).joinToString("\n").trim().ifBlank { cleaned }
            return DeepSolvePayload(
                answer = answer?.takeIf { it.isNotBlank() },
                analysis = body.takeIf { it.isNotBlank() },
                confidence = null
            )
        }

        internal fun typeCn(t: QuestionType): String = when (t) {
            QuestionType.SINGLE -> "单选题"
            QuestionType.MULTIPLE -> "多选题"
            QuestionType.JUDGE -> "判断题"
            QuestionType.FILL -> "填空题"
            QuestionType.SHORT_ANSWER -> "简答题"
            QuestionType.TERM -> "名词解释题"
        }

        internal fun expectedKeys(q: Question, options: List<QuestionOption>): Set<String> {
            val raw = q.answer?.trim().orEmpty()
            if (raw.isEmpty()) return emptySet()
            if (q.type == QuestionType.JUDGE) {
                return JudgeOptions.letterFor(raw)?.let { setOf(it) } ?: emptySet()
            }
            val letters = raw.filter { it.uppercaseChar() in 'A'..'E' }
                .map { it.uppercaseChar().toString() }
                .toSet()
            if (letters.isNotEmpty()) return letters
            val normalized = StudyRepository.normalizeText(raw)
            return options.filter { StudyRepository.normalizeText(it.text) == normalized }.map { it.key }.toSet()
        }
    }
}
