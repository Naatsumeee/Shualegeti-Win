package com.examhelper.shua.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import com.examhelper.shua.data.db.GenerateJob
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.data.generate.Cost
import com.examhelper.shua.data.generate.GenerateMode
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.GlassIconButton
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors

private data class GenerateModeOption(
    val mode: GenerateMode,
    val label: String,
    val description: String
)

private val GENERATE_MODE_OPTIONS = listOf(
    GenerateModeOption(GenerateMode.MISSING_ONLY, "仅补缺失", "只处理缺少答案或解析的题目"),
    GenerateModeOption(GenerateMode.MINIMAL, "极简补全", "低推理强度，快速补齐"),
    GenerateModeOption(GenerateMode.REGENERATE_ALL, "全部重生成", "覆盖整个题库的答案与解析")
)

@Composable
fun GenerateAnswersDialog(
    container: AppContainer,
    bank: QuestionBank,
    onDismiss: () -> Unit
) {
    val extra = shuaColors
    val providers by container.db.providerDao().observeEnabled().collectAsState(initial = emptyList())
    val job by container.db.generateJobDao().observe(bank.id).collectAsState(initial = null)
    var mode by remember { mutableStateOf(GenerateMode.MISSING_ONLY) }
    var sanShengLiuBu by remember { mutableStateOf(false) }
    var actionNonce by remember { mutableIntStateOf(0) }

    val running = remember(job, actionNonce) {
        job?.stage == "RUNNING" || container.generateRunner.isRunning(bank.id)
    }
    val modelName = remember(providers) {
        (providers.firstOrNull { it.isPrimary } ?: providers.firstOrNull())?.model
    }

    fun startGeneration() {
        if (providers.isEmpty() || running) return
        container.generateRunner.start(
            bankId = bank.id,
            mode = mode,
            sanShengLiuBu = sanShengLiuBu && providers.size >= 2
        )
        actionNonce++
    }

    fun cancelGeneration() {
        if (!running) return
        container.generateRunner.cancel(bank.id)
        actionNonce++
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.width(700.dp).height(610.dp),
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
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "AI 补全答案",
                            style = serifTitle(20.sp, FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            "${bank.name} · ${bank.questionCount} 题",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    GlassIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "关闭",
                        onClick = onDismiss
                    )
                }
                HorizontalDivider(color = extra.creamLine)

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(
                            "生成范围",
                            style = MaterialTheme.typography.labelMedium,
                            color = extra.inkSoft
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GENERATE_MODE_OPTIONS.forEach { option ->
                                val selected = mode == option.mode
                                val shape = RoundedCornerShape(12.dp)
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clip(shape)
                                        .background(
                                            if (selected) extra.terracottaSoft.copy(alpha = 0.75f)
                                            else MaterialTheme.colorScheme.surface
                                        )
                                        .border(
                                            1.dp,
                                            if (selected) extra.terracotta.copy(alpha = 0.65f) else extra.creamLine,
                                            shape
                                        )
                                        .clickable(enabled = !running) { mode = option.mode }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        option.label,
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                        ),
                                        color = if (selected) extra.terracottaDeep else MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                    Text(
                                        option.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) extra.inkSoft else extra.inkFaint,
                                        minLines = 2,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    PaperCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        elevation = 0.dp
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(extra.terracottaSoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Filled.AutoAwesome,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = extra.terracottaDeep
                                    )
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "三省六部",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        "已启用 ${providers.size} 个模型 · 多模型交叉验证答案与解析",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = extra.inkFaint
                                    )
                                }
                                Switch(
                                    checked = sanShengLiuBu && providers.size >= 2,
                                    onCheckedChange = { sanShengLiuBu = it },
                                    enabled = !running && providers.size >= 2
                                )
                            }
                            Text(
                                if (providers.size >= 2) {
                                    "开启后由主模型与其他已启用模型交叉验证，耗时与 Token 消耗会相应增加。"
                                } else {
                                    "至少需要 2 个已启用模型才能开启交叉验证。"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (providers.size >= 2) extra.inkFaint else extra.amber
                            )
                        }
                    }

                    if (providers.isEmpty()) {
                        PaperCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            borderColor = extra.amber.copy(alpha = 0.45f),
                            elevation = 0.dp
                        ) {
                            Text(
                                "还没有启用的 AI 模型。请先到「AI 模型」中配置并启用至少一个模型。",
                                style = MaterialTheme.typography.bodySmall,
                                color = extra.amber,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }

                    GenerateProgressCard(job = job, modelName = modelName)
                }

                HorizontalDivider(color = extra.creamLine)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        if (running) "任务在后台运行，关闭窗口不会中断" else "共 ${bank.questionCount} 题",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.inkFaint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(
                        onClick = { cancelGeneration() },
                        enabled = running,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp)
                    ) { Text("取消", style = MaterialTheme.typography.labelMedium) }
                    Button(
                        onClick = { startGeneration() },
                        enabled = providers.isNotEmpty() && !running,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        if (running) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(if (running) "生成中…" else "开始生成", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun GenerateProgressCard(job: GenerateJob?, modelName: String?) {
    val extra = shuaColors
    val total = job?.total ?: 0
    val done = job?.done ?: 0
    val running = job?.stage == "RUNNING"
    val fraction = when {
        total > 0 -> (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        job?.stage == "DONE" -> 1f
        else -> 0f
    }
    val cost = job?.let {
        Cost.yuan(it.cacheHitTokens, it.cacheMissTokens, it.outputTokens, modelName)
    }
    val hitRate = job?.let { Cost.hitRateOrNull(it.cacheHitTokens, it.cacheMissTokens) }

    PaperCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        elevation = 0.dp
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "任务进度",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.weight(1f))
                if (job != null) {
                    SemanticChip(generateStageLabel(job.stage), generateStageTone(job.stage))
                }
            }

            if (job == null) {
                Text(
                    "尚未开始生成，选择模式后点击「开始生成」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.inkFaint
                )
                return@Column
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "已完成 $done/$total",
                    style = monoStyle(12.sp, FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "成功 ${job.ok} · 失败 ${job.fail}",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkSoft
                )
            }

            if (running && total == 0) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(3.dp)),
                    color = extra.terracotta,
                    trackColor = extra.ivorySunken
                )
            } else {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(3.dp)),
                    color = if (job.stage == "FAILED") extra.sage else extra.terracotta,
                    trackColor = extra.ivorySunken
                )
            }

            job.message?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.inkSoft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            job.errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    "错误：$message",
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.sage,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = extra.creamLine)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Token 用量", style = MaterialTheme.typography.labelSmall, color = extra.inkFaint)
                Spacer(Modifier.weight(1f))
                Text(
                    "命中 ${job.cacheHitTokens} · 未命中 ${job.cacheMissTokens} · 输出 ${job.outputTokens}",
                    style = monoStyle(11.sp),
                    color = extra.inkSoft,
                    maxLines = 1
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    if (hitRate != null) "缓存命中率 $hitRate%" else "缓存命中率 —",
                    style = MaterialTheme.typography.labelSmall,
                    color = extra.inkFaint
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (cost != null) "估算费用 ≈ ¥${Cost.format(cost)}" else "当前模型无内置定价",
                    style = monoStyle(11.sp, FontWeight.Medium),
                    color = if (cost != null) extra.terracottaDeep else extra.inkFaint
                )
            }
        }
    }
}

private fun generateStageLabel(stage: String): String = when (stage) {
    "RUNNING" -> "生成中"
    "DONE" -> "已完成"
    "FAILED" -> "失败"
    "CANCELED" -> "已取消"
    else -> stage
}

private fun generateStageTone(stage: String): ChipTone = when (stage) {
    "RUNNING" -> ChipTone.Brand
    "DONE" -> ChipTone.Verdant
    "FAILED" -> ChipTone.Sage
    "CANCELED" -> ChipTone.Amber
    else -> ChipTone.Neutral
}
