package com.examhelper.shua.data.storage

import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** 知识库富媒体本地存储，支持与 .kbk 压缩包无损互通。 */
class KbImageStore(private val rootDir: File) {
    init {
        if (!rootDir.exists()) rootDir.mkdirs()
    }

    data class StoredAsset(
        val uuid: String,
        val file: File,
        val relativePath: String,
        val mimeType: String,
        val sha256: String,
        val metaJson: String?
    )

    fun saveBytes(
        preferredUuid: String? = null,
        bytes: ByteArray,
        ext: String = "png",
        metaJson: String? = null
    ): StoredAsset {
        val uuid = preferredUuid?.takeIf {
            it.isNotBlank() && !it.contains("..") && !it.contains('/') && !it.contains('\\')
        } ?: UUID.randomUUID().toString()
        val cleanExt = ext.lowercase().trimStart('.').ifBlank { "bin" }
        val fileName = "$uuid.$cleanExt"
        val target = File(rootDir, fileName)
        target.writeBytes(bytes)
        if (!metaJson.isNullOrBlank()) {
            File(rootDir, "$uuid.meta.json").writeText(metaJson, Charsets.UTF_8)
        }
        return StoredAsset(
            uuid = uuid,
            file = target,
            relativePath = fileName,
            mimeType = mimeFromExt(cleanExt),
            sha256 = sha256Hex(bytes),
            metaJson = metaJson
        )
    }

    fun findByUuid(uuid: String): StoredAsset? {
        if (uuid.isBlank() || uuid.contains("..") || uuid.contains('/') || uuid.contains('\\')) return null
        val match = rootDir.listFiles()?.firstOrNull { file ->
            file.isFile && !file.name.endsWith(".meta.json") && file.nameWithoutExtension == uuid
        } ?: return null
        val bytes = match.readBytes()
        val metaFile = File(rootDir, "$uuid.meta.json")
        val meta = if (metaFile.isFile) metaFile.readText(Charsets.UTF_8) else null
        return StoredAsset(
            uuid = uuid,
            file = match,
            relativePath = match.name,
            mimeType = mimeFromExt(match.extension),
            sha256 = sha256Hex(bytes),
            metaJson = meta
        )
    }

    fun resolveMarkdownImages(srcs: Set<String>): Map<String, File> {
        val out = LinkedHashMap<String, File>()
        srcs.forEach { src ->
            val clean = src.trim().substringBefore('?').substringBefore('#')
            when {
                clean.startsWith("shua://asset/") -> {
                    val uuid = clean.removePrefix("shua://asset/").trim()
                    findByUuid(uuid)?.file?.let { file ->
                        out[src.trim()] = file
                        out[clean] = file
                    }
                }
                clean.startsWith("assets/") -> {
                    val name = clean.removePrefix("assets/").trim()
                    if (!name.contains("..") && !name.contains('\\')) {
                        val direct = File(rootDir, name)
                        if (direct.isFile) {
                            out[src.trim()] = direct
                            out[clean] = direct
                        }
                    }
                }
            }
        }
        return out
    }

    private fun mimeFromExt(ext: String): String = when (ext.lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "html", "htm" -> "text/html"
        else -> "application/octet-stream"
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}