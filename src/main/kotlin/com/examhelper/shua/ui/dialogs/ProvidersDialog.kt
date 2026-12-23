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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import com.examhelper.shua.data.db.LlmProvider
import com.examhelper.shua.data.llm.LlmClient
import com.examhelper.shua.data.llm.ReasoningEffort
import com.examhelper.shua.ui.theme.ChipTone
import com.examhelper.shua.ui.theme.GlassIconButton
import com.examhelper.shua.ui.theme.PaperCard
import com.examhelper.shua.ui.theme.SemanticChip
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private enum class ProviderTemplate(
    val label: String,
    val providerName: String,
    val baseUrl: String,
    val model: String,
    val openCodeHeaderEnabled: Boolean = false
) {
    DEEPSEEK("DeepSeek", "DeepSeek", "https://api.deepseek.com", "deepseek-chat"),
    OPENCODE("OpenCode", "OpenCode Go", "https://opencode.ai/zen/go/v1", "deepseek-v4.1-flash", openCodeHeaderEnabled = true),
    OPENAI("OpenAI", "OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    OPENROUTER("OpenRouter", "OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    CUSTOM("自定义", "自定义模型", "", "")
}

private data class ProviderDraft(
    val id: Long = 0L,
    val name: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val enabled: Boolean = true,
    val isPrimary: Boolean = false,
    val openCodeHeaderEnabled: Boolean = false,
    val openCodeUserAgent: String = "",
    val requestParamsJson: String = ""
)

private fun LlmProvider.toDraft(): ProviderDraft = ProviderDraft(
    id = id,
    name = name,
    baseUrl = baseUrl,
    apiKey = apiKey,
    model = model,
    enabled = enabled,
    isPrimary = isPrimary,
    openCodeHeaderEnabled = openCodeHeaderEnabled,
    openCodeUserAgent = openCodeUserAgent.orEmpty(),
    requestParamsJson = requestParamsJson.orEmpty()
)

private fun ProviderDraft.toEntity(existing: LlmProvider?): LlmProvider {
    val base = existing ?: LlmProvider(name = "", baseUrl = "", apiKey = "", model = "")
    return base.copy(
        name = name.trim(),
        baseUrl = baseUrl.trim(),
        apiKey = apiKey.trim(),
        model = model.trim(),
        enabled = enabled,
        isPrimary = isPrimary,
        openCodeHeaderEnabled = openCodeHeaderEnabled,
        openCodeUserAgent = openCodeUserAgent.trim().takeIf { it.isNotEmpty() },
        requestParamsJson = requestParamsJson.trim().takeIf { it.isNotEmpty() }
    )
}

private fun existingTemperature(providers: List<LlmProvider>, id: Long): Float =
    providers.firstOrNull { it.id == id }?.temperature ?: 0.2f

/**
 * AI 模型工作台：供应商 CRUD、连接测试、全局思考强度与自定义解析/答题提示词。
 */
@Composable
fun ProvidersDialog(
    container: AppContainer,
    onProviderChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val extra = shuaColors
    val scope = rememberCoroutineScope()
    val providers by container.db.providerDao().observeAll().collectAsState(initial = emptyList())
    val settings by container.settings.settings.collectAsState()

    var selectedId by remember { mutableStateOf<Long?>(null) }
    var draft by remember { mutableStateOf<ProviderDraft?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf<Boolean?>(null) }
    var deleteArmedId by remember { mutableStateOf<Long?>(null) }

    var parsePrompt by remember(settings.customParsePrompt) { mutableStateOf(settings.customParsePrompt) }
    var answerPrompt by remember(settings.customAnswerPrompt) { mutableStateOf(settings.customAnswerPrompt) }

    fun selectProvider(provider: LlmProvider) {
        selectedId = provider.id
        draft = provider.toDraft()
        deleteArmedId = null
        testMessage = null
        testOk = null
        status = null
    }

    LaunchedEffect(providers) {
        if (providers.isEmpty()) {
            if (draft?.id != 0L) {
                selectedId = null
                draft = null
            }
            return@LaunchedEffect
        }
        if (selectedId == null && draft == null) {
            val initial = providers.firstOrNull { it.isPrimary } ?: providers.first()
            selectedId = initial.id
            draft = initial.toDraft()
        } else {
            val currentId = draft?.id ?: 0L
            if (currentId > 0L && providers.none { it.id == currentId }) {
                val next = providers.firstOrNull { it.isPrimary } ?: providers.first()
                selectedId = next.id
                draft = next.toDraft()
            }
        }
    }

    fun startNew(template: ProviderTemplate) {
        selectedId = null
        deleteArmedId = null
        testMessage = null
        testOk = null
        status = null
        draft = ProviderDraft(
            id = 0L,
            name = template.providerName,
            baseUrl = template.baseUrl,
            apiKey = "",
            model = template.model,
            requestParamsJson = if (template.model.isNotBlank()) {
                LlmClient.defaultRequestParamsTemplate(template.model)
            } else {
                ""
            }
        )
    }

    fun applyTemplate(template: ProviderTemplate, current: ProviderDraft) {
        val next = current.copy(
            name = template.providerName,
            baseUrl = template.baseUrl,
            apiKey = if (current.id == 0L || current.apiKey.isBlank()) current.apiKey else "",
            model = template.model,
            openCodeHeaderEnabled = template.openCodeHeaderEnabled,
            requestParamsJson = if (template.model.isNotBlank()) {
                LlmClient.defaultRequestParamsTemplate(template.model)
            } else {
                ""
            }
        )
        draft = next
        deleteArmedId = null
        testMessage = null
        testOk = null
    }
    fun saveDraft() {
        val current = draft ?: return
        val existing = providers.firstOrNull { it.id == current.id }
        val entity = current.toEntity(existing)
        if (entity.name.isBlank() || entity.baseUrl.isBlank() || entity.model.isBlank()) {
            status = "名称、API 地址与模型不能为空"
            return
        }
        val paramsCheck = LlmClient.parseCustomRequestParams(entity.requestParamsJson)
        if (paramsCheck.isFailure) {
            status = paramsCheck.exceptionOrNull()?.message ?: "自定义参数 JSON 无效"
            return
        }
        scope.launch {
            runCatching {
                val dao = container.db.providerDao()
                val savedId = if (entity.id == 0L) {
                    val newId = dao.insert(entity)
                    if (entity.isPrimary || dao.getPrimary() == null) {
                        dao.clearPrimary()
                        dao.getById(newId)?.let { inserted -> dao.update(inserted.copy(isPrimary = true)) }
                    }
                    newId
                } else {
                    if (entity.isPrimary) dao.clearPrimary()
                    dao.update(entity)
                    entity.id
                }
                dao.getById(savedId)
            }.onSuccess { saved ->
                if (saved != null) {
                    selectedId = saved.id
                    draft = saved.toDraft()
                    status = "已保存「${saved.name}」"
                } else {
                    status = "已保存"
                }
                deleteArmedId = null
                onProviderChanged()
            }.onFailure { e ->
                status = "保存失败：${e.message?.take(100) ?: "未知错误"}"
            }
        }
    }

    fun testConnection() {
        val current = draft ?: return
        if (current.baseUrl.isBlank() || current.model.isBlank()) {
            testOk = false
            testMessage = "请先填写 API 地址与模型"
            return
        }
        val existing = providers.firstOrNull { it.id == current.id }
        val candidate = current.toEntity(existing)
        val paramsCheck = LlmClient.parseCustomRequestParams(candidate.requestParamsJson)
        if (paramsCheck.isFailure) {
            testOk = false
            testMessage = paramsCheck.exceptionOrNull()?.message ?: "自定义参数 JSON 无效"
            return
        }
        if (testing) return
        scope.launch {
            testing = true
            testOk = null
            testMessage = null
            try {
                val result = container.llmClient.testConnection(candidate)
                result.fold(
                    onSuccess = { reply ->
                        testOk = true
                        testMessage = "连接成功：${reply.ifBlank { "PONG" }}"
                    },
                    onFailure = { e ->
                        testOk = false
                        testMessage = "连接失败：${e.message?.take(160) ?: "未知错误"}"
                    }
                )
            } finally {
                testing = false
            }
        }
    }

    fun deleteProvider(provider: LlmProvider) {
        if (deleteArmedId != provider.id) {
            deleteArmedId = provider.id
            return
        }
        scope.launch {
            runCatching {
                val dao = container.db.providerDao()
                dao.deleteById(provider.id)
                val remaining = dao.observeAll().first()
                if (remaining.isNotEmpty() && dao.getPrimary() == null) {
                    val next = remaining.firstOrNull { it.enabled } ?: remaining.first()
                    dao.update(next.copy(isPrimary = true))
                }
                remaining
            }.onSuccess { remaining ->
                deleteArmedId = null
                val next = remaining.firstOrNull { it.isPrimary } ?: remaining.firstOrNull()
                if (next != null) {
                    selectedId = next.id
                    draft = next.toDraft()
                } else {
                    selectedId = null
                    draft = null
                }
                status = "已删除「${provider.name.ifBlank { provider.model }}」"
                onProviderChanged()
            }.onFailure { e ->
                deleteArmedId = null
                status = "删除失败：${e.message?.take(100) ?: "未知错误"}"
            }
        }
    }

    fun toggleEnabled(provider: LlmProvider, enabled: Boolean) {
        scope.launch {
            runCatching {
                container.db.providerDao().update(provider.copy(enabled = enabled))
            }.onSuccess {
                if (selectedId == provider.id) draft = draft?.copy(enabled = enabled)
                status = if (enabled) "已启用「${provider.name}」" else "已停用「${provider.name}」"
                onProviderChanged()
            }.onFailure { e ->
                status = "更新失败：${e.message?.take(100) ?: "未知错误"}"
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.width(1040.dp).height(740.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, extra.creamLineStrong),
            shadowElevation = 24.dp
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "AI 模型与全局设置",
                            style = serifTitle(20.sp, FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            "兼容 OpenAI 协议的多模型管理 · 支持主部切换、参数模板与连接测试",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    status?.let { msg ->
                        Text(
                            msg,
                            style = MaterialTheme.typography.labelMedium,
                            color = extra.terracotta,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.width(300.dp)
                        )
                    }
                    GlassIconButton(
                        icon = Icons.Filled.Close,
                        contentDescription = "关闭",
                        onClick = onDismiss
                    )
                }
                HorizontalDivider(color = extra.creamLine)

                Row(Modifier.fillMaxWidth().weight(1f)) {
                    // ---- 左侧：供应商列表 ----
                    Column(
                        Modifier.width(280.dp).fillMaxHeight().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "模型供应商（${providers.size}）",
                            style = MaterialTheme.typography.labelMedium,
                            color = extra.inkSoft
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ProviderTemplate.entries.take(2).forEach { template ->
                                TemplatePill(
                                    label = template.label,
                                    modifier = Modifier.weight(1f),
                                    onClick = { startNew(template) }
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ProviderTemplate.entries.drop(2).forEach { template ->
                                TemplatePill(
                                    label = template.label,
                                    modifier = Modifier.weight(1f),
                                    onClick = { startNew(template) }
                                )
                            }
                        }
                        HorizontalDivider(color = extra.creamLine)
                        if (providers.isEmpty()) {
                            Box(
                                Modifier.fillMaxWidth().weight(1f),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "还没有模型配置。\n点击上方模板快速新建，例如 DeepSeek。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.inkFaint
                                )
                            }
                        } else {
                            LazyColumn(
                                Modifier.fillMaxWidth().weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(bottom = 6.dp)
                            ) {
                                items(providers, key = { it.id }) { provider ->
                                    val selected = provider.id == selectedId
                                    val cardShape = RoundedCornerShape(12.dp)
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(cardShape)
                                            .background(
                                                if (selected) extra.terracottaSoft.copy(alpha = 0.6f)
                                                else MaterialTheme.colorScheme.surface
                                            )
                                            .border(
                                                1.dp,
                                                if (selected) extra.terracotta.copy(alpha = 0.5f) else extra.creamLine,
                                                cardShape
                                            )
                                            .clickable { selectProvider(provider) }
                                            .padding(horizontal = 11.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                provider.name.ifBlank { "未命名" },
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (provider.isPrimary) SemanticChip("主部", ChipTone.Brand)
                                            if (provider.openCodeHeaderEnabled) SemanticChip("OpenCode", ChipTone.Neutral)
                                            if (!provider.enabled) SemanticChip("停用", ChipTone.Neutral)
                                        }
                                        Text(
                                            provider.model.ifBlank { "未设置模型" },
                                            style = monoStyle(11.sp, FontWeight.Normal),
                                            color = extra.inkSoft,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                if (provider.enabled) "已启用" else "已停用",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = extra.inkFaint,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Switch(
                                                checked = provider.enabled,
                                                onCheckedChange = { toggleEnabled(provider, it) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Box(
                        Modifier.width(1.dp).fillMaxHeight().background(extra.creamLine)
                    )
                    // ---- 右侧：编辑器 + 全局设置 ----
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val current = draft
                        if (current == null) {
                            PaperCard(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        "选择或新建一个模型",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        "从左侧选择一个供应商进行编辑，或点击左上角模板快速新建 DeepSeek / OpenAI / OpenRouter / 自定义模型。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extra.inkSoft
                                    )
                                }
                            }
                        } else {
                            val isNew = current.id == 0L
                            val paramsCheck = LlmClient.parseCustomRequestParams(current.requestParamsJson)
                            val editingProvider = providers.firstOrNull { it.id == current.id }
                            PaperCard(Modifier.fillMaxWidth()) {
                                Column(
                                    Modifier.fillMaxWidth().padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            if (isNew) "新建模型" else "编辑模型",
                                            style = serifTitle(16.sp, FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (current.isPrimary) SemanticChip("主部", ChipTone.Brand)
                                        Spacer(Modifier.weight(1f))
                                        Text(
                                            if (isNew) "尚未保存" else "ID #${current.id}",
                                            style = monoStyle(11.sp),
                                            color = extra.inkFaint
                                        )
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("套用模板", style = MaterialTheme.typography.labelMedium, color = extra.inkSoft)
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            ProviderTemplate.entries.forEach { template ->
                                                TemplatePill(
                                                    label = template.label,
                                                    onClick = { applyTemplate(template, current) }
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        OutlinedTextField(
                                            value = current.name,
                                            onValueChange = { draft = current.copy(name = it.take(60)) },
                                            modifier = Modifier.weight(1f),
                                            label = { Text("显示名称") },
                                            placeholder = { Text("例如 DeepSeek") },
                                            singleLine = true,
                                            textStyle = MaterialTheme.typography.bodyMedium,
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                        OutlinedTextField(
                                            value = current.model,
                                            onValueChange = { draft = current.copy(model = it.take(120)) },
                                            modifier = Modifier.weight(1f),
                                            label = { Text("模型 ID") },
                                            placeholder = { Text("例如 deepseek-chat") },
                                            singleLine = true,
                                            textStyle = monoStyle(13.sp),
                                            shape = RoundedCornerShape(12.dp)
                                        )
                                    }

                                    OutlinedTextField(
                                        value = current.baseUrl,
                                        onValueChange = { draft = current.copy(baseUrl = it.take(300)) },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("API 地址（Base URL）") },
                                        placeholder = { Text("https://api.deepseek.com/v1") },
                                        singleLine = true,
                                        textStyle = monoStyle(13.sp),
                                        shape = RoundedCornerShape(12.dp)
                                    )

                                    OutlinedTextField(
                                        value = current.apiKey,
                                        onValueChange = { draft = current.copy(apiKey = it.take(400)) },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = { Text("API Key") },
                                        placeholder = { Text("sk-…（仅保存在本机）") },
                                        singleLine = true,
                                        textStyle = monoStyle(13.sp),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    "自定义请求参数（JSON）",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = extra.inkSoft
                                                )
                                                Text(
                                                    "会合并到每次请求体，例如 temperature、top_p、max_tokens 等。",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = extra.inkFaint
                                                )
                                            }
                                            TextButton(
                                                onClick = {
                                                    draft = current.copy(
                                                        requestParamsJson = LlmClient.defaultRequestParamsTemplate(
                                                            current.model,
                                                            existingTemperature(providers, current.id)
                                                        )
                                                    )
                                                }
                                            ) { Text("填入默认模板") }
                                        }
                                        OutlinedTextField(
                                            value = current.requestParamsJson,
                                            onValueChange = { draft = current.copy(requestParamsJson = it.take(4000)) },
                                            modifier = Modifier.fillMaxWidth(),
                                            placeholder = { Text("{ }") },
                                            textStyle = monoStyle(12.sp),
                                            minLines = 3,
                                            maxLines = 6,
                                            shape = RoundedCornerShape(12.dp),
                                            isError = paramsCheck.isFailure
                                        )
                                        val paramsError = paramsCheck.exceptionOrNull()?.message
                                        if (paramsError != null) {
                                            Text(
                                                paramsError,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Switch(
                                                checked = current.openCodeHeaderEnabled,
                                                onCheckedChange = { draft = current.copy(openCodeHeaderEnabled = it) }
                                            )
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    "启用 OpenCode 请求头",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    "开启后自动附加 User-Agent 与 x-opencode-session 会话头。",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = extra.inkFaint
                                                )
                                            }
                                            if (current.openCodeHeaderEnabled) {
                                                SemanticChip("OpenCode", ChipTone.Brand)
                                            }
                                        }
                                        if (current.openCodeHeaderEnabled) {
                                            OutlinedTextField(
                                                value = current.openCodeUserAgent,
                                                onValueChange = { draft = current.copy(openCodeUserAgent = it.take(160)) },
                                                modifier = Modifier.fillMaxWidth(),
                                                label = { Text("OpenCode User-Agent（可选）") },
                                                placeholder = { Text(LlmClient.DEFAULT_OPENCODE_USER_AGENT) },
                                                singleLine = true,
                                                textStyle = monoStyle(12.sp),
                                                shape = RoundedCornerShape(12.dp)
                                            )
                                        }
                                    }

                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(18.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Switch(
                                                checked = current.enabled,
                                                onCheckedChange = { draft = current.copy(enabled = it) }
                                            )
                                            Text("启用该模型", style = MaterialTheme.typography.bodySmall, color = extra.inkSoft)
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Switch(
                                                checked = current.isPrimary,
                                                onCheckedChange = { draft = current.copy(isPrimary = it) }
                                            )
                                            Text("设为主部（默认使用）", style = MaterialTheme.typography.bodySmall, color = extra.inkSoft)
                                        }
                                    }

                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Button(
                                            onClick = { saveDraft() },
                                            enabled = !testing && paramsCheck.isSuccess,
                                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                                            modifier = Modifier.height(36.dp)
                                        ) { Text(if (isNew) "保存模型" else "保存修改") }

                                        OutlinedButton(
                                            onClick = { testConnection() },
                                            enabled = !testing,
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                            modifier = Modifier.height(36.dp)
                                        ) {
                                            if (testing) {
                                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                                Spacer(Modifier.width(6.dp))
                                                Text("测试中…")
                                            } else {
                                                Text("测试连接")
                                            }
                                        }

                                        Spacer(Modifier.weight(1f))

                                        if (!isNew) {
                                            val armed = deleteArmedId == current.id
                                            TextButton(
                                                onClick = { editingProvider?.let { deleteProvider(it) } },
                                                enabled = !testing && editingProvider != null
                                            ) {
                                                Text(
                                                    if (armed) "确认删除？" else "删除",
                                                    color = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }

                                    testMessage?.let { message ->
                                        val ok = testOk == true
                                        Text(
                                            message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (ok) extra.verdant else extra.sage,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                        PaperCard(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    "全局 AI 设置",
                                    style = serifTitle(16.sp, FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    "解析与答题共用以下思考强度和自定义提示词；提示词留空则使用内置版本。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = extra.inkSoft
                                )

                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("思考强度", style = MaterialTheme.typography.labelMedium, color = extra.inkSoft)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ReasoningEffort.entries.forEach { effort ->
                                            SelectPill(
                                                label = effort.label,
                                                selected = settings.reasoningEffort == effort,
                                                onClick = {
                                                    scope.launch {
                                                        container.settings.setReasoningEffort(effort)
                                                        status = "思考强度已设为 ${effort.label}"
                                                    }
                                                }
                                            )
                                        }
                                    }
                                    Text(
                                        "当前：${settings.reasoningEffort.label}（${settings.reasoningEffort.apiValue}）。不同端点对思考参数支持不同，可在模型的自定义请求参数中覆盖。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = extra.inkFaint
                                    )
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("自定义解析提示词", style = MaterialTheme.typography.labelMedium, color = extra.inkSoft)
                                    OutlinedTextField(
                                        value = parsePrompt,
                                        onValueChange = { parsePrompt = it.take(8000) },
                                        modifier = Modifier.fillMaxWidth(),
                                        placeholder = { Text("留空使用内置解析提示词；可在此补充学科偏好或输出约束…") },
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        minLines = 3,
                                        maxLines = 6,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    container.settings.setCustomParsePrompt(parsePrompt.trim())
                                                    status = "已保存解析提示词"
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                            modifier = Modifier.height(32.dp)
                                        ) { Text("保存解析提示词") }
                                        if (settings.customParsePrompt.isNotBlank()) {
                                            TextButton(onClick = {
                                                parsePrompt = ""
                                                scope.launch {
                                                    container.settings.setCustomParsePrompt("")
                                                    status = "已恢复默认解析提示词"
                                                }
                                            }) { Text("恢复默认") }
                                        }
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("自定义答题提示词", style = MaterialTheme.typography.labelMedium, color = extra.inkSoft)
                                    OutlinedTextField(
                                        value = answerPrompt,
                                        onValueChange = { answerPrompt = it.take(8000) },
                                        modifier = Modifier.fillMaxWidth(),
                                        placeholder = { Text("留空使用内置答题提示词；可在此指定讲解详略或解题格式…") },
                                        textStyle = MaterialTheme.typography.bodySmall,
                                        minLines = 3,
                                        maxLines = 6,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    container.settings.setCustomAnswerPrompt(answerPrompt.trim())
                                                    status = "已保存答题提示词"
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                            modifier = Modifier.height(32.dp)
                                        ) { Text("保存答题提示词") }
                                        if (settings.customAnswerPrompt.isNotBlank()) {
                                            TextButton(onClick = {
                                                answerPrompt = ""
                                                scope.launch {
                                                    container.settings.setCustomAnswerPrompt("")
                                                    status = "已恢复默认答题提示词"
                                                }
                                            }) { Text("恢复默认") }
                                        }
                                    }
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
private fun TemplatePill(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .height(30.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, extra.creamLine, shape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = extra.inkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SelectPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(10.dp)
    val bg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = if (selected) MaterialTheme.colorScheme.onPrimary else extra.inkSoft
    Box(
        Modifier
            .height(30.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else extra.creamLine, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
    }
}