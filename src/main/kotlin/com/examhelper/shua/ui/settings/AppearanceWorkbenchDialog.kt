package com.examhelper.shua.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.FontDownload
import androidx.compose.material.icons.filled.Image as ImageIcon
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.examhelper.shua.data.export.ShuaThemeArchive
import com.examhelper.shua.data.settings.AppSettings
import com.examhelper.shua.data.settings.SettingsStore
import com.examhelper.shua.data.storage.ThemeAssetStore
import com.examhelper.shua.ui.platform.DesktopFileDialogs
import com.examhelper.shua.ui.platform.loadImageBitmap
import com.examhelper.shua.ui.theme.CustomThemeConfig
import com.examhelper.shua.ui.theme.GlassIconButton
import com.examhelper.shua.ui.theme.ThemeBundle
import com.examhelper.shua.ui.theme.UiStyle
import com.examhelper.shua.ui.theme.applyCustomTheme
import com.examhelper.shua.ui.theme.formatHexColor
import com.examhelper.shua.ui.theme.monoStyle
import com.examhelper.shua.ui.theme.parseHexColor
import com.examhelper.shua.ui.theme.serifTitle
import com.examhelper.shua.ui.theme.shuaColors
import com.examhelper.shua.ui.theme.themeSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 桌面端「外观与主题工作台」对话框：
 * 预设主题画廊、显示缩放、自定义配色/圆角/玻璃/字体/壁纸、Token JSON 编辑、方案保存与 .shuatheme 归档。
 */
