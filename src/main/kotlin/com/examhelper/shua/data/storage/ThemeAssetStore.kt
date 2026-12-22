package com.examhelper.shua.data.storage

import androidx.compose.ui.text.font.FontFamily
import com.examhelper.shua.ui.theme.loadCustomFontFamily
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** 自定义主题资产存储：背景图与字体文件，随 .shuatheme 与 .shua 备份迁移。 */
class ThemeAssetStore(private val storage: AppStorage) {
    private val fontCache = ConcurrentHashMap<String, FontFamily>()

    fun isValidAssetName(name: String?): Boolean = isValidAssetNameImpl(name)

    fun resolveBackgroundFile(fileName: String?): File? {
        if (!isValidAssetName(fileName)) return null
        val file = File(storage.themeBackgroundsDir, fileName!!.trim())
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    fun resolveFontFile(fileName: String?): File? {
        if (!isValidAssetName(fileName)) return null
        val file = File(storage.themeFontsDir, fileName!!.trim())
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    /** 读取已导入的 `.ttf` / `.otf` 并包装为 Compose Desktop [FontFamily]（按文件版本缓存）。 */
    fun loadFontFamily(fileName: String?): FontFamily? {
        if (!isValidAssetName(fileName)) return null
        val clean = fileName!!.trim()
        val file = resolveFontFile(clean) ?: return null
        val cacheKey = "$clean:${file.lastModified()}:${file.length()}"
        fontCache[cacheKey]?.let { return it }
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        val family = loadCustomFontFamily(clean, bytes) ?: return null
        fontCache[cacheKey] = family
        return family
    }

    fun clearFontCache(fileName: String? = null) {
        if (fileName == null) {
            fontCache.clear()
        } else {
            val prefix = "${fileName.trim()}:"
            fontCache.keys.removeIf { it.startsWith(prefix) }
        }
    }

    fun saveRawBackgroundBytes(bytes: ByteArray, preferredName: String? = null): String {
        val name = if (isValidAssetName(preferredName)) {
            preferredName!!.trim()
        } else {
            "bg_${sha8(bytes)}.jpg"
        }
        File(storage.themeBackgroundsDir, name).writeBytes(bytes)
        return name
    }

    fun saveRawFontBytes(bytes: ByteArray, preferredName: String? = null): String {
        val name = if (isValidAssetName(preferredName)) {
            preferredName!!.trim()
        } else {
            "font_${sha8(bytes)}.ttf"
        }
        File(storage.themeFontsDir, name).writeBytes(bytes)
        clearFontCache(name)
        return name
    }

    companion object {
        const val MAX_FONT_BYTES = 25 * 1024 * 1024
        private val VALID_NAME_REGEX = Regex("^[a-zA-Z0-9._-]{1,80}$")

        fun isValidAssetNameImpl(name: String?): Boolean {
            val clean = name?.trim().orEmpty()
            if (clean.isEmpty()) return false
            if (clean.contains("..") || clean.contains("/") || clean.contains("\\")) return false
            return VALID_NAME_REGEX.matches(clean)
        }

        fun isValidAssetName(name: String?): Boolean = isValidAssetNameImpl(name)

        fun hasValidFontHeader(bytes: ByteArray): Boolean {
            if (bytes.size < 4) return false
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            if (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) return true
            if (b0 == 'O'.code && b1 == 'T'.code && b2 == 'T'.code && b3 == 'O'.code) return true
            if (b0 == 't'.code && b1 == 'r'.code && b2 == 'u'.code && b3 == 'e'.code) return true
            if (b0 == 't'.code && b1 == 't'.code && b2 == 'c'.code && b3 == 'f'.code) return true
            return false
        }

        private fun sha8(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .take(4)
                .joinToString("") { "%02x".format(it) }
    }
}
