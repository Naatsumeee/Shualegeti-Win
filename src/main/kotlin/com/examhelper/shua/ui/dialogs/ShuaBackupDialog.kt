package com.examhelper.shua.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.export.QbkArchive
import com.examhelper.shua.data.export.ShuaArchive
import com.examhelper.shua.data.ingest.TextDecoder
import com.examhelper.shua.data.model.BankJsonImport
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.data.model.ShuaBankFile
import com.examhelper.shua.data.repo.LocalDataRepository
import com.examhelper.shua.ui.platform.DesktopFileDialogs
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.GlassIconButton
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import com.examhelper.shua.ui.workbench.BackupInitialAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val backupJson = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

private fun backupDateStamp(): String =
    SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(Date())

private fun safeFileNamePart(raw: String, fallback: String): String {
    val cleaned = raw.trim()
        .replace(Regex("""[\\/:*?"<>|]"""), "_")
        .trim('.', ' ')
        .take(60)
    return cleaned.ifBlank { fallback }
}

/** 从 `.qbk` 压缩包或 `.json` 文件解出题库与配图。 */
private fun decodeBankPackage(bytes: ByteArray, fallbackName: String): Pair<ShuaBankFile, Map<String, ByteArray>> {
    if (QbkArchive.isQbkZip(bytes)) {
        val parsed = QbkArchive.read(bytes, fallbackName = fallbackName)
        return parsed.bank to parsed.images
    }
    val text = TextDecoder.decode(bytes)
    val bank = runCatching {
        JsonCodec.json.decodeFromString<ShuaBankFile>(text)
    }.getOrElse {
        BankJsonImport.parse(text, fallbackName = fallbackName)
    }
    return bank to emptyMap()
}

/**
 * 导出单个题库：含配图时打包为 `.qbk`，无配图时导出纯 `.json`。
 * 用户取消文件选择时返回 `Result.success(null)`。
 */
suspend fun exportBankAsQbk(container: AppContainer, bankId: Long): Result<File?> = runCatching {
    val bankFile = container.bankRepo.exportBank(bankId) ?: error("题库不存在")
    val images = withContext(Dispatchers.IO) {
        bankFile.questions.asSequence()
            .flatMap { it.images.asSequence() }
            .distinct()
            .mapNotNull { name ->
                val file = container.imageStore.resolveFile(name) ?: return@mapNotNull null
                val data = runCatching { file.readBytes() }.getOrNull() ?: return@mapNotNull null
                if (data.isEmpty()) null else name to data
            }
            .toMap()
    }
    val target = DesktopFileDialogs.pickSaveFile(
        title = "导出题库",
        suggestedFileName = safeFileNamePart(bankFile.name, "题库"),
        extensions = listOf(if (images.isNotEmpty()) "qbk" else "json")
    ) ?: return@runCatching null
    val bankJson = backupJson.encodeToString(ShuaBankFile.serializer(), bankFile)
    val bankBytes = bankJson.toByteArray(Charsets.UTF_8)
    val bytes = if (images.isNotEmpty()) QbkArchive.build(bankBytes, images) else bankBytes
    withContext(Dispatchers.IO) {
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
    }
    target
}

/**
 * 导入 / 备份对话框：`.shua` 全量备份导出、带校验预览的恢复、`.qbk` 题库导入。
 */
