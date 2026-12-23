package com.examhelper.shua.ui.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.FilenameFilter
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

/**
 * 桌面端原生文件对话框（Windows 使用 `java.awt.FileDialog` 原生控件）。
 * 对话框调用被投递到 AWT EDT 执行，避免在 Compose 主线程阻塞造成死锁。
 */
object DesktopFileDialogs {
    /** 规整扩展名：去掉前导点、转小写、过滤非法字符并去重。 */
    fun normalizeExtensions(extensions: List<String>): List<String> = extensions
        .map { it.trim().removePrefix(".").lowercase() }
        .filter { ext -> ext.isNotEmpty() && ext.all { it.isLetterOrDigit() } }
        .distinct()

    /** 文件名是否匹配扩展名列表；列表为空表示不限制。 */
    fun matchesExtension(fileName: String?, extensions: List<String>): Boolean {
        val normalized = normalizeExtensions(extensions)
        if (normalized.isEmpty()) return true
        val name = fileName?.trim().orEmpty()
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.length - 1) return false
        return name.substring(dot + 1).lowercase() in normalized
    }

    /** 供非 Windows 平台使用的 [FilenameFilter]。 */
    fun filenameFilter(extensions: List<String>): FilenameFilter =
        FilenameFilter { _, name -> matchesExtension(name, extensions) }

    /** Windows 原生对话框的通配符过滤串：`*.ttf;*.otf`；无限制时为 `*.*`。 */
    fun wildcardPattern(extensions: List<String>): String {
        val normalized = normalizeExtensions(extensions)
        return if (normalized.isEmpty()) "*.*" else normalized.joinToString(";") { "*.$it" }
    }

    /** 保存时若用户未输入扩展名，则补上第一个允许的扩展名。 */
    fun ensureExtension(file: File, extensions: List<String>): File {
        val normalized = normalizeExtensions(extensions)
        if (normalized.isEmpty() || matchesExtension(file.name, normalized)) return file
        return File(file.parentFile, "${file.name}.${normalized.first()}")
    }

    suspend fun pickOpenFile(
        title: String,
        extensions: List<String> = emptyList(),
        parent: Frame? = null
    ): File? = withContext(Dispatchers.IO) {
        runOnEdt {
            val normalized = normalizeExtensions(extensions)
            val dialog = FileDialog(parent, title, FileDialog.LOAD)
            try {
                if (normalized.isNotEmpty()) {
                    dialog.file = wildcardPattern(normalized)
                    dialog.filenameFilter = filenameFilter(normalized)
                }
                dialog.isVisible = true
                val selectedName = dialog.file
                val directory = dialog.directory
                if (selectedName == null || directory == null) {
                    null
                } else {
                    val selected = File(directory, selectedName)
                    if (selected.isFile) selected else null
                }
            } finally {
                dialog.dispose()
            }
        }
    }

    suspend fun pickOpenFiles(
        title: String,
        extensions: List<String> = emptyList()
    ): List<File> = withContext(Dispatchers.IO) {
        runOnEdt {
            val normalized = normalizeExtensions(extensions)
            val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
            try {
                dialog.isMultipleMode = true
                if (normalized.isNotEmpty()) {
                    dialog.file = wildcardPattern(normalized)
                    dialog.filenameFilter = filenameFilter(normalized)
                }
                dialog.isVisible = true
                dialog.files
                    ?.filterTo(mutableListOf()) { it.isFile }
                    ?: emptyList()
            } finally {
                dialog.dispose()
            }
        }
    }

    suspend fun pickSaveFile(
        title: String,
        suggestedFileName: String,
        extensions: List<String> = emptyList(),
        parent: Frame? = null
    ): File? = withContext(Dispatchers.IO) {
        runOnEdt {
            val normalized = normalizeExtensions(extensions)
            val dialog = FileDialog(parent, title, FileDialog.SAVE)
            try {
                dialog.file = suggestedFileName.trim().ifBlank {
                    if (normalized.isEmpty()) "*.*" else "untitled.${normalized.first()}"
                }
                if (normalized.isNotEmpty()) {
                    dialog.filenameFilter = filenameFilter(normalized)
                }
                dialog.isVisible = true
                val selectedName = dialog.file
                val directory = dialog.directory
                if (selectedName == null || directory == null) {
                    null
                } else {
                    ensureExtension(File(directory, selectedName), normalized)
                }
            } finally {
                dialog.dispose()
            }
        }
    }

    private suspend fun <T> runOnEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        val result = AtomicReference<Result<T>>()
        SwingUtilities.invokeAndWait { result.set(runCatching(block)) }
        return result.get().getOrThrow()
    }
}

/**
 * 使用 Skia 解码图片字节为 Compose [ImageBitmap]；空数据或损坏数据安全返回 null。
 */
fun loadImageBitmap(bytes: ByteArray): ImageBitmap? {
    if (bytes.isEmpty()) return null
    return runCatching {
        Image.makeFromEncoded(bytes).toComposeImageBitmap()
    }.getOrNull()
}