@Composable
fun AppearanceWorkbenchDialog(
    settings: AppSettings,
    settingsStore: SettingsStore,
    themeAssetStore: ThemeAssetStore,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val stored by settingsStore.settings.collectAsState()
    val state = stored
    val extra = shuaColors
    val systemDark = isSystemInDarkTheme()
    val effectiveDark = state.darkMode ?: systemDark

    val fallbackCustom = remember(state.uiStyle) { CustomThemeConfig.fromPreset(state.uiStyle) }
    val customTheme = state.customTheme ?: fallbackCustom

    val previewBundle = remember(state.uiStyle, state.customThemeEnabled, state.customTheme, effectiveDark) {
        if (state.customThemeEnabled) {
            applyCustomTheme(
                base = themeSpec(UiStyle.fromId(customTheme.baseStyle), effectiveDark),
                custom = customTheme,
                dark = effectiveDark
            )
        } else {
            themeSpec(state.uiStyle, effectiveDark)
        }
    }

    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(status) {
        if (status != null) {
            delay(4500)
            status = null
        }
    }

    fun updateCustom(transform: (CustomThemeConfig) -> CustomThemeConfig) {
        val latest = settingsStore.settings.value
        val base = latest.customTheme ?: fallbackCustom
        val next = transform(base).clamped()
        scope.launch {
            settingsStore.setCustomTheme(next)
            if (!latest.customThemeEnabled) settingsStore.setCustomThemeEnabled(true)
        }
    }

    var jsonDraft by remember { mutableStateOf(customTheme.toPrettyJson()) }
    var jsonDirty by remember { mutableStateOf(false) }
    LaunchedEffect(customTheme) {
        if (!jsonDirty) jsonDraft = customTheme.toPrettyJson()
    }
    val parsedJson = remember(jsonDraft) { CustomThemeConfig.fromJson(jsonDraft) }

    var saveName by remember(settings.customTheme?.name) {
        mutableStateOf(settings.customTheme?.name ?: customTheme.name)
    }

    fun applyConfigToEditor(cfg: CustomThemeConfig) {
        jsonDirty = false
        jsonDraft = cfg.toPrettyJson()
    }

    fun pickFont() {
        scope.launch {
            val file = DesktopFileDialogs.pickOpenFile(
                title = "选择自定义字体（.ttf / .otf）",
                extensions = listOf("ttf", "otf")
            ) ?: return@launch
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = file.readBytes()
                    if (bytes.isEmpty()) error("字体文件为空")
                    if (bytes.size > ThemeAssetStore.MAX_FONT_BYTES) error("字体文件不能超过 25 MB")
                    if (!ThemeAssetStore.hasValidFontHeader(bytes)) error("无效的字体文件（仅支持 .ttf / .otf）")
                    themeAssetStore.saveRawFontBytes(bytes, preferredName = preferredAssetName(file.name, "font"))
                }
            }
            result.onSuccess { savedName ->
                updateCustom {
                    it.copy(
                        customFontFile = savedName,
                        titleFontMode = CustomThemeConfig.FONT_CUSTOM,
                        bodyFontMode = CustomThemeConfig.FONT_CUSTOM
                    )
                }
                status = "已导入自定义字体：$savedName"
            }.onFailure { e ->
                status = "字体导入失败：${e.message?.take(80) ?: "未知错误"}"
            }
        }
    }

    fun pickWallpaper() {
        scope.launch {
            val file = DesktopFileDialogs.pickOpenFile(
                title = "选择背景图片",
                extensions = listOf("jpg", "jpeg", "png", "webp", "bmp")
            ) ?: return@launch
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = file.readBytes()
                    if (bytes.isEmpty()) error("图片文件为空")
                    if (loadImageBitmap(bytes) == null) error("不支持的图片格式")
                    themeAssetStore.saveRawBackgroundBytes(bytes, preferredName = preferredAssetName(file.name, "bg"))
                }
            }
            result.onSuccess { savedName ->
                updateCustom { it.copy(backgroundImageFile = savedName) }
                status = "已导入背景图片：$savedName"
            }.onFailure { e ->
                status = "背景导入失败：${e.message?.take(80) ?: "未知错误"}"
            }
        }
    }

    fun exportTheme() {
        scope.launch {
            val cfg = customTheme.clamped()
            val target = DesktopFileDialogs.pickSaveFile(
                title = "导出主题包",
                suggestedFileName = ShuaThemeArchive.suggestedFileName(cfg.name),
                extensions = listOf("shuatheme")
            ) ?: return@launch
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bgBytes = themeAssetStore.resolveBackgroundFile(cfg.backgroundImageFile)?.readBytes()
                    val fontBytes = themeAssetStore.resolveFontFile(cfg.customFontFile)?.readBytes()
                    val bytes = ShuaThemeArchive.build(cfg, bgBytes, fontBytes)
                    target.writeBytes(bytes)
                }
                cfg.name
            }
            result.onSuccess { name ->
                status = "已导出主题「$name」→ ${target.name}"
            }.onFailure { e ->
                status = "导出失败：${e.message?.take(80) ?: "未知错误"}"
            }
        }
    }

    fun importTheme() {
        scope.launch {
            val source = DesktopFileDialogs.pickOpenFile(
                title = "导入 .shuatheme 主题包",
                extensions = listOf("shuatheme", "json")
            ) ?: return@launch
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val bytes = source.readBytes()
                    val archive = ShuaThemeArchive.read(bytes).getOrThrow()
                    val savedBg = archive.backgroundBytes?.let { bg ->
                        val name = archive.config.backgroundImageFile
                            ?.takeIf { themeAssetStore.isValidAssetName(it) }
                            ?: "bg_imp_${System.currentTimeMillis() % 100000}.${archive.backgroundExt}"
                        themeAssetStore.saveRawBackgroundBytes(bg, preferredName = name)
                    }
                    val savedFont = archive.fontBytes?.let { fb ->
                        val name = archive.config.customFontFile
                            ?.takeIf { themeAssetStore.isValidAssetName(it) }
                            ?: "font_imp_${System.currentTimeMillis() % 100000}.${archive.fontExt}"
                        themeAssetStore.saveRawFontBytes(fb, preferredName = name)
                    }
                    archive.config.copy(
                        id = "custom_${System.currentTimeMillis()}",
                        backgroundImageFile = savedBg,
                        customFontFile = savedFont
                    ).clamped()
                }
            }
            result.onSuccess { cfg ->
                settingsStore.setCustomTheme(cfg)
                settingsStore.setCustomThemeEnabled(true)
                settingsStore.saveCustomThemePreset(cfg)
                applyConfigToEditor(cfg)
                status = "已导入并应用主题「${cfg.name}」"
            }.onFailure { e ->
                status = "导入失败：${e.message?.take(80) ?: "文件格式无效"}"
            }
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.width(1020.dp).height(780.dp),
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
                            "外观与主题工作台",
                            style = serifTitle(22.sp, FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            "8 套预设 · 自定义配色/字体/壁纸 · Token JSON · .shuatheme 归档",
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
                            modifier = Modifier.width(320.dp)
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
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 1. 深浅色模式
                    WorkbenchSection(title = "深浅色模式") {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                Triple(null, "跟随系统", state.darkMode == null),
                                Triple(false, "日间", state.darkMode == false),
                                Triple(true, "夜间", state.darkMode == true)
                            ).forEach { (value, label, selected) ->
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        scope.launch {
                                            settingsStore.setDarkMode(value)
                                            status = "显示模式：$label"
                                        }
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // 2. 8 款预设主题
                    WorkbenchSection(title = "预设主题（8 款）") {
                        UiStyle.entries.chunked(4).forEach { row ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                row.forEach { style ->
                                    PresetThemeCard(
                                        style = style,
                                        isDark = effectiveDark,
                                        selected = !state.customThemeEnabled && state.uiStyle == style,
                                        onClick = {
                                            scope.launch {
                                                settingsStore.setUiStyle(style)
                                                settingsStore.setCustomThemeEnabled(false)
                                                status = "已切换预设：${style.label}"
                                            }
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    // 3. 显示设置
                    WorkbenchSection(title = "显示设置") {
                        WorkbenchSlider(
                            title = "字体缩放",
                            value = state.fontScale,
                            range = 0.85f..1.35f,
                            format = { "%.2fx".format(it) }
                        ) { v -> scope.launch { settingsStore.setFontScale(v) } }
                        WorkbenchSlider(
                            title = "界面缩放",
                            value = state.uiScale,
                            range = 0.80f..1.25f,
                            format = { "%.2fx".format(it) }
                        ) { v -> scope.launch { settingsStore.setUiScale(v) } }
                        WorkbenchSwitchRow(
                            title = "连续学习奖励",
                            subtitle = "开启后连续学习天数会展示奖励提示",
                            checked = state.streakRewardEnabled,
                            onCheckedChange = { v -> scope.launch { settingsStore.setStreakRewardEnabled(v) } }
                        )
                    }

                    // 4. 自定义主题
                    WorkbenchSection(title = "自定义主题") {
                        LiveThemePreviewStrip(previewBundle)
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "启用自定义主题",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    if (state.customThemeEnabled) "当前正在使用：${customTheme.name}"
                                    else "开启后覆盖预设配色、材质、圆角、字体与背景",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = state.customThemeEnabled,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        if (enabled && state.customTheme == null) {
                                            settingsStore.setCustomTheme(fallbackCustom)
                                        }
                                        settingsStore.setCustomThemeEnabled(enabled)
                                    }
                                }
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val fresh = CustomThemeConfig.fromPreset(state.uiStyle)
                                    scope.launch {
                                        settingsStore.setCustomTheme(fresh)
                                        settingsStore.setCustomThemeEnabled(true)
                                        applyConfigToEditor(fresh)
                                        status = "已基于「${state.uiStyle.label}」生成自定义主题"
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("从当前预设生成", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            TextButton(onClick = {
                                val fresh = CustomThemeConfig.fromPreset(state.uiStyle)
                                scope.launch {
                                    settingsStore.setCustomTheme(fresh)
                                    settingsStore.setCustomThemeEnabled(false)
                                    applyConfigToEditor(fresh)
                                    status = "已还原为预设默认外观"
                                }
                            }) { Text("还原默认") }
                        }

                        HorizontalDivider(color = extra.creamLine)
                        Text("基础风格", style = MaterialTheme.typography.labelLarge)
                        UiStyle.entries.chunked(4).forEach { row ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                row.forEach { style ->
                                    FilterChip(
                                        selected = customTheme.baseStyle == style.id,
                                        onClick = { updateCustom { it.copy(baseStyle = style.id) } },
                                        label = {
                                            Text(style.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = extra.creamLine)
                        Text("核心配色（Hex）", style = MaterialTheme.typography.labelLarge)
                        val colorFields = listOf(
                            Triple("主色 primary", customTheme.primaryHex) { hex: String -> updateCustom { it.copy(primaryHex = hex) } },
                            Triple("背景 background", customTheme.canvasHex) { hex: String -> updateCustom { it.copy(canvasHex = hex) } },
                            Triple("表面 surface", customTheme.surfaceHex) { hex: String -> updateCustom { it.copy(surfaceHex = hex) } },
                            Triple("文字 onSurface", customTheme.inkHex) { hex: String -> updateCustom { it.copy(inkHex = hex) } },
                            Triple("描边 outline", customTheme.borderHex) { hex: String -> updateCustom { it.copy(borderHex = hex) } },
                            Triple("强调 accent", customTheme.amberHex) { hex: String -> updateCustom { it.copy(amberHex = hex) } }
                        )
                        colorFields.chunked(2).forEach { pair ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { (label, hex, apply) ->
                                    HexColorField(
                                        label = label,
                                        value = hex,
                                        onApply = apply,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = extra.creamLine)
                        Text("材质与几何", style = MaterialTheme.typography.labelLarge)
                        WorkbenchSlider(
                            title = "卡片圆角",
                            value = customTheme.cardRadiusDp,
                            range = 0f..32f,
                            format = { "${it.roundToInt()} dp" }
                        ) { v -> updateCustom { it.copy(cardRadiusDp = v) } }
                        WorkbenchSlider(
                            title = "描边宽度",
                            value = customTheme.borderWidthDp,
                            range = 0f..3f,
                            format = { "%.1f dp".format(it) }
                        ) { v -> updateCustom { it.copy(borderWidthDp = v) } }
                        WorkbenchSlider(
                            title = "玻璃 Alpha",
                            value = customTheme.glassAlpha,
                            range = 0.45f..1f,
                            format = { "${(it * 100).roundToInt()}%" }
                        ) { v -> updateCustom { it.copy(glassAlpha = v) } }
                        WorkbenchSwitchRow(
                            title = "液态玻璃质感",
                            subtitle = "卡片与悬浮栏叠加柔光半透材质",
                            checked = customTheme.useGlass,
                            onCheckedChange = { v ->
                                updateCustom { it.copy(useGlass = v, flatSurface = if (v) false else it.flatSurface) }
                            }
                        )
                        WorkbenchSwitchRow(
                            title = "零阴影平面线框",
                            subtitle = "适合极简 / 墨水屏风格",
                            checked = customTheme.flatSurface,
                            onCheckedChange = { v ->
                                updateCustom { it.copy(flatSurface = v, useGlass = if (v) false else it.useGlass) }
                            }
                        )

                        HorizontalDivider(color = extra.creamLine)
                        Text("字体", style = MaterialTheme.typography.labelLarge)
                        val hasCustomFont = !customTheme.customFontFile.isNullOrBlank()
                        Text("标题字体", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FontModeChips(
                            selected = customTheme.titleFontMode,
                            hasCustomFont = hasCustomFont,
                            onSelect = { mode -> updateCustom { it.copy(titleFontMode = mode) } }
                        )
                        Text("正文字体", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FontModeChips(
                            selected = customTheme.bodyFontMode,
                            hasCustomFont = hasCustomFont,
                            onSelect = { mode -> updateCustom { it.copy(bodyFontMode = mode) } }
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { pickFont() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Filled.FontDownload, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (hasCustomFont) "更换 .ttf / .otf" else "选择 .ttf / .otf")
                            }
                            if (hasCustomFont) {
                                TextButton(onClick = {
                                    updateCustom {
                                        it.copy(
                                            customFontFile = null,
                                            titleFontMode = if (it.titleFontMode == CustomThemeConfig.FONT_CUSTOM) CustomThemeConfig.FONT_SERIF else it.titleFontMode,
                                            bodyFontMode = if (it.bodyFontMode == CustomThemeConfig.FONT_CUSTOM) CustomThemeConfig.FONT_SANS else it.bodyFontMode
                                        )
                                    }
                                    status = "已清除自定义字体"
                                }) { Text("清除字体", color = extra.sage) }
                            }
                        }
                        customTheme.customFontFile?.let { f ->
                            Text(
                                "已加载字体：$f",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        HorizontalDivider(color = extra.creamLine)
                        Text("背景壁纸", style = MaterialTheme.typography.labelLarge)
                        val bgFile = remember(customTheme.backgroundImageFile) {
                            themeAssetStore.resolveBackgroundFile(customTheme.backgroundImageFile)
                        }
                        val bgBitmap = remember(bgFile?.absolutePath, bgFile?.lastModified()) {
                            bgFile?.let { runCatching { loadImageBitmap(it.readBytes()) }.getOrNull() }
                        }
                        if (bgBitmap != null) {
                            Image(
                                bitmap = bgBitmap,
                                contentDescription = "背景预览",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(1.dp, extra.creamLineStrong, RoundedCornerShape(10.dp))
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { pickWallpaper() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Filled.ImageIcon, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (bgFile != null) "更换背景图片" else "选择背景图片")
                            }
                            if (bgFile != null) {
                                TextButton(onClick = {
                                    updateCustom { it.copy(backgroundImageFile = null) }
                                    status = "已清除背景图片"
                                }) { Text("清除壁纸", color = extra.sage) }
                            }
                        }
                        WorkbenchSlider(
                            title = "壁纸不透明度",
                            value = customTheme.backgroundAlpha,
                            range = 0f..0.8f,
                            format = { "${(it * 100).roundToInt()}%" }
                        ) { v -> updateCustom { it.copy(backgroundAlpha = v) } }
                        WorkbenchSlider(
                            title = "壁纸模糊度",
                            value = customTheme.backgroundBlurDp,
                            range = 0f..28f,
                            format = { "${it.roundToInt()} dp" }
                        ) { v -> updateCustom { it.copy(backgroundBlurDp = v) } }
                        WorkbenchSlider(
                            title = "文字保护遮罩",
                            value = customTheme.backgroundScrimAlpha,
                            range = 0f..0.75f,
                            format = { "${(it * 100).roundToInt()}%" }
                        ) { v -> updateCustom { it.copy(backgroundScrimAlpha = v) } }
                    }

                    // 5. Token JSON 编辑器
                    WorkbenchSection(title = "Token JSON 编辑器") {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Filled.Code, null, Modifier.size(16.dp), tint = extra.terracotta)
                            Text(
                                "可直接编辑 CustomThemeConfig 原始 JSON，实时校验后应用",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedTextField(
                            value = jsonDraft,
                            onValueChange = {
                                jsonDraft = it
                                jsonDirty = true
                            },
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            minLines = 10,
                            maxLines = 16,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )
                        parsedJson.fold(
                            onSuccess = { cfg ->
                                Text(
                                    "✓ JSON 有效：${cfg.name} · 基础风格 ${UiStyle.fromId(cfg.baseStyle).label}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extra.verdant
                                )
                            },
                            onFailure = { err ->
                                Text(
                                    "JSON 解析失败：${err.message?.take(140) ?: "格式错误"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = extra.sage
                                )
                            }
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    parsedJson.getOrNull()?.let {
                                        jsonDraft = it.toPrettyJson()
                                        jsonDirty = true
                                    }
                                },
                                enabled = parsedJson.isSuccess,
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("格式化") }
                            OutlinedButton(
                                onClick = {
                                    jsonDirty = false
                                    jsonDraft = customTheme.toPrettyJson()
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Filled.Refresh, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("同步当前")
                            }
                            Spacer(Modifier.weight(1f))
                            Button(
                                onClick = {
                                    val cfg = parsedJson.getOrNull() ?: return@Button
                                    scope.launch {
                                        settingsStore.setCustomTheme(cfg)
                                        settingsStore.setCustomThemeEnabled(true)
                                        applyConfigToEditor(cfg)
                                        status = "已应用 JSON 主题：${cfg.name}"
                                    }
                                },
                                enabled = parsedJson.isSuccess,
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("应用 JSON") }
                        }
                    }

                    // 6. 已保存方案与 .shuatheme 归档
                    WorkbenchSection(title = "已保存方案与 .shuatheme 归档") {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = saveName,
                                onValueChange = { saveName = it.take(40) },
                                label = { Text("方案名称") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            Button(
                                onClick = {
                                    val clean = saveName.trim().ifBlank { customTheme.name }.take(40)
                                    val entry = customTheme.copy(
                                        id = "custom_${System.currentTimeMillis()}",
                                        name = clean
                                    ).clamped()
                                    scope.launch {
                                        settingsStore.setCustomTheme(entry)
                                        settingsStore.setCustomThemeEnabled(true)
                                        settingsStore.saveCustomThemePreset(entry)
                                        applyConfigToEditor(entry)
                                        status = "已保存方案「$clean」"
                                    }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Filled.Save, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("保存当前主题")
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { exportTheme() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("导出 .shuatheme", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            OutlinedButton(
                                onClick = { importTheme() },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(Icons.Filled.FileOpen, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("导入 .shuatheme", maxLines = 1)
                            }
                        }

                        if (state.savedCustomThemes.isEmpty()) {
                            Text(
                                "还没有保存的主题方案。调整上方自定义主题后点击「保存当前主题」。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            HorizontalDivider(color = extra.creamLine)
                            Text("已保存方案（${state.savedCustomThemes.size}）", style = MaterialTheme.typography.labelLarge)
                            state.savedCustomThemes.forEach { preset ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                        .clickable {
                                            scope.launch {
                                                settingsStore.setCustomTheme(preset.clamped())
                                                settingsStore.setCustomThemeEnabled(true)
                                                applyConfigToEditor(preset)
                                                status = "已套用方案「${preset.name}」"
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(parseHexColor(preset.primaryHex) ?: extra.terracotta)
                                    )
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            preset.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "基础：${UiStyle.fromId(preset.baseStyle).label} · 圆角 ${preset.cardRadiusDp.roundToInt()} dp",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    TextButton(onClick = {
                                        scope.launch {
                                            settingsStore.setCustomTheme(preset.clamped())
                                            settingsStore.setCustomThemeEnabled(true)
                                            applyConfigToEditor(preset)
                                            status = "已套用方案「${preset.name}」"
                                        }
                                    }) { Text("应用") }
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                settingsStore.deleteCustomThemePreset(preset.id)
                                                status = "已删除方案「${preset.name}」"
                                            }
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = "删除方案",
                                            tint = extra.sage,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            "提示：自定义主题（含配图与字体）会随「.shua 学习包导出」一并备份迁移。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

private fun preferredAssetName(originalName: String, fallbackPrefix: String): String? {
    val clean = originalName.trim()
    if (ThemeAssetStore.isValidAssetName(clean)) return clean
    val ext = clean.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }
    if (ext.isEmpty()) return null
    val base = clean.substringBeforeLast('.')
        .map { if (it.isLetterOrDigit() || it == '_' || it == '-') it else '_' }
        .joinToString("")
        .take(60)
        .trim('_')
    val candidate = "${base.ifBlank { fallbackPrefix }}.$ext".take(80)
    return candidate.takeIf { ThemeAssetStore.isValidAssetName(it) }
}

@Composable
private fun WorkbenchSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val extra = shuaColors
    val shape = RoundedCornerShape(extra.cardRadius.coerceIn(8.dp, 24.dp))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title,
            style = serifTitle(15.sp, FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(MaterialTheme.colorScheme.surface)
                .border(extra.borderWidth.coerceAtLeast(0.5.dp), extra.creamLineStrong, shape)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
private fun PresetThemeCard(
    style: UiStyle,
    isDark: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spec = remember(style, isDark) { themeSpec(style, isDark) }
    val cs = spec.colorScheme
    val p = spec.extra
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (selected) cs.primaryContainer.copy(alpha = 0.55f) else cs.surface)
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) cs.primary else p.creamLineStrong,
                shape
            )
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(62.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(cs.background)
                .border(0.75.dp, p.creamLine, RoundedCornerShape(8.dp))
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.width(30.dp).height(4.dp).background(cs.primary, RoundedCornerShape(2.dp)))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.size(6.dp).background(cs.tertiary, CircleShape))
                    Box(Modifier.size(6.dp).background(p.verdant, CircleShape))
                }
            }
            val miniCardShape = RoundedCornerShape((p.cardRadius / 3f).coerceIn(3.dp, 8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(miniCardShape)
                    .background(cs.surface)
                    .border(0.75.dp, p.creamLineStrong, miniCardShape)
                    .padding(horizontal = 5.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(Modifier.width(40.dp).height(4.dp).background(p.inkSoft.copy(alpha = 0.7f), RoundedCornerShape(2.dp)))
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.width(16.dp).height(3.dp).background(cs.primary, RoundedCornerShape(2.dp)))
                Box(Modifier.width(24.dp).height(3.dp).background(p.inkFaint.copy(alpha = 0.5f), RoundedCornerShape(2.dp)))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                style.label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = p.titleFont,
                    fontWeight = FontWeight.SemiBold
                ),
                color = p.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = "已选中",
                    tint = cs.primary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
        Text(
            style.subtitle,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = p.inkSoft,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LiveThemePreviewStrip(bundle: ThemeBundle) {
    val cs = bundle.colorScheme
    val p = bundle.extra
    val shape = RoundedCornerShape(p.cardRadius.coerceIn(6.dp, 24.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(cs.background)
            .border(p.borderWidth.coerceAtLeast(0.5.dp), p.creamLineStrong, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "实时预览 · 刷了个题",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = p.titleFont,
                    fontWeight = FontWeight.SemiBold
                ),
                color = cs.onBackground
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(p.chipRadius))
                        .background(p.verdantSoft)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("答对", style = MaterialTheme.typography.labelMedium, color = p.verdant)
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(p.chipRadius))
                        .background(p.sageSoft)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("待改", style = MaterialTheme.typography.labelMedium, color = p.sage)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "正文字体与圆角将立即应用于全站页面",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(p.chipRadius))
                    .background(cs.primary)
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text("主按钮", style = MaterialTheme.typography.labelMedium, color = cs.onPrimary)
            }
        }
    }
}

@Composable
private fun HexColorField(
    label: String,
    value: String,
    onApply: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var text by remember { mutableStateOf(value.uppercase()) }
    LaunchedEffect(value) {
        val normalized = parseHexColor(text)?.let(::formatHexColor)
        if (normalized != value) text = value.uppercase()
    }
    val parsed = parseHexColor(text)
    Row(
        modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(parsed ?: Color.Gray)
                .border(1.dp, shuaColors.creamLineStrong, CircleShape)
        )
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = text,
                onValueChange = { raw ->
                    val next = raw.take(9)
                    text = next
                    parseHexColor(next)?.let { onApply(formatHexColor(it)) }
                },
                singleLine = true,
                isError = parsed == null,
                textStyle = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp)
            )
        }
    }
}

@Composable
private fun FontModeChips(
    selected: String,
    hasCustomFont: Boolean,
    onSelect: (String) -> Unit
) {
    val options = buildList {
        add(CustomThemeConfig.FONT_SANS to "无衬线")
        add(CustomThemeConfig.FONT_SERIF to "衬线")
        add(CustomThemeConfig.FONT_MONO to "等宽")
        if (hasCustomFont) add(CustomThemeConfig.FONT_CUSTOM to "自定义")
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { (mode, label) ->
            FilterChip(
                selected = selected == mode,
                onClick = { onSelect(mode) },
                label = { Text(label) }
            )
        }
    }
}

@Composable
private fun WorkbenchSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun WorkbenchSlider(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: (Float) -> String,
    onCommit: (Float) -> Unit
) {
    var live by remember { mutableStateOf(value.coerceIn(range.start, range.endInclusive)) }
    LaunchedEffect(value) { live = value.coerceIn(range.start, range.endInclusive) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(format(live), style = monoStyle(12.sp, FontWeight.Medium), color = shuaColors.terracotta)
        }
        Slider(
            value = live,
            onValueChange = { live = it },
            onValueChangeFinished = { onCommit(live) },
            valueRange = range,
            modifier = Modifier.fillMaxWidth().height(30.dp)
        )
    }
}