@Composable
fun ShuaBackupDialog(
    container: AppContainer,
    banks: List<QuestionBank>,
    initialAction: BackupInitialAction?,
    onBankImported: (Long) -> Unit,
    onRestored: () -> Unit,
    onDismiss: () -> Unit
) {
    val extra = shuaColors
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var pendingRestoreName by remember { mutableStateOf<String?>(null) }
    var pendingRestoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var preview by remember { mutableStateOf<LocalDataRepository.RestorePreview?>(null) }

    fun launchTask(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                block()
            } catch (t: Throwable) {
                status = "操作失败：${t.message?.take(120) ?: "未知错误"}"
            } finally {
                busy = false
            }
        }
    }

    fun clearPendingRestore() {
        preview = null
        pendingRestoreBytes = null
        pendingRestoreName = null
    }

    fun pickShuaImport() {
        launchTask {
            val file = DesktopFileDialogs.pickOpenFile(
                title = "选择 .shua 备份包",
                extensions = listOf("shua")
            ) ?: return@launchTask
            val bytes = withContext(Dispatchers.IO) { file.readBytes() }
            val inspected = container.localDataRepo.inspectShuaPackageBytes(bytes)
            preview = inspected
            pendingRestoreBytes = bytes
            pendingRestoreName = file.name
            status = "已校验备份包，请确认预览后恢复"
        }
    }

    fun pickQbkImport() {
        launchTask {
            val file = DesktopFileDialogs.pickOpenFile(
                title = "导入 .qbk / .json 题库",
                extensions = listOf("qbk", "json")
            ) ?: return@launchTask
            val bytes = withContext(Dispatchers.IO) { file.readBytes() }
            val (bankFile, images) = withContext(Dispatchers.IO) {
                decodeBankPackage(bytes, file.nameWithoutExtension)
            }
            images.forEach { (name, data) ->
                val ext = name.substringAfterLast('.', "jpg")
                container.imageStore.saveBytes(data, ext = ext, preferredName = name)
            }
            val newId = container.bankRepo.importBankFile(bankFile)
            clearPendingRestore()
            status = "已导入「${bankFile.name}」共 ${bankFile.questions.size} 题"
            onBankImported(newId)
        }
    }

    fun exportShua() {
        launchTask {
            val target = DesktopFileDialogs.pickSaveFile(
                title = "导出 .shua 全量备份",
                suggestedFileName = ShuaArchive.suggestedFileName(backupDateStamp()),
                extensions = listOf("shua")
            ) ?: return@launchTask
            val summary = container.localDataRepo.exportShuaPackage(target)
            status = "已导出 ${summary.banks} 个题库 / ${summary.questions} 题 / ${summary.attempts} 条作答 → ${summary.fileName}"
        }
    }

    fun confirmRestore() {
        val bytes = pendingRestoreBytes ?: return
        val name = pendingRestoreName ?: "备份"
        launchTask {
            val summary = container.localDataRepo.importShuaPackageBytes(bytes)
            clearPendingRestore()
            status = "已从 $name 恢复：${summary.banks} 个题库 / ${summary.questions} 题 / ${summary.attempts} 条作答"
            onRestored()
        }
    }

    LaunchedEffect(initialAction) {
        when (initialAction) {
            BackupInitialAction.IMPORT_SHUA -> pickShuaImport()
            BackupInitialAction.IMPORT_QBK -> pickQbkImport()
            null -> Unit
        }
    }

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.width(740.dp).heightIn(min = 420.dp, max = 700.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, extra.creamLineStrong),
            shadowElevation = 24.dp
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "导入 / 备份",
                            style = serifTitle(20.sp, FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            "当前共 ${banks.size} 个题库 · .shua 全量备份与 .qbk 题库导入",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    GlassIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "关闭",
                        onClick = { if (!busy) onDismiss() }
                    )
                }
                HorizontalDivider(color = extra.creamLine)
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    status?.let { message ->
                        PaperCard(
                            modifier = Modifier.fillMaxWidth(),
                            container = extra.ivorySunken.copy(alpha = 0.7f),
                            borderColor = extra.terracotta.copy(alpha = 0.35f)
                        ) {
                            Text(
                                message,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    PaperCard(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "全量备份（.shua）",
                                    style = serifTitle(15.sp, FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                SemanticChip("题库 + 学习数据 + 主题", ChipTone.Brand)
                            }
                            Text(
                                "打包全部题库、作答记录、错题/收藏/斩题、知识库、配图与外观主题。恢复时会原子替换当前学习数据，AI 模型配置与软件偏好不受影响。",
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.inkSoft
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { exportShua() },
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("导出 .shua 备份")
                                }
                                OutlinedButton(
                                    onClick = { pickShuaImport() },
                                    enabled = !busy,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("选择 .shua 预览并恢复…")
                                }
                            }
                        }
                    }

                    preview?.let { p ->
                        PaperCard(
                            modifier = Modifier.fillMaxWidth(),
                            container = extra.terracottaSoft.copy(alpha = 0.35f),
                            borderColor = extra.terracotta.copy(alpha = 0.45f)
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
                                    Text(
                                        "恢复预览 · ${pendingRestoreName ?: "备份"}",
                                        style = serifTitle(15.sp, FontWeight.Medium),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    SemanticChip("校验通过", ChipTone.Verdant)
                                }
                                Text(
                                    if (p.exportedAtText.isNotBlank()) "导出时间：${p.exportedAtText}" else "导出时间：未知",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extra.inkFaint
                                )
                                RestorePreviewGrid(p)
                                Text(
                                    "确认后将覆盖当前全部题库与学习记录（AI 模型配置和外观偏好保留）。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extra.sage
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = { confirmRestore() },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                        modifier = Modifier.height(36.dp)
                                    ) { Text("确认恢复并覆盖") }
                                    OutlinedButton(
                                        onClick = { clearPendingRestore() },
                                        enabled = !busy,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                        modifier = Modifier.height(36.dp)
                                    ) { Text("取消") }
                                }
                            }
                        }
                    }

                    PaperCard(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "题库导入（.qbk / .json）",
                                style = serifTitle(15.sp, FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "导入单个题库及其配图。题库列表中每个题库的菜单也支持导出为 .qbk（含配图）或 .json。",
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.inkSoft
                            )
                            OutlinedButton(
                                onClick = { pickQbkImport() },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("导入 .qbk / .json 题库…")
                            }
                        }
                    }

                    if (busy) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = extra.terracotta
                            )
                            Text(
                                "处理中…",
                                style = MaterialTheme.typography.labelSmall,
                                color = extra.inkFaint
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RestorePreviewGrid(preview: LocalDataRepository.RestorePreview) {
    val extra = shuaColors
    val metrics = listOf(
        "题库" to preview.banks.toString(),
        "题目" to preview.questions.toString(),
        "作答" to preview.attempts.toString(),
        "错题" to preview.wrong.toString(),
        "收藏" to preview.favorites.toString(),
        "斩题" to preview.kills.toString(),
        "知识库" to preview.knowledgeBases.toString(),
        "知识点" to preview.knowledgeNodes.toString(),
        "配图" to preview.images.toString(),
        "主题" to if (preview.themeIncluded) "包含" else "无"
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        metrics.chunked(5).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                row.forEach { (label, value) ->
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.inkFaint,
                            maxLines = 1
                        )
                        Text(
                            value,
                            style = monoStyle(14.sp, FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
                repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}