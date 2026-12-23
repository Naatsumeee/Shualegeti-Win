package com.examhelper.shua.ui.dialogs

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.ImportJob
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.importjob.ImportJobPreview
import com.examhelper.shua.data.importjob.ImportOptions
import com.examhelper.shua.data.model.BankJsonImport
import com.examhelper.shua.data.model.ParsedQuestion
import com.examhelper.shua.data.parse.FailedChunk
import com.examhelper.shua.ui.platform.ClipboardPayload
import com.examhelper.shua.ui.platform.DesktopFileDialogs
import com.examhelper.shua.ui.platform.readClipboardPayload
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.FrostedDialog
import com.examhelper.shua.ui.theme.GlassIconButton
import com.examhelper.shua.ui.theme.Latex
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val IMPORT_EXTENSIONS = listOf(
    "pdf", "docx", "doc", "pptx", "ppt",
    "md", "markdown", "txt",
    "json", "qbk", "shua", "kbk",
    "png", "jpg", "jpeg", "webp", "bmp", "gif", "heic", "heif", "avif"
)

private val FAST_PATH_EXTENSIONS = setOf("json", "qbk", "shua", "kbk")

private const val FORMAT_PROMPT_TEMPLATE = """请将下面的题目整理为「刷了个题」标准 JSON 数组格式，仅输出 JSON：
[
  {
    "chapter": "章节名",
    "type": "SINGLE",
    "stem": "题干",
    "options": [{"label": "A", "text": "选项A"}, {"label": "B", "text": "选项B"}],
    "answer": "A",
    "analysis": "解析"
  }
]
type 可选：SINGLE / MULTIPLE / JUDGE / FILL / SHORT_ANSWER / TERM。"""

private val ACTIVE_IMPORT_STAGES = setOf("QUEUED", "INGEST", "PARSE")
private val RESUMABLE_IMPORT_STAGES = setOf("CANCELED", "FAILED")

