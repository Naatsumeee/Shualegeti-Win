package com.examhelper.shua.ui.workbench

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.examhelper.shua.data.db.QuestionBank
import com.examhelper.shua.ui.dialogs.exportBankAsQbk
import com.examhelper.shua.ui.theme.shuaColors
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.serifTitle
import kotlinx.coroutines.launch

private enum class BankFilter(val label: String) {
    ALL("全部"),
    PINNED("置顶"),
    ARCHIVED("归档")
}

private sealed interface TreeRow {
    val key: String
    data class Header(val text: String) : TreeRow {
        override val key: String = "header:$text"
    }
    data class Group(
        val bank: QuestionBank,
        val children: List<QuestionBank>,
        val expanded: Boolean
    ) : TreeRow {
        override val key: String = "group:${bank.id}"
    }
    data class Bank(
        val bank: QuestionBank,
        val indent: Boolean,
        val expanded: Boolean
    ) : TreeRow {
        override val key: String = "bank:${bank.id}"
    }
    data class Chapter(val bankId: Long, val chapter: String, val indent: Boolean) : TreeRow {
        override val key: String = "chapter:$bankId:$chapter"
    }
}

@Composable
fun BankTreePane(
    container: AppContainer,
    banks: List<QuestionBank>,
    selectedBankId: Long?,
    activeBankId: Long?,
    activeChapter: String?,
    focusTracker: WorkbenchFocusTracker,
    onOpenBank: (Long) -> Unit,
    onOpenChapter: (Long, String) -> Unit,
    onImportShua: () -> Unit,
    onImportQbk: () -> Unit,
    onImportDocument: () -> Unit,
    onGenerateAnswers: (QuestionBank) -> Unit,
    onBankDeleted: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = shuaColors
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(BankFilter.ALL) }
    val expanded = remember { mutableStateMapOf<Long, Boolean>() }
    val chaptersByBank = remember { mutableStateMapOf<Long, List<String>>() }
    var renameTarget by remember { mutableStateOf<QuestionBank?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<QuestionBank?>(null) }
    var footerMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(banks.size, search, filter) {
        if (footerMessage != null && search.isNotEmpty()) footerMessage = null
    }

    val query = search.trim()

    fun matches(bank: QuestionBank): Boolean {
        if (query.isEmpty()) return true
        return bank.name.contains(query, ignoreCase = true) ||
            bank.note?.contains(query, ignoreCase = true) == true ||
            chaptersByBank[bank.id].orEmpty().any { it.contains(query, ignoreCase = true) }
    }

    val rows = buildList {
        val allGroups = banks.filter { it.isGroup && !it.archived }
        val groupIds = allGroups.map { it.id }.toSet()
        val childrenByGroup = banks.filter { !it.isGroup && !it.archived && it.groupId != null }
            .groupBy { it.groupId }
        val ungrouped = banks.filter { !it.isGroup && !it.archived && (it.groupId == null || it.groupId !in groupIds) }

        fun visible(bank: QuestionBank): Boolean = when (filter) {
            BankFilter.ALL -> matches(bank)
            BankFilter.PINNED -> bank.pinned && matches(bank)
            BankFilter.ARCHIVED -> bank.archived && matches(bank)
        }

        fun addBankRows(bank: QuestionBank, indent: Boolean) {
            val isExpanded = expanded[bank.id] == true || query.isNotEmpty()
            add(TreeRow.Bank(bank, indent, isExpanded))
            if (isExpanded) {
                val chapters = chaptersByBank[bank.id].orEmpty()
                val shown = if (query.isEmpty()) chapters else chapters.filter { it.contains(query, ignoreCase = true) }.ifEmpty { chapters }
                shown.forEach { add(TreeRow.Chapter(bank.id, it, indent)) }
            }
        }

        if (filter == BankFilter.ARCHIVED) {
            val archived = banks.filter { it.archived && matches(it) }
            if (archived.isNotEmpty()) {
                add(TreeRow.Header("已归档 (${archived.size})"))
                archived.forEach { add(TreeRow.Bank(it, indent = false, expanded = false)) }
            }
        } else {
            val roots = (allGroups + ungrouped).filter { visible(it) }
            val ordered = roots.sortedWith(
                compareByDescending<QuestionBank> { it.pinned }
                    .thenBy { it.sortOrder }
                    .thenByDescending { it.updatedAt }
            )
            if (ordered.isNotEmpty()) {
                add(TreeRow.Header(if (filter == BankFilter.PINNED) "置顶 (${ordered.size})" else "题库 (${ordered.size})"))
            }
            ordered.forEach { bank ->
                if (bank.isGroup) {
                    val allChildren = childrenByGroup[bank.id].orEmpty().sortedWith(
                        compareByDescending<QuestionBank> { it.pinned }
                            .thenBy { it.sortOrder }
                            .thenByDescending { it.updatedAt }
                    )
                    val children = if (filter == BankFilter.PINNED) {
                        allChildren.filter { it.pinned && matches(it) }
                    } else {
                        allChildren.filter { matches(it) }
                    }
                    val isExpanded = expanded[bank.id] == true || query.isNotEmpty()
                    add(TreeRow.Group(bank, children, isExpanded))
                    if (isExpanded) {
                        children.forEach { child -> addBankRows(child, indent = true) }
                    }
                } else {
                    addBankRows(bank, indent = false)
                }
            }
            if (filter == BankFilter.ALL) {
                val archived = banks.filter { it.archived && matches(it) }
                if (archived.isNotEmpty()) {
                    add(TreeRow.Header("已归档 (${archived.size})"))
                    archived.forEach { add(TreeRow.Bank(it, indent = false, expanded = false)) }
                }
            }
        }
    }

    val toggleExpand: (QuestionBank) -> Unit = { bank ->
        val next = expanded[bank.id] != true
        expanded[bank.id] = next
        if (next && !bank.isGroup && chaptersByBank[bank.id] == null) {
            scope.launch {
                chaptersByBank[bank.id] = runCatching { container.bankRepo.chapters(bank.id) }.getOrDefault(emptyList())
            }
        }
    }

    Column(
        modifier
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth().trackTextFocus(focusTracker, "bank-search"),
                placeholder = { Text("搜索题库或章节", style = MaterialTheme.typography.labelMedium) },
                leadingIcon = {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        IconButton(onClick = { search = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Close, contentDescription = "清空", modifier = Modifier.size(14.dp))
                        }
                    }
                } else null,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall,
                shape = RoundedCornerShape(10.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BankFilter.entries.forEach { item ->
                    val selected = item == filter
                    val shape = RoundedCornerShape(8.dp)
                    Box(
                        Modifier
                            .height(26.dp)
                            .clip(shape)
                            .background(if (selected) extra.terracottaSoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .border(1.dp, if (selected) extra.terracotta.copy(alpha = 0.5f) else extra.creamLine, shape)
                            .clickable { filter = item }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            item.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) extra.terracottaDeep else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = extra.creamLine)

        if (rows.isEmpty()) {
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (banks.isEmpty()) "还没有题库\n从下方导入文档，或拖入文件 / 粘贴剪贴板" else "没有匹配的题库",
                    style = MaterialTheme.typography.bodySmall,
                    color = extra.inkFaint,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is TreeRow.Header -> {
                            Text(
                                text = row.text,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = extra.inkFaint,
                                modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 8.dp, bottom = 3.dp)
                            )
                        }
                        is TreeRow.Group -> {
                            BankRowItem(
                                bank = row.bank,
                                count = row.children.sumOf { it.questionCount },
                                indent = false,
                                expanded = row.expanded,
                                isGroup = true,
                                selected = selectedBankId == row.bank.id,
                                active = activeBankId == row.bank.id && activeChapter == null,
                                onOpen = { onOpenBank(row.bank.id) },
                                onToggleExpand = { toggleExpand(row.bank) },
                                onTogglePin = {
                                    scope.launch {
                                        runCatching {
                                            container.db.bankDao().setPinned(row.bank.id, !row.bank.pinned, System.currentTimeMillis())
                                        }.onFailure { footerMessage = "操作失败：${it.message}" }
                                    }
                                },
                                onToggleArchive = {
                                    scope.launch {
                                        runCatching {
                                            container.db.bankDao().setArchived(row.bank.id, !row.bank.archived, System.currentTimeMillis())
                                        }.onFailure { footerMessage = "操作失败：${it.message}" }
                                    }
                                },
                                onRename = {
                                    renameTarget = row.bank
                                    renameText = row.bank.name
                                },
                                onExport = null,
                                onGenerateAnswers = null,
                                onDelete = { deleteTarget = row.bank }
                            )
                        }
                        is TreeRow.Bank -> {
                            BankRowItem(
                                bank = row.bank,
                                count = row.bank.questionCount,
                                indent = row.indent,
                                expanded = row.expanded,
                                isGroup = false,
                                selected = selectedBankId == row.bank.id,
                                active = activeBankId == row.bank.id && activeChapter == null,
                                onOpen = { onOpenBank(row.bank.id) },
                                onToggleExpand = { toggleExpand(row.bank) },
                                onTogglePin = {
                                    scope.launch {
                                        runCatching {
                                            container.db.bankDao().setPinned(row.bank.id, !row.bank.pinned, System.currentTimeMillis())
                                        }.onFailure { footerMessage = "操作失败：${it.message}" }
                                    }
                                },
                                onToggleArchive = {
                                    scope.launch {
                                        runCatching {
                                            container.db.bankDao().setArchived(row.bank.id, !row.bank.archived, System.currentTimeMillis())
                                        }.onFailure { footerMessage = "操作失败：${it.message}" }
                                    }
                                },
                                onRename = {
                                    renameTarget = row.bank
                                    renameText = row.bank.name
                                },
                                onExport = {
                                    scope.launch {
                                        exportBankAsQbk(container, row.bank.id).fold(
                                            onSuccess = { file ->
                                                footerMessage = if (file != null) "已导出 ${file.name}" else null
                                            },
                                            onFailure = { e ->
                                                footerMessage = "导出失败：${e.message ?: "未知错误"}"
                                            }
                                        )
                                    }
                                },
                                onGenerateAnswers = { onGenerateAnswers(row.bank) },
                                onDelete = { deleteTarget = row.bank }
                            )
                        }
                        is TreeRow.Chapter -> {
                            val active = activeBankId == row.bankId && activeChapter == row.chapter
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) extra.terracottaSoft.copy(alpha = 0.6f) else Color.Transparent)
                                    .clickable { onOpenChapter(row.bankId, row.chapter) }
                                    .padding(start = if (row.indent) 46.dp else 34.dp, end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    Modifier
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(if (active) extra.terracotta else extra.inkFaint.copy(alpha = 0.55f))
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = row.chapter,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (active) extra.terracottaDeep else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        footerMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = extra.inkSoft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
        HorizontalDivider(color = extra.creamLine)
        Column(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(
                onClick = onImportDocument,
                modifier = Modifier.fillMaxWidth().height(36.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text("+ 导入文档", style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(
                    onClick = onImportShua,
                    modifier = Modifier.weight(1f).height(34.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("导入 .shua", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onImportQbk,
                    modifier = Modifier.weight(1f).height(34.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) {
                    Text("导入 .qbk", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名题库", style = serifTitle(16.sp)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("题库名称") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = renameText.trim()
                        if (name.isNotEmpty()) {
                            scope.launch {
                                runCatching {
                                    container.db.bankDao().rename(target.id, name, System.currentTimeMillis())
                                }.onFailure { footerMessage = "重命名失败：${it.message}" }
                            }
                        }
                        renameTarget = null
                    },
                    enabled = renameText.trim().isNotEmpty()
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除题库", style = serifTitle(16.sp)) },
            text = {
                Text(
                    if (target.isGroup) {
                        "确定删除题库组「${target.name}」吗？组内子题库会保留。"
                    } else {
                        "确定删除「${target.name}」吗？题库中的 ${target.questionCount} 道题及学习记录将一并删除，且不可恢复。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            runCatching { container.bankRepo.deleteBank(target.id) }
                                .onSuccess {
                                    footerMessage = "已删除「${target.name}」"
                                    onBankDeleted(target.id)
                                }
                                .onFailure { footerMessage = "删除失败：${it.message}" }
                        }
                    }
                ) { Text("删除", color = extra.sage) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun BankRowItem(
    bank: QuestionBank,
    count: Int,
    indent: Boolean,
    expanded: Boolean,
    isGroup: Boolean,
    selected: Boolean,
    active: Boolean,
    onOpen: () -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onRename: () -> Unit,
    onExport: (() -> Unit)?,
    onGenerateAnswers: (() -> Unit)?,
    onDelete: () -> Unit
) {
    val extra = shuaColors
    var menuOpen by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    val highlighted = selected || active
    Row(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(shape)
            .background(
                when {
                    active -> extra.terracottaSoft.copy(alpha = 0.85f)
                    selected -> extra.terracottaSoft.copy(alpha = 0.45f)
                    else -> Color.Transparent
                }
            )
            .clickable(onClick = onOpen)
            .padding(start = if (indent) 14.dp else 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onToggleExpand, modifier = Modifier.size(24.dp)) {
            Icon(
                imageVector = if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight,
                contentDescription = if (expanded) "收起" else "展开",
                modifier = Modifier.size(16.dp),
                tint = extra.inkFaint
            )
        }
        Icon(
            imageVector = if (isGroup) Icons.Filled.Folder else Icons.Filled.List,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = if (highlighted) extra.terracotta else extra.inkSoft
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = bank.name,
            style = MaterialTheme.typography.bodySmall.copy(
                fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (highlighted) extra.terracottaDeep else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (bank.pinned) {
            Icon(
                Icons.Filled.PushPin,
                contentDescription = "已置顶",
                modifier = Modifier.size(11.dp),
                tint = extra.terracotta
            )
            Spacer(Modifier.width(3.dp))
        }
        Text(
            text = count.toString(),
            style = monoStyle(10.sp, FontWeight.Medium),
            color = extra.inkFaint,
            maxLines = 1
        )
        Box {
            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Filled.MoreVert, contentDescription = "更多操作", modifier = Modifier.size(15.dp), tint = extra.inkFaint)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(if (bank.pinned) "取消置顶" else "置顶", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = { Icon(Icons.Filled.PushPin, null, Modifier.size(15.dp)) },
                    onClick = {
                        menuOpen = false
                        onTogglePin()
                    }
                )
                DropdownMenuItem(
                    text = { Text(if (bank.archived) "恢复归档" else "归档", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = {
                        Icon(if (bank.archived) Icons.Filled.Unarchive else Icons.Filled.Archive, null, Modifier.size(15.dp))
                    },
                    onClick = {
                        menuOpen = false
                        onToggleArchive()
                    }
                )
                DropdownMenuItem(
                    text = { Text("重命名", style = MaterialTheme.typography.bodySmall) },
                    leadingIcon = { Icon(Icons.Filled.Edit, null, Modifier.size(15.dp)) },
                    onClick = {
                        menuOpen = false
                        onRename()
                    }
                )
                if (onExport != null) {
                    DropdownMenuItem(
                        text = { Text("导出 .qbk", style = MaterialTheme.typography.bodySmall) },
                        leadingIcon = { Icon(Icons.Filled.Save, null, Modifier.size(15.dp)) },
                        onClick = {
                            menuOpen = false
                            onExport()
                        }
                    )
                }
                if (onGenerateAnswers != null) {
                    DropdownMenuItem(
                        text = { Text("AI 补全答案", style = MaterialTheme.typography.bodySmall) },
                        leadingIcon = { Icon(Icons.Filled.AutoAwesome, null, Modifier.size(15.dp)) },
                        onClick = {
                            menuOpen = false
                            onGenerateAnswers()
                        }
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("删除题库", style = MaterialTheme.typography.bodySmall, color = extra.sage) },
                    leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(15.dp), tint = extra.sage) },
                    onClick = {
                        menuOpen = false
                        onDelete()
                    }
                )
            }
        }
    }
}
