package com.examhelper.shua.ui.knowledge

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.examhelper.shua.AppContainer
import com.examhelper.shua.data.db.AiPracticeSession
import com.examhelper.shua.data.db.KnowledgeBase
import com.examhelper.shua.data.db.KnowledgeLink
import com.examhelper.shua.data.db.KnowledgeNode
import com.examhelper.shua.data.knowledge.ForceDirectedLayout
import com.examhelper.shua.data.knowledge.KnowledgeStyles
import com.examhelper.shua.data.model.JsonCodec
import com.examhelper.shua.ui.platform.DesktopFileDialogs
import com.examhelper.shua.ui.theme.ChipTone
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class KnowledgeTab(val label: String) {
    OUTLINE("树状大纲"),
    GRAPH("神经图谱")
}

private data class OutlineRow(val node: KnowledgeNode, val depth: Int, val hasChildren: Boolean)

@Composable
fun KnowledgeView(
    container: AppContainer,
    onOpenBank: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val scope = rememberCoroutineScope()
    val bases by container.db.knowledgeDao().observeAllBases().collectAsState(initial = emptyList())
    val banks by container.bankRepo.observeBanks().collectAsState(initial = emptyList())
    val buildProgress by container.knowledgeBuilder.progress.collectAsState()

    var selectedKbId by remember { mutableStateOf<Long?>(null) }
    val activeKb = bases.firstOrNull { it.id == selectedKbId } ?: bases.firstOrNull()
    val nodes by (activeKb?.let { container.db.knowledgeDao().observeNodes(it.id) }
        ?: remember { kotlinx.coroutines.flow.flowOf(emptyList()) }).collectAsState(initial = emptyList())
    val links by (activeKb?.let { container.db.knowledgeDao().observeLinks(it.id) }
        ?: remember { kotlinx.coroutines.flow.flowOf(emptyList()) }).collectAsState(initial = emptyList())

    var activeTab by remember { mutableStateOf(KnowledgeTab.OUTLINE) }
    var selectedNodeId by remember(activeKb?.id) { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var showCreateKb by remember { mutableStateOf(false) }
    var showAiPractice by remember { mutableStateOf(false) }
    var editingNode by remember { mutableStateOf<KnowledgeNode?>(null) }
    var creatingChildParentId by remember { mutableStateOf<Long?>(null) }
    var showCreateNode by remember { mutableStateOf(false) }
    var renamingKb by remember { mutableStateOf<KnowledgeBase?>(null) }
    var deleteConfirmKbId by remember { mutableStateOf<Long?>(null) }

    val selectedNode = nodes.firstOrNull { it.id == selectedNodeId }

    Row(modifier.fillMaxSize().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // ---- 左栏：知识库列表 ----
        FrostedGlassPanel(
            shape = RoundedCornerShape(16.dp),
            elevation = 10.dp,
            modifier = Modifier.width(268.dp).fillMaxHeight()
        ) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("知识库", style = serifTitle(18.sp, FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    Text("${bases.size}", style = monoStyle(12.sp), color = extra.inkFaint)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = { showCreateKb = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.weight(1f).height(32.dp)
                    ) {
                        Icon(Icons.Filled.Add, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val file = DesktopFileDialogs.pickOpenFile("导入知识库包 (.kbk)", listOf("kbk")) ?: return@launch
                                val res = withContext(Dispatchers.IO) {
                                    runCatching { container.knowledgeRepo.importKbkBytes(file.readBytes(), container.kbImageStore, file.nameWithoutExtension) }
                                }
                                res.onSuccess { id ->
                                    selectedKbId = id
                                    status = "已导入知识库：${file.name}"
                                }.onFailure { status = "导入失败：${it.message?.take(100)}" }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(Icons.Filled.UploadFile, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(".kbk", style = MaterialTheme.typography.labelMedium)
                    }
                }
                HorizontalDivider(color = extra.creamLine)
                if (bases.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("还没有知识库\n点击上方「新建」从题库或文档提炼", style = MaterialTheme.typography.bodySmall, color = extra.inkFaint)
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(bases, key = { it.id }) { kb ->
                            val selected = activeKb?.id == kb.id
                            val shape = RoundedCornerShape(12.dp)
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(if (selected) extra.terracottaSoft.copy(alpha = 0.72f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
                                    .border(1.dp, if (selected) extra.terracotta.copy(alpha = 0.55f) else extra.creamLine, shape)
                                    .clickable { selectedKbId = kb.id }
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(kb.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    SemanticChip("${kb.nodeCount}", ChipTone.Neutral)
                                }
                                if (kb.status != "READY") {
                                    SemanticChip(kb.status, ChipTone.Amber)
                                }
                                if (selected) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        TextButton(onClick = { renamingKb = kb }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.height(24.dp)) {
                                            Text("重命名", style = MaterialTheme.typography.labelSmall)
                                        }
                                        TextButton(
                                            onClick = {
                                                if (deleteConfirmKbId == kb.id) {
                                                    scope.launch {
                                                        withContext(Dispatchers.IO) { container.db.knowledgeDao().deleteBase(kb.id) }
                                                        deleteConfirmKbId = null
                                                        if (selectedKbId == kb.id) selectedKbId = null
                                                    }
                                                } else deleteConfirmKbId = kb.id
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                            modifier = Modifier.height(24.dp)
                                        ) {
                                            Text(if (deleteConfirmKbId == kb.id) "确认删除?" else "删除", style = MaterialTheme.typography.labelSmall, color = extra.sage)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                status?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.labelSmall, color = extra.terracotta, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // ---- 右主区：大纲 / 神经图谱 ----
        FrostedGlassPanel(
            shape = RoundedCornerShape(16.dp),
            elevation = 10.dp,
            alphaScale = 0.94f,
            modifier = Modifier.weight(1f).fillMaxHeight()
        ) {
            if (activeKb == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Filled.Hub, null, Modifier.size(38.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("选择或新建一个知识库", style = serifTitle(20.sp, FontWeight.SemiBold))
                        Text("支持从题库/文档提炼树状知识点，并在神经图谱中缩放浏览与 AI 定制出题。", style = MaterialTheme.typography.bodySmall, color = extra.inkSoft)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // 顶栏
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(activeKb.name, style = serifTitle(20.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${nodes.size} 个知识点 · ${links.size} 条关联边", style = monoStyle(11.sp), color = extra.inkFaint)
                        }
                        KnowledgeTab.entries.forEach { tab ->
                            val sel = activeTab == tab
                            val shape = RoundedCornerShape(10.dp)
                            Box(
                                Modifier
                                    .clip(shape)
                                    .background(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                                    .border(1.dp, if (sel) MaterialTheme.colorScheme.primary else extra.creamLine, shape)
                                    .clickable { activeTab = tab }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(tab.label, style = MaterialTheme.typography.labelMedium, color = if (sel) MaterialTheme.colorScheme.onPrimary else extra.inkSoft)
                            }
                        }
                        Button(
                            onClick = { showAiPractice = true },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("AI 出题", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val dest = DesktopFileDialogs.pickSaveFile("导出 .kbk 知识库", "${activeKb.name}.kbk", listOf("kbk")) ?: return@launch
                                    val res = withContext(Dispatchers.IO) {
                                        runCatching {
                                            dest.writeBytes(container.knowledgeRepo.exportKbkBytes(activeKb.id, container.kbImageStore))
                                        }
                                    }
                                    status = res.fold({ "已导出 ${dest.name}" }, { "导出失败：${it.message?.take(80)}" })
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) { Text("导出 .kbk", style = MaterialTheme.typography.labelSmall) }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val dest = DesktopFileDialogs.pickSaveFile("导出知识库大纲 PDF", "${activeKb.name}-大纲.pdf", listOf("pdf")) ?: return@launch
                                    val res = withContext(Dispatchers.IO) {
                                        runCatching {
                                            dest.writeBytes(container.pdfExporter.exportKnowledgeOutlinePdf(activeKb.name, nodes))
                                        }
                                    }
                                    status = res.fold({ "已导出 PDF：${dest.name}" }, { "PDF 导出失败：${it.message?.take(80)}" })
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Filled.PictureAsPdf, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("PDF", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    // 构建进度条
                    buildProgress[activeKb.id]?.takeIf { it.status == "RUNNING" || it.status == "BUILDING" }?.let { prog ->
                        PaperCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), elevation = 0.dp) {
                            Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(prog.message.ifBlank { "正在提炼知识点…" }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                    TextButton(onClick = { container.knowledgeBuilder.cancel(activeKb.id) }) { Text("取消") }
                                }
                                if (prog.total > 0) {
                                    LinearProgressIndicator(progress = { (prog.done.toFloat() / prog.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = extra.creamLine)

                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                        label = "kbTabSwitch",
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    ) { tab ->
                        when (tab) {
                            KnowledgeTab.OUTLINE -> OutlineSplitPane(
                                nodes = nodes,
                                selectedNode = selectedNode,
                                onSelect = { selectedNodeId = it },
                                onAddRoot = { creatingChildParentId = null; showCreateNode = true },
                                onAddChild = { creatingChildParentId = it; showCreateNode = true },
                                onEdit = { editingNode = it },
                                onDelete = { node ->
                                    scope.launch {
                                        withContext(Dispatchers.IO) { container.db.knowledgeDao().deleteNodesByIds(listOf(node.id)) }
                                        if (selectedNodeId == node.id) selectedNodeId = null
                                    }
                                }
                            )
                            KnowledgeTab.GRAPH -> NeuralGraphPane(
                                nodes = nodes,
                                links = links,
                                selectedNodeId = selectedNodeId,
                                onSelectNode = { selectedNodeId = it }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateKb) {
        CreateKnowledgeBaseDialog(
            banks = banks.filterNot { it.archived || it.isGroup },
            onDismiss = { showCreateKb = false },
            onCreate = { name, bankId, docFile, styleKey, customPrompt ->
                showCreateKb = false
                scope.launch {
                    val kbId = withContext(Dispatchers.IO) {
                        container.knowledgeRepo.createBuildingBase(
                            name = name,
                            description = "",
                            sourceBankId = bankId,
                            sourceFileName = docFile?.name,
                            styleKey = styleKey,
                            customStylePrompt = customPrompt.ifBlank { null }
                        )
                    }
                    selectedKbId = kbId
                    container.knowledgeBuilder.start(kbId = kbId, sourceFile = docFile)
                    status = "已开始构建知识库：$name"
                }
            }
        )
    }

    if (showCreateNode && activeKb != null) {
        NodeEditorDialog(
            title = if (creatingChildParentId == null) "新增根节点" else "新增子节点",
            initialTitle = "",
            initialSummary = "",
            initialContent = "",
            onDismiss = { showCreateNode = false },
            onSave = { t, s, c ->
                showCreateNode = false
                scope.launch {
                    val newId = withContext(Dispatchers.IO) {
                        container.db.knowledgeDao().insertNode(
                            KnowledgeNode(
                                kbId = activeKb.id,
                                parentId = creatingChildParentId,
                                orderIndex = nodes.size,
                                title = t,
                                summary = s.ifBlank { null },
                                contentMarkdown = c
                            )
                        )
                    }
                    selectedNodeId = newId
                }
            }
        )
    }

    editingNode?.let { node ->
        NodeEditorDialog(
            title = "编辑知识点",
            initialTitle = node.title,
            initialSummary = node.summary.orEmpty(),
            initialContent = node.contentMarkdown,
            onDismiss = { editingNode = null },
            onSave = { t, s, c ->
                editingNode = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        container.db.knowledgeDao().updateNode(
                            node.copy(title = t, summary = s.ifBlank { null }, contentMarkdown = c, updatedAt = System.currentTimeMillis())
                        )
                    }
                }
            }
        )
    }

    renamingKb?.let { kb ->
        var newName by remember(kb.id) { mutableStateOf(kb.name) }
        FrostedDialog(onDismissRequest = { renamingKb = null }, modifier = Modifier.width(400.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("重命名知识库", style = serifTitle(17.sp, FontWeight.SemiBold))
                OutlinedTextField(value = newName, onValueChange = { newName = it.take(80) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { renamingKb = null }) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = newName.isNotBlank(),
                        onClick = {
                            val name = newName.trim()
                            renamingKb = null
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    container.db.knowledgeDao().updateBase(kb.copy(name = name, updatedAt = System.currentTimeMillis()))
                                }
                            }
                        }
                    ) { Text("保存") }
                }
            }
        }
    }

    if (showAiPractice && activeKb != null) {
        AiPracticeDialog(
            container = container,
            kb = activeKb,
            nodes = nodes,
            selectedNodeId = selectedNodeId,
            onOpenBank = { bankId ->
                showAiPractice = false
                onOpenBank(bankId)
            },
            onDismiss = { showAiPractice = false }
        )
    }
}

@Composable
private fun OutlineSplitPane(
    nodes: List<KnowledgeNode>,
    selectedNode: KnowledgeNode?,
    onSelect: (Long) -> Unit,
    onAddRoot: () -> Unit,
    onAddChild: (Long) -> Unit,
    onEdit: (KnowledgeNode) -> Unit,
    onDelete: (KnowledgeNode) -> Unit
) {
    val extra = shuaColors
    val collapsed = remember { mutableStateMapOf<Long, Boolean>() }
    val rows = remember(nodes, collapsed.toMap()) {
        val byParent = nodes.groupBy { it.parentId }
        val out = mutableListOf<OutlineRow>()
        fun walk(parentId: Long?, depth: Int) {
            byParent[parentId].orEmpty().sortedWith(compareBy({ it.orderIndex }, { it.id })).forEach { n ->
                val children = byParent[n.id].orEmpty()
                out += OutlineRow(n, depth, children.isNotEmpty())
                if (collapsed[n.id] != true) walk(n.id, depth + 1)
            }
        }
        walk(null, 0)
        out
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("大纲目录", style = MaterialTheme.typography.labelLarge, color = extra.inkSoft, modifier = Modifier.weight(1f))
                TextButton(onClick = onAddRoot, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp), modifier = Modifier.height(26.dp)) {
                    Icon(Icons.Filled.Add, null, Modifier.size(14.dp))
                    Text("新增根节点", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (rows.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("暂无知识点，等待 AI 提炼完成或手动新增。", style = MaterialTheme.typography.bodySmall, color = extra.inkFaint)
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(rows, key = { it.node.id }) { row ->
                        val node = row.node
                        val sel = selectedNode?.id == node.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = (row.depth * 18).dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) extra.terracottaSoft.copy(alpha = 0.72f) else Color.Transparent)
                                .clickable { onSelect(node.id) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (row.hasChildren) {
                                Icon(
                                    if (collapsed[node.id] == true) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                                    null,
                                    Modifier.size(18.dp).clickable { collapsed[node.id] = !(collapsed[node.id] ?: false) },
                                    tint = extra.inkSoft
                                )
                            } else {
                                Spacer(Modifier.width(18.dp))
                            }
                            Latex.LatexText(
                                text = node.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = if (row.depth == 0) FontWeight.SemiBold else FontWeight.Normal),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                modifier = Modifier.weight(1f)
                            )
                            if (node.masteryTotal > 0) {
                                val rate = (node.masteryCorrect * 100f / node.masteryTotal).roundToInt()
                                SemanticChip("$rate%", if (rate >= 80) ChipTone.Verdant else if (rate >= 50) ChipTone.Amber else ChipTone.Sage)
                            }
                            Icon(Icons.Filled.Add, "添加子节点", Modifier.size(15.dp).clickable { onAddChild(node.id) }, tint = extra.inkFaint)
                            Icon(Icons.Filled.Edit, "编辑", Modifier.size(15.dp).clickable { onEdit(node) }, tint = extra.inkFaint)
                            Icon(Icons.Filled.DeleteOutline, "删除", Modifier.size(15.dp).clickable { onDelete(node) }, tint = extra.inkFaint)
                        }
                    }
                }
            }
        }
        PaperCard(Modifier.width(320.dp).fillMaxHeight(), shape = RoundedCornerShape(14.dp), elevation = 0.dp) {
            if (selectedNode == null) {
                Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                    Text("点击左侧知识点查看详情", style = MaterialTheme.typography.bodySmall, color = extra.inkFaint)
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Latex.LatexText(selectedNode.title, style = serifTitle(17.sp, FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface)
                    if (selectedNode.masteryTotal > 0) {
                        SemanticChip("掌握度 ${selectedNode.masteryCorrect}/${selectedNode.masteryTotal}", ChipTone.Brand)
                    }
                    selectedNode.summary?.takeIf { it.isNotBlank() }?.let {
                        Markdown.MarkdownText(it, style = MaterialTheme.typography.bodySmall, color = extra.inkSoft)
                    }
                    if (selectedNode.contentMarkdown.isNotBlank()) {
                        HorizontalDivider(color = extra.creamLine)
                        Markdown.MarkdownText(selectedNode.contentMarkdown, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                    val keywords = remember(selectedNode.keywordsJson) { JsonCodec.decodeStringList(selectedNode.keywordsJson) }
                    if (keywords.isNotEmpty()) {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            keywords.forEach { SemanticChip("#$it", ChipTone.Neutral) }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun NeuralGraphPane(
    nodes: List<KnowledgeNode>,
    links: List<KnowledgeLink>,
    selectedNodeId: Long?,
    onSelectNode: (Long) -> Unit
) {
    val extra = shuaColors
    val scheme = MaterialTheme.colorScheme
    val nodePositions = remember(nodes.map { it.id }, links.map { it.id }) {
        val inputs = nodes.map { n ->
            val deg = links.count { it.fromNodeId == n.id || it.toNodeId == n.id }
            ForceDirectedLayout.NodeInput(id = n.id, degree = deg)
        }
        val edges = links.map { ForceDirectedLayout.EdgeInput(it.fromNodeId, it.toNodeId) }
        val computed = ForceDirectedLayout().compute(inputs, edges, iterations = 90)
        mutableStateMapOf<Long, Offset>().apply {
            computed.forEach { (id, pos) -> put(id, Offset(pos.x, pos.y)) }
        }
    }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var draggingNodeId by remember { mutableStateOf<Long?>(null) }

    val neighborIds = remember(selectedNodeId, links) {
        if (selectedNodeId == null) emptySet()
        else buildSet {
            add(selectedNodeId)
            links.forEach {
                if (it.fromNodeId == selectedNodeId) add(it.toNodeId)
                if (it.toNodeId == selectedNodeId) add(it.fromNodeId)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(extra.ivorySunken.copy(alpha = 0.4f))
                .onPointerEvent(PointerEventType.Scroll) { event ->
                    val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    val factor = if (delta < 0) 1.12f else 0.89f
                    zoom = (zoom * factor).coerceIn(0.35f, 3.2f)
                }
                .pointerInput(nodes, zoom, pan) {
                    detectTapGestures { tap ->
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val world = (tap - center - pan) / zoom + Offset(500f, 500f)
                        val hit = nodes.firstOrNull { n ->
                            val p = nodePositions[n.id] ?: return@firstOrNull false
                            hypot(p.x - world.x, p.y - world.y) <= 28f / zoom
                        }
                        if (hit != null) onSelectNode(hit.id)
                    }
                }
                .pointerInput(nodes, zoom, pan) {
                    detectDragGestures(
                        onDragStart = { start ->
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val world = (start - center - pan) / zoom + Offset(500f, 500f)
                            draggingNodeId = nodes.firstOrNull { n ->
                                val p = nodePositions[n.id] ?: return@firstOrNull false
                                hypot(p.x - world.x, p.y - world.y) <= 28f / zoom
                            }?.id
                        },
                        onDragEnd = { draggingNodeId = null },
                        onDragCancel = { draggingNodeId = null },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val dId = draggingNodeId
                            if (dId != null) {
                                val cur = nodePositions[dId] ?: Offset(500f, 500f)
                                nodePositions[dId] = cur + (dragAmount / zoom)
                            } else {
                                pan += dragAmount
                            }
                        }
                    )
                }
        ) {
            val center = Offset(size.width / 2f, size.height / 2f)
            fun toScreen(world: Offset) = center + pan + (world - Offset(500f, 500f)) * zoom

            links.forEach { link ->
                val p1 = nodePositions[link.fromNodeId] ?: return@forEach
                val p2 = nodePositions[link.toNodeId] ?: return@forEach
                val highlighted = selectedNodeId != null && (link.fromNodeId == selectedNodeId || link.toNodeId == selectedNodeId)
                drawLine(
                    color = if (highlighted) scheme.primary else extra.creamLineStrong.copy(alpha = 0.55f),
                    start = toScreen(p1),
                    end = toScreen(p2),
                    strokeWidth = if (highlighted) 2.6f else 1.3f,
                    cap = StrokeCap.Round
                )
            }
            nodes.forEach { node ->
                val p = nodePositions[node.id] ?: return@forEach
                val screen = toScreen(p)
                val isSelected = node.id == selectedNodeId
                val dimmed = selectedNodeId != null && node.id !in neighborIds
                val nodeColor = when {
                    node.masteryTotal == 0 -> scheme.primary
                    node.masteryCorrect.toFloat() / node.masteryTotal >= 0.8f -> extra.verdant
                    node.masteryCorrect.toFloat() / node.masteryTotal >= 0.5f -> extra.amber
                    else -> extra.sage
                }.copy(alpha = if (dimmed) 0.28f else 1f)
                val radius = (if (isSelected) 16f else 11f) * zoom.coerceIn(0.75f, 1.5f)
                drawCircle(color = nodeColor.copy(alpha = if (isSelected) 0.26f else 0.12f), radius = radius * 1.65f, center = screen)
                drawCircle(color = nodeColor, radius = radius, center = screen)
            }
        }

        // 重置视角与提示
        Row(
            Modifier.align(Alignment.TopEnd).padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SemanticChip("滚轮缩放 ${(zoom * 100).roundToInt()}% · 拖拽节点/画布", ChipTone.Neutral)
            OutlinedButton(
                onClick = { pan = Offset.Zero; zoom = 1f },
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(28.dp)
            ) {
                Icon(Icons.Filled.Refresh, null, Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("重置视角", style = MaterialTheme.typography.labelSmall)
            }
        }

        // 选中节点详情浮卡
        nodes.firstOrNull { it.id == selectedNodeId }?.let { node ->
            FrostedGlassPanel(
                shape = RoundedCornerShape(14.dp),
                elevation = 10.dp,
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp).width(310.dp)
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(node.title, style = serifTitle(15.sp, FontWeight.SemiBold))
                    node.summary?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = extra.inkSoft, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SemanticChip(
                            if (node.masteryTotal > 0) "掌握 ${node.masteryCorrect}/${node.masteryTotal}" else "未练习",
                            if (node.masteryTotal > 0) ChipTone.Brand else ChipTone.Neutral
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateKnowledgeBaseDialog(
    banks: List<com.examhelper.shua.data.db.QuestionBank>,
    onDismiss: () -> Unit,
    onCreate: (name: String, bankId: Long?, docFile: File?, styleKey: String, customPrompt: String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var useBank by remember { mutableStateOf(true) }
    var pickedBankId by remember { mutableStateOf(banks.firstOrNull()?.id) }
    var bankMenuOpen by remember { mutableStateOf(false) }
    var pickedFile by remember { mutableStateOf<File?>(null) }
    var styleKey by remember { mutableStateOf(KnowledgeStyles.PRESETS.firstOrNull()?.key ?: "structured") }
    var customPrompt by remember { mutableStateOf("") }

    FrostedDialog(onDismissRequest = onDismiss, modifier = Modifier.width(520.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("新建知识库", style = serifTitle(19.sp, FontWeight.SemiBold), modifier = Modifier.weight(1f))
                GlassIconButton(Icons.Filled.Close, "关闭", onDismiss)
            }
            OutlinedTextField(value = name, onValueChange = { name = it.take(80) }, label = { Text("知识库名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { useBank = true }) { Text(if (useBank) "✓ 从现有题库提炼" else "从现有题库提炼") }
                OutlinedButton(onClick = { useBank = false }) { Text(if (!useBank) "✓ 从本地文档提炼" else "从本地文档提炼") }
            }
            if (useBank) {
                Box {
                    OutlinedButton(onClick = { bankMenuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(banks.firstOrNull { it.id == pickedBankId }?.name ?: "请先导入题库")
                    }
                    DropdownMenu(expanded = bankMenuOpen, onDismissRequest = { bankMenuOpen = false }) {
                        banks.forEach { b ->
                            DropdownMenuItem(text = { Text(b.name) }, onClick = {
                                pickedBankId = b.id
                                if (name.isBlank()) name = "${b.name} 知识库"
                                bankMenuOpen = false
                            })
                        }
                    }
                }
            } else {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val file = DesktopFileDialogs.pickOpenFile("选择知识库来源文档", listOf("pdf", "docx", "doc", "pptx", "md", "txt"))
                            if (file != null) {
                                pickedFile = file
                                if (name.isBlank()) name = file.nameWithoutExtension
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(pickedFile?.name ?: "选择 PDF / Word / PPT / Markdown / TXT") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                KnowledgeStyles.PRESETS.forEach { preset ->
                    val sel = styleKey == preset.key
                    SemanticChip(
                        preset.label,
                        if (sel) ChipTone.Brand else ChipTone.Neutral,
                        modifier = Modifier.clickable { styleKey = preset.key }
                    )
                }
            }
            OutlinedTextField(
                value = customPrompt,
                onValueChange = { customPrompt = it.take(1000) },
                label = { Text("自定义风格要求（可选）") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                val ready = name.isNotBlank() && ((useBank && pickedBankId != null) || (!useBank && pickedFile != null))
                Button(
                    enabled = ready,
                    onClick = {
                        onCreate(name.trim(), if (useBank) pickedBankId else null, if (!useBank) pickedFile else null, styleKey, customPrompt.trim())
                    }
                ) { Text("开始提炼") }
            }
        }
    }
}

@Composable
private fun NodeEditorDialog(
    title: String,
    initialTitle: String,
    initialSummary: String,
    initialContent: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit
) {
    var nodeTitle by remember { mutableStateOf(initialTitle) }
    var summary by remember { mutableStateOf(initialSummary) }
    var content by remember { mutableStateOf(initialContent) }

    FrostedDialog(onDismissRequest = onDismiss, modifier = Modifier.width(540.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = serifTitle(18.sp, FontWeight.SemiBold))
            OutlinedTextField(value = nodeTitle, onValueChange = { nodeTitle = it.take(120) }, label = { Text("标题") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = summary, onValueChange = { summary = it.take(400) }, label = { Text("摘要（可选）") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = content, onValueChange = { content = it }, label = { Text("正文（支持 Markdown / LaTeX）") }, minLines = 4, maxLines = 10, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.width(8.dp))
                Button(enabled = nodeTitle.isNotBlank(), onClick = { onSave(nodeTitle.trim(), summary.trim(), content) }) { Text("保存") }
            }
        }
    }
}

@Composable
private fun AiPracticeDialog(
    container: AppContainer,
    kb: KnowledgeBase,
    nodes: List<KnowledgeNode>,
    selectedNodeId: Long?,
    onOpenBank: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var count by remember { mutableFloatStateOf(10f) }
    var onlySelectedSubtree by remember { mutableStateOf(selectedNodeId != null) }
    var customStyle by remember { mutableStateOf("") }
    var activeSessionId by remember { mutableStateOf<String?>(null) }
    val session by (activeSessionId?.let { container.db.aiPracticeDao().observeSession(it) }
        ?: remember { kotlinx.coroutines.flow.flowOf(null) }).collectAsState(initial = null)

    FrostedDialog(onDismissRequest = onDismiss, modifier = Modifier.width(520.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("AI 定制出题 · ${kb.name}", style = serifTitle(18.sp, FontWeight.SemiBold), modifier = Modifier.weight(1f))
                GlassIconButton(Icons.Filled.Close, "关闭", onDismiss)
            }
            if (selectedNodeId != null) {
                val selectedTitle = nodes.firstOrNull { it.id == selectedNodeId }?.title ?: "当前节点"
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onlySelectedSubtree = true }) { Text(if (onlySelectedSubtree) "✓ 仅当前子树：$selectedTitle" else "仅当前子树") }
                    OutlinedButton(onClick = { onlySelectedSubtree = false }) { Text(if (!onlySelectedSubtree) "✓ 全部知识点" else "全部知识点") }
                }
            }
            Column {
                Text("目标题量：${count.roundToInt()} 题", style = MaterialTheme.typography.labelLarge)
                Slider(value = count, onValueChange = { count = it }, valueRange = 1f..200f)
            }
            OutlinedTextField(
                value = customStyle,
                onValueChange = { customStyle = it.take(1000) },
                label = { Text("自定义出题风格（最高优先级，可选）") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )

            session?.let { s ->
                PaperCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), elevation = 0.dp) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(s.progressMessage ?: s.status, style = MaterialTheme.typography.bodySmall)
                        if (s.totalCount > 0) {
                            LinearProgressIndicator(progress = { (s.generatedCount.toFloat() / s.totalCount).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                        if (s.status == "READY" || s.status == "DONE") {
                            val savedBankId = s.savedBankId
                            if (savedBankId != null) {
                                Button(onClick = { onOpenBank(savedBankId) }) { Text("开始刷题（${s.generatedCount} 题）") }
                            }
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (activeSessionId != null && (session?.status == "RUNNING" || session?.status == "GENERATING")) {
                    TextButton(onClick = { activeSessionId?.let(container.aiPracticeRunner::cancel) }) { Text("取消生成") }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = activeSessionId == null || session?.status in setOf("FAILED", "CANCELED", "READY", "DONE"),
                    onClick = {
                        scope.launch {
                            val targetIds = if (onlySelectedSubtree && selectedNodeId != null) listOf(selectedNodeId) else nodes.map { it.id }
                            val sid = "aip_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                            val cfgJson = com.examhelper.shua.data.model.JsonCodec.json.encodeToString(
                                com.examhelper.shua.data.knowledge.AiPracticeConfig.serializer(),
                                com.examhelper.shua.data.knowledge.AiPracticeConfig(
                                    kbId = kb.id,
                                    selectedNodeIds = targetIds,
                                    count = count.roundToInt(),
                                    practiceStylePrompt = customStyle.trim().ifBlank { null }
                                )
                            )
                            val entity = AiPracticeSession(
                                id = sid,
                                kbId = kb.id,
                                kbName = kb.name,
                                title = "${kb.name} · AI出题",
                                configJson = cfgJson,
                                status = "GENERATING",
                                totalCount = count.roundToInt()
                            )
                            withContext(Dispatchers.IO) { container.db.aiPracticeDao().upsertSession(entity) }
                            activeSessionId = sid
                            container.aiPracticeRunner.start(sid)
                        }
                    }
                ) { Text("开始出题") }
            }
        }
    }
}