@Composable
fun ImportDocumentDialog(
    container: AppContainer,
    initialFiles: List<File> = emptyList(),
    onInitialFilesConsumed: () -> Unit = {},
    onBankImported: (Long) -> Unit,
    onDismiss: () -> Unit,
    initialText: String = ""
) {
    val extra = shuaColors
    val scope = rememberCoroutineScope()
    val jobs by container.db.importJobDao().observeAll().collectAsState(initial = emptyList())
    val banks by container.bankRepo.observeBanks().collectAsState(initial = emptyList())
    val enabledProviders by container.db.providerDao().observeEnabled().collectAsState(initial = emptyList())

    var bankName by remember { mutableStateOf("") }
    var targetBankId by remember { mutableStateOf<Long?>(null) }
    var useLlm by remember { mutableStateOf(true) }
    var extractImages by remember { mutableStateOf(false) }
    var ocrConcurrency by remember { mutableIntStateOf(1) }
    var textExpanded by remember(initialText) { mutableStateOf(initialText.isNotBlank()) }
    var textDraft by remember(initialText) { mutableStateOf(initialText) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<ImportJobPreview?>(null) }
    var previewBankName by remember { mutableStateOf("") }
    var loadingPreviewId by remember { mutableStateOf<String?>(null) }
    var committing by remember { mutableStateOf(false) }
    var pendingFiles by remember { mutableStateOf<List<File>>(emptyList()) }

    fun stageFiles(files: List<File>) {
        val valid = files.filter { it.isFile }
        if (valid.isEmpty()) {
            error = "未找到可导入的本地文件"
            return
        }
        val existingKeys = pendingFiles.mapTo(mutableSetOf()) { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        val added = valid.filter { existingKeys.add(runCatching { it.canonicalPath }.getOrDefault(it.absolutePath)) }
        if (added.isNotEmpty()) {
            pendingFiles = pendingFiles + added
            error = null
            status = "已添加到待导入清单（共 ${pendingFiles.size} 个文件），确认参数后点击「开始导入」"
        } else {
            status = "文件已在待导入清单中"
        }
    }

    fun copyFormatPrompt() {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(FORMAT_PROMPT_TEMPLATE), null)
        }.onSuccess {
            error = null
            status = "已复制 AI 格式化提示词到剪贴板"
        }.onFailure {
            error = "复制失败：${it.message?.take(100) ?: "未知错误"}"
        }
    }

    fun currentOptions() = ImportOptions(
        useLlm = useLlm,
        extractImages = extractImages,
        bankNameOverride = bankName.trim(),
        targetBankId = targetBankId,
        ocrConcurrency = ocrConcurrency.coerceIn(1, 4)
    )

    suspend fun enqueueFilesNow(files: List<File>): Boolean {
        val valid = files.filter { it.isFile }
        if (valid.isEmpty()) {
            error = "未找到可导入的本地文件"
            status = null
            return false
        }
        busy = true
        error = null
        status = null
        val fastPath = valid.filter { it.extension.lowercase() in FAST_PATH_EXTENSIONS }
        val pipelineFiles = valid.filterNot { it.extension.lowercase() in FAST_PATH_EXTENSIONS }
        val notes = mutableListOf<String>()
        var importedBankId: Long? = null

        for (file in fastPath) {
            val ext = file.extension.lowercase()
            when (ext) {
                "json" -> {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val parsed = BankJsonImport.parse(
                                raw = file.readText(Charsets.UTF_8),
                                fallbackName = bankName.trim().ifBlank { file.nameWithoutExtension }
                            )
                            val renamed = if (bankName.trim().isNotBlank()) parsed.copy(name = bankName.trim()) else parsed
                            container.bankRepo.importBankFile(renamed)
                        }
                    }
                    res.onSuccess { bid ->
                        importedBankId = bid
                        notes += "JSON 极速入库：${file.name}"
                    }.onFailure {
                        error = "JSON 导入失败（${file.name}）：${it.message?.take(140) ?: "格式无效"}"
                    }
                }
                "qbk" -> {
                    val res = withContext(Dispatchers.IO) {
                        runCatching { container.localDataRepo.importShuaPackageBytes(file.readBytes()) }
                    }
                    res.onSuccess {
                        notes += "QBK 极速入库：${file.name}"
                    }.onFailure {
                        error = "QBK 导入失败（${file.name}）：${it.message?.take(140) ?: "格式无效"}"
                    }
                }
                "shua" -> {
                    notes += "检测到全量备份 ${file.name}，请点击左栏「备份与互通」预览并恢复"
                }
                "kbk" -> {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            container.knowledgeRepo.importKbkBytes(
                                bytes = file.readBytes(),
                                imageStore = container.kbImageStore,
                                fallbackName = file.name
                            )
                        }
                    }
                    res.onSuccess {
                        notes += "KBK 极速入库：${file.name}"
                    }.onFailure {
                        error = "KBK 导入失败（${file.name}）：${it.message?.take(140) ?: "格式无效"}"
                    }
                }
            }
        }

        if (pipelineFiles.isNotEmpty()) {
            val result = withContext(Dispatchers.IO) {
                runCatching { container.importRunner.enqueueFiles(pipelineFiles, currentOptions()) }
            }
            result.onSuccess { ids ->
                notes += "已加入解析队列（${ids.size} 个任务）"
            }.onFailure { throwable ->
                error = "加入导入队列失败：${throwable.message?.take(160) ?: "未知错误"}"
            }
        }
        busy = false
        if (notes.isNotEmpty()) status = notes.joinToString("；")
        if (importedBankId != null && pipelineFiles.isEmpty()) {
            onBankImported(importedBankId!!)
        }
        return notes.isNotEmpty()
    }

    fun pickFiles() {
        if (busy) return
        scope.launch {
            error = null
            val files = runCatching {
                DesktopFileDialogs.pickOpenFiles(
                    title = "选择要导入的文档",
                    extensions = IMPORT_EXTENSIONS
                )
            }.onFailure {
                error = "打开文件选择器失败：${it.message?.take(120) ?: "未知错误"}"
            }.getOrNull().orEmpty()
            if (files.isNotEmpty()) stageFiles(files)
        }
    }

    fun pasteClipboard() {
        if (busy) return
        scope.launch {
            error = null
            val payload = withContext(Dispatchers.IO) {
                readClipboardPayload(container.storage.importsDir)
            }
            when (payload) {
                is ClipboardPayload.ImageFile -> stageFiles(listOf(payload.file))
                is ClipboardPayload.Files -> {
                    if (payload.files.isNotEmpty()) stageFiles(payload.files)
                    else error = "剪贴板中没有可导入的文件"
                }
                is ClipboardPayload.Text -> {
                    if (payload.text.isNotBlank()) {
                        textDraft = payload.text
                        textExpanded = true
                        status = "已粘贴剪贴板文本，可编辑后点击「导入文本」"
                    } else {
                        error = "剪贴板中的文本为空"
                    }
                }
                ClipboardPayload.Empty -> error = "剪贴板中没有可导入的图片、文件或文本"
            }
        }
    }

    fun importTextNow() {
        val text = textDraft
        if (busy || text.isBlank()) return
        scope.launch {
            busy = true
            error = null
            status = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    container.importRunner.enqueueText(
                        name = "粘贴文档",
                        text = text,
                        options = currentOptions()
                    )
                }
            }
            busy = false
            result.onSuccess {
                textDraft = ""
                textExpanded = false
                status = "已加入导入队列"
            }.onFailure {
                error = "导入文本失败：${it.message?.take(160) ?: "未知错误"}"
            }
        }
    }

    fun openPreview(jobId: String) {
        if (loadingPreviewId != null) return
        loadingPreviewId = jobId
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { container.importRunner.loadJobPreview(jobId) }
            }
            loadingPreviewId = null
            result.onSuccess { loaded ->
                preview = loaded
                previewBankName = loaded.job.bankName
            }.onFailure {
                error = "加载预览失败：${it.message?.take(160) ?: "未知错误"}"
            }
        }
    }

    fun confirmImport() {
        val current = preview ?: return
        if (committing) return
        committing = true
        error = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    container.importRunner.commitJob(
                        jobId = current.job.id,
                        bankName = previewBankName.trim().ifBlank { current.job.bankName },
                        selectedQuestions = current.questions
                    )
                }
            }
            committing = false
            result.onSuccess { bankId ->
                preview = null
                status = "已入库，共 ${current.questions.size} 题"
                onBankImported(bankId)
            }.onFailure {
                error = "入库失败：${it.message?.take(180) ?: "未知错误"}"
            }
        }
    }

    fun deleteJob(jobId: String) {
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { container.importRunner.deleteJob(jobId) }
            }
            result.onFailure {
                error = "删除任务失败：${it.message?.take(160) ?: "未知错误"}"
            }
            if (preview?.job?.id == jobId) preview = null
        }
    }

    LaunchedEffect(initialFiles) {
        if (initialFiles.isNotEmpty()) {
            stageFiles(initialFiles)
            onInitialFilesConsumed()
        }
    }

    FrostedDialog(
        onDismissRequest = { if (!committing) onDismiss() },
        modifier = Modifier.width(980.dp).height(760.dp),
        shape = RoundedCornerShape(22.dp)
    ) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "导入文档",
                            style = serifTitle(20.sp, FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            if (preview == null) {
                                "PDF / Word / PPTX / Markdown / 文本 / 图片 · 任务后台运行，可取消与续跑"
                            } else {
                                "核对解析报告与题目预览后确认入库"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    (error ?: status)?.let { message ->
                        Text(
                            message,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (error != null) extra.sage else extra.terracotta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(300.dp)
                        )
                    }
                    GlassIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "关闭",
                        onClick = { if (!committing) onDismiss() }
                    )
                }
                HorizontalDivider(color = extra.creamLine)
                val loadedPreview = preview
                if (loadedPreview != null) {
                    ImportPreviewBody(
                        preview = loadedPreview,
                        bankName = previewBankName,
                        targetBank = banks.firstOrNull { it.id == loadedPreview.job.targetBankId },
                        committing = committing,
                        onBankNameChange = { previewBankName = it.take(80) },
                        onBack = { if (!committing) preview = null },
                        onConfirm = { confirmImport() },
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                } else {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        PaperCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            container = MaterialTheme.colorScheme.surface,
                            borderColor = extra.terracotta.copy(alpha = 0.35f),
                            elevation = 0.dp,
                            onClick = { pickFiles() }
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(extra.terracottaSoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Filled.UploadFile,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                        tint = extra.terracottaDeep
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        "拖拽 PDF / Word / PPT / Markdown / 图片到这里，或点击选择文件",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        "支持一次选择多个文件；也可直接粘贴剪贴板图片、文件或文本",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = extra.inkFaint
                                    )
                                }
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { pickFiles() },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("选择文件(多选)", style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedButton(
                                onClick = { pasteClipboard() },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("粘贴剪贴板 (Ctrl+V)", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = { textExpanded = !textExpanded },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Icon(
                                    if (textExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("直接粘贴文本", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = { copyFormatPrompt() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text("复制 AI 格式化提示词", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        if (useLlm && enabledProviders.isEmpty()) {
                            PaperCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                container = extra.amberSoft,
                                borderColor = extra.amber.copy(alpha = 0.55f),
                                elevation = 0.dp
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        "尚未配置启用的 AI 模型，文档解析将自动回退离线正则或可先切为离线模式。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedButton(
                                        onClick = { useLlm = false },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                        modifier = Modifier.height(30.dp)
                                    ) {
                                        Text("切为离线正则", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }

                        if (pendingFiles.isNotEmpty()) {
                            PaperCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                borderColor = extra.terracotta.copy(alpha = 0.45f),
                                elevation = 0.dp
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "待导入清单（${pendingFiles.size}）",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.weight(1f))
                                        TextButton(onClick = { pendingFiles = emptyList() }) {
                                            Text("清空", style = MaterialTheme.typography.labelSmall)
                                        }
                                        Spacer(Modifier.width(6.dp))
                                        Button(
                                            onClick = {
                                                val toRun = pendingFiles
                                                scope.launch {
                                                    if (enqueueFilesNow(toRun)) pendingFiles = emptyList()
                                                }
                                            },
                                            enabled = !busy,
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                            modifier = Modifier.height(32.dp)
                                        ) {
                                            Text(if (busy) "正在入队…" else "开始导入 (${pendingFiles.size})", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                    pendingFiles.forEach { file ->
                                        val isFast = file.extension.lowercase() in FAST_PATH_EXTENSIONS
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            SemanticChip(
                                                if (isFast) "极速直入" else "OCR/解析",
                                                if (isFast) ChipTone.Verdant else ChipTone.Brand
                                            )
                                            Text(
                                                file.name,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                "${(file.length() / 1024L).coerceAtLeast(1L)} KB",
                                                style = monoStyle(11.sp),
                                                color = extra.inkFaint
                                            )
                                            TextButton(
                                                onClick = { pendingFiles = pendingFiles.filterNot { it.absolutePath == file.absolutePath } },
                                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                                modifier = Modifier.height(26.dp)
                                            ) {
                                                Text("移除", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (textExpanded) {
                            PaperCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                elevation = 0.dp
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "直接粘贴文本",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.weight(1f))
                                        Text("${textDraft.length} 字", style = monoStyle(11.sp), color = extra.inkFaint)
                                    }
                                    OutlinedTextField(
                                        value = textDraft,
                                        onValueChange = { textDraft = it },
                                        modifier = Modifier.fillMaxWidth(),
                                        placeholder = { Text("粘贴题目文本或 Markdown；支持章节标题与答案表") },
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        minLines = 4,
                                        maxLines = 8,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            "题库名称留空时使用「粘贴文档」",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = extra.inkFaint,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Button(
                                            onClick = { importTextNow() },
                                            enabled = !busy && textDraft.isNotBlank(),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                            modifier = Modifier.height(34.dp)
                                        ) { Text("导入文本", style = MaterialTheme.typography.labelMedium) }
                                    }
                                }
                            }
                        }

                        ImportOptionsCard(
                            banks = banks.filter { !it.isGroup },
                            bankName = bankName,
                            targetBankId = targetBankId,
                            useLlm = useLlm,
                            extractImages = extractImages,
                            ocrConcurrency = ocrConcurrency,
                            enabledProviderCount = enabledProviders.size,
                            onBankNameChange = { bankName = it.take(80) },
                            onTargetBankChange = { targetBankId = it },
                            onUseLlmChange = { useLlm = it },
                            onExtractImagesChange = { extractImages = it },
                            onOcrConcurrencyChange = { ocrConcurrency = it.coerceIn(1, 4) }
                        )

                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "导入队列",
                                style = serifTitle(16.sp, FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text("${jobs.size} 个任务", style = monoStyle(11.sp), color = extra.inkFaint)
                            Spacer(Modifier.weight(1f))
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = extra.terracotta
                                )
                                Text("处理中…", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                            }
                        }

                        if (jobs.isEmpty()) {
                            PaperCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                elevation = 0.dp
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        "还没有导入任务",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = extra.inkSoft
                                    )
                                    Text(
                                        "拖入文件、点击选择文件，或从剪贴板粘贴即可开始",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = extra.inkFaint
                                    )
                                }
                            }
                        } else {
                            jobs.take(20).forEach { job ->
                                ImportJobCard(
                                    job = job,
                                    loadingPreview = loadingPreviewId == job.id,
                                    onPreview = { openPreview(job.id) },
                                    onCancel = {
                                        container.importRunner.cancelJob(job.id)
                                        status = "已请求取消任务"
                                    },
                                    onResume = {
                                        container.importRunner.resumeJob(job.id)
                                        status = "已请求继续导入"
                                    },
                                    onDelete = { deleteJob(job.id) }
                                )
                            }
                            if (jobs.size > 20) {
                                Text(
                                    "仅显示最近 20 条任务，共 ${jobs.size} 条",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extra.inkFaint,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)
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
private fun ImportOptionsCard(
    banks: List<QuestionBank>,
    bankName: String,
    targetBankId: Long?,
    useLlm: Boolean,
    extractImages: Boolean,
    ocrConcurrency: Int,
    enabledProviderCount: Int,
    onBankNameChange: (String) -> Unit,
    onTargetBankChange: (Long?) -> Unit,
    onUseLlmChange: (Boolean) -> Unit,
    onExtractImagesChange: (Boolean) -> Unit,
    onOcrConcurrencyChange: (Int) -> Unit
) {
    val extra = shuaColors
    val selectedBank = banks.firstOrNull { it.id == targetBankId }
    var bankMenuOpen by remember { mutableStateOf(false) }

    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        elevation = 0.dp
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                OutlinedTextField(
                    value = bankName,
                    onValueChange = onBankNameChange,
                    modifier = Modifier.weight(1f),
                    enabled = targetBankId == null,
                    label = { Text("题库名称（可选）") },
                    placeholder = { Text("留空按文件名") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall,
                    shape = RoundedCornerShape(10.dp)
                )
                Column(Modifier.width(250.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("追加到已有题库", style = MaterialTheme.typography.labelSmall, color = extra.inkSoft)
                    Box {
                        OutlinedButton(
                            onClick = { bankMenuOpen = true },
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                selectedBank?.name ?: "新建题库",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        DropdownMenu(
                            expanded = bankMenuOpen,
                            onDismissRequest = { bankMenuOpen = false },
                            modifier = Modifier.width(280.dp)
                        ) {
                            DropdownMenuItem(
                                text = { Text("新建题库", style = MaterialTheme.typography.bodySmall) },
                                onClick = {
                                    bankMenuOpen = false
                                    onTargetBankChange(null)
                                }
                            )
                            banks.forEach { bank ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "${bank.name}（${bank.questionCount} 题）",
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    onClick = {
                                        bankMenuOpen = false
                                        onTargetBankChange(bank.id)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("解析方式", style = MaterialTheme.typography.labelSmall, color = extra.inkSoft)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OptionPill("AI 智能解析", selected = useLlm) { onUseLlmChange(true) }
                        OptionPill("离线正则", selected = !useLlm) { onUseLlmChange(false) }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("OCR 并发档位", style = MaterialTheme.typography.labelSmall, color = extra.inkSoft)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (1..4).forEach { lane ->
                            OptionPill(
                                text = lane.toString(),
                                selected = ocrConcurrency == lane,
                                modifier = Modifier.width(34.dp)
                            ) { onOcrConcurrencyChange(lane) }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("同时提取配图", style = MaterialTheme.typography.labelSmall, color = extra.inkSoft)
                    Switch(
                        checked = extractImages,
                        onCheckedChange = onExtractImagesChange,
                        modifier = Modifier.height(30.dp)
                    )
                }
                Spacer(Modifier.weight(1f))
            }

            Text(
                when {
                    !useLlm -> "离线正则 · 不消耗 Token，适合结构化文本"
                    enabledProviderCount == 0 -> "当前未启用 AI 模型，任务会自动回退离线正则"
                    else -> "AI 智能解析 · 已启用 $enabledProviderCount 个模型"
                },
                style = MaterialTheme.typography.labelSmall,
                color = extra.inkFaint
            )
        }
    }
}

@Composable
private fun OptionPill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier
            .height(30.dp)
            .clip(shape)
            .background(if (selected) extra.terracotta else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .border(1.dp, if (selected) extra.terracotta else extra.creamLine, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
private fun ImportJobCard(
    job: ImportJob,
    loadingPreview: Boolean,
    onPreview: () -> Unit,
    onCancel: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit
) {
    val extra = shuaColors
    val total = job.totalUnits.coerceAtLeast(0)
    val done = job.doneUnits.coerceIn(0, maxOf(total, job.doneUnits.coerceAtLeast(0)))
    val fraction = when {
        total > 0 -> (job.doneUnits.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        job.stage == "READY" || job.stage == "DONE" -> 1f
        else -> 0f
    }
    val active = job.stage in ACTIVE_IMPORT_STAGES
    val streamPreview = job.streamTail
        ?.replace(Regex("""\s+"""), " ")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        elevation = 0.dp
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SemanticChip(stageLabel(job.stage), stageTone(job.stage))
                Column(Modifier.weight(1f)) {
                    Text(
                        job.bankName.ifBlank { job.sourceName },
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        job.sourceName,
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    "已完成 $done/$total",
                    style = monoStyle(11.sp, FontWeight.Medium),
                    color = extra.inkSoft,
                    maxLines = 1
                )
            }

            if (active && total == 0) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = extra.terracotta,
                    trackColor = extra.ivorySunken
                )
            } else {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = if (job.stage == "FAILED") extra.sage else extra.terracotta,
                    trackColor = extra.ivorySunken
                )
            }

            job.message?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkSoft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (streamPreview != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(extra.ivorySunken)
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Text(
                        streamPreview.takeLast(240),
                        style = monoStyle(11.sp),
                        color = extra.inkSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            job.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    "错误：$message",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.sage,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                if (active) {
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp)
                    ) { Text("取消", style = MaterialTheme.typography.labelMedium) }
                }
                if (job.stage in RESUMABLE_IMPORT_STAGES) {
                    TextButton(
                        onClick = onResume,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp)
                    ) { Text("续跑", style = MaterialTheme.typography.labelMedium) }
                }
                if (job.stage == "READY") {
                    Button(
                        onClick = onPreview,
                        enabled = !loadingPreview,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        if (loadingPreview) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("预览并入库", style = MaterialTheme.typography.labelMedium)
                    }
                }
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("删除", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun ImportPreviewBody(
    preview: ImportJobPreview,
    bankName: String,
    targetBank: QuestionBank?,
    committing: Boolean,
    onBankNameChange: (String) -> Unit,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val report = preview.report
    val failedChunks = report?.failedChunks.orEmpty()
    val missingAnswers = report?.missingAnswers.orEmpty()
    val job = preview.job

    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onBack,
                enabled = !committing,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp)
            ) { Text("返回队列", style = MaterialTheme.typography.labelMedium) }
            Column(Modifier.weight(1f)) {
                Text(
                    "预览与入库",
                    style = serifTitle(17.sp, FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    "${job.sourceName} · ${job.bankName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        HorizontalDivider(color = extra.creamLine)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricTile("总题数", preview.questions.size.toString(), Modifier.weight(1f))
                    MetricTile(
                        "缺少答案",
                        missingAnswers.size.toString(),
                        Modifier.weight(1f),
                        valueColor = if (missingAnswers.isEmpty()) extra.verdant else extra.amber
                    )
                    MetricTile(
                        "失败分块",
                        failedChunks.size.toString(),
                        Modifier.weight(1f),
                        valueColor = if (failedChunks.isEmpty()) extra.verdant else extra.sage
                    )
                }
            }

            item {
                PaperCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    elevation = 0.dp
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = bankName,
                            onValueChange = onBankNameChange,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !committing && targetBank == null,
                            label = {
                                Text(if (targetBank == null) "入库题库名称" else "题库名称（追加模式不修改）")
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            shape = RoundedCornerShape(10.dp)
                        )
                        Text(
                            if (targetBank != null) {
                                "将追加到已有题库「${targetBank.name}」"
                            } else {
                                "确认后将新建题库并导入 ${preview.questions.size} 道题"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.inkFaint
                        )
                    }
                }
            }

            if (preview.chapterCounts.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("章节分布", style = MaterialTheme.typography.labelMedium, color = extra.inkSoft)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            preview.chapterCounts.forEach { (chapter, count) ->
                                SemanticChip("$chapter · $count 题", ChipTone.Neutral)
                            }
                        }
                    }
                }
            }

            if (failedChunks.isNotEmpty()) {
                item {
                    PaperCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        borderColor = extra.sage.copy(alpha = 0.4f),
                        elevation = 0.dp
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "失败分块（${failedChunks.size}）",
                                style = MaterialTheme.typography.labelLarge,
                                color = extra.sage
                            )
                            failedChunks.forEach { chunk ->
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "分块 #${chunk.chunkIndex + 1} · ${chunkPageLabel(chunk)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        chunk.reason,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.inkSoft,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (missingAnswers.isNotEmpty()) {
                item {
                    PaperCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        borderColor = extra.amber.copy(alpha = 0.4f),
                        elevation = 0.dp
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                "缺少答案（${missingAnswers.size}）",
                                style = MaterialTheme.typography.labelLarge,
                                color = extra.amber
                            )
                            missingAnswers.take(5).forEach { missing ->
                                val location = buildList {
                                    missing.number?.let { add("第 $it 题") }
                                    missing.chapter?.takeIf { it.isNotBlank() }?.let(::add)
                                    if (missing.pages.isNotEmpty()) add("第 ${missing.pages.joinToString(",")} 页")
                                }.joinToString(" · ").ifBlank { "未编号" }
                                Text(
                                    "$location：${missing.stemPreview}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.inkSoft,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (missingAnswers.size > 5) {
                                Text(
                                    "另有 ${missingAnswers.size - 5} 条缺少答案",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extra.inkFaint
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    "题目预览（${preview.questions.size}）",
                    style = serifTitle(15.sp, FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (preview.questions.isEmpty()) {
                item {
                    PaperCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        elevation = 0.dp
                    ) {
                        Text(
                            "未解析到题目，请返回队列检查源文件或切换解析方式后重新导入。",
                            style = MaterialTheme.typography.bodySmall,
                            color = extra.sage,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                itemsIndexed(preview.questions) { index, question ->
                    QuestionPreviewCard(index + 1, question)
                }
            }
        }

        HorizontalDivider(color = extra.creamLine)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                if (job.targetBankId != null) "追加模式" else "新建题库",
                style = MaterialTheme.typography.labelSmall,
                color = extra.inkFaint,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = onBack,
                enabled = !committing,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) { Text("返回") }
            Button(
                onClick = onConfirm,
                enabled = !committing && preview.questions.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) {
                if (committing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text("确认入库", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val extra = shuaColors
    PaperCard(modifier = modifier, shape = RoundedCornerShape(12.dp), elevation = 0.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
            Text(value, style = monoStyle(18.sp, FontWeight.SemiBold), color = valueColor)
        }
    }
}

@Composable
private fun QuestionPreviewCard(number: Int, question: ParsedQuestion) {
    val extra = shuaColors
    val hasAnswer = !question.answer.isNullOrBlank()
    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        elevation = 0.dp
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("#$number", style = monoStyle(11.sp, FontWeight.SemiBold), color = extra.terracottaDeep)
                SemanticChip(questionTypeLabel(question.type), if (hasAnswer) ChipTone.Brand else ChipTone.Sage)
                if (question.images.isNotEmpty()) {
                    SemanticChip("配图 ${question.images.size}", ChipTone.Amber)
                }
                Text(
                    question.chapter?.takeIf { it.isNotBlank() } ?: "未分章",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                question.sourcePage?.let { page ->
                    Text("P$page", style = monoStyle(10.sp), color = extra.inkFaint)
                }
            }

            question.sharedStem?.takeIf { it.isNotBlank() }?.let { shared ->
                Latex.LatexText(
                    text = shared,
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.inkSoft
                )
            }
            Latex.LatexText(
                text = question.stem.ifBlank { "（空题干）" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            question.options.forEach { option ->
                Latex.LatexText(
                    text = "${option.key}. ${option.text}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }

            HorizontalDivider(color = extra.creamLine)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text("答案", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                Latex.LatexText(
                    text = question.answer?.takeIf { it.isNotBlank() } ?: "（缺失）",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hasAnswer) extra.verdant else extra.sage,
                    modifier = Modifier.weight(1f)
                )
            }
            question.analysis?.takeIf { it.isNotBlank() }?.let { analysis ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text("解析", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                    Latex.LatexText(
                        text = analysis,
                        style = MaterialTheme.typography.bodySmall,
                        color = extra.inkSoft,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

private fun stageLabel(stage: String): String = when (stage) {
    "QUEUED" -> "排队中"
    "INGEST" -> "提取文档"
    "PARSE" -> "解析题目"
    "READY" -> "待预览"
    "DONE" -> "已入库"
    "FAILED" -> "失败"
    "CANCELED" -> "已取消"
    else -> stage
}

private fun stageTone(stage: String): ChipTone = when (stage) {
    "READY" -> ChipTone.Brand
    "DONE" -> ChipTone.Verdant
    "FAILED" -> ChipTone.Sage
    "CANCELED" -> ChipTone.Amber
    else -> ChipTone.Neutral
}

private fun chunkPageLabel(chunk: FailedChunk): String {
    val from = chunk.pageFrom
    val to = chunk.pageTo
    return when {
        from != null && to != null && from != to -> "第 $from–$to 页"
        from != null -> "第 $from 页"
        to != null -> "第 $to 页"
        else -> "页码未知"
    }
}

private fun questionTypeLabel(type: QuestionType): String = when (type) {
    QuestionType.SINGLE -> "单选"
    QuestionType.MULTIPLE -> "多选"
    QuestionType.JUDGE -> "判断"
    QuestionType.FILL -> "填空"
    QuestionType.SHORT_ANSWER -> "简答"
    QuestionType.TERM -> "名词解释"
}
