package com.examhelper.shua.data.storage

import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** 题目配图本地存储：数据库和 JSON 只保存裸文件名。 */
class QuestionImageStore(private val storage: AppStorage) {
    private val permanentDir: File get() = storage.questionImagesDir

    fun isValidFileName(name: String): Boolean = isValidFileNameImpl(name)

    fun resolveFile(fileName: String, extraDirs: List<File> = emptyList()): File? {
        if (!isValidFileName(fileName)) return null
        val permanent = File(permanentDir, fileName)
        if (permanent.isFile) return permanent
        for (dir in extraDirs) {
            val file = File(dir, fileName)
            if (file.isFile) return file
        }
        return null
    }

    fun saveBytes(
        bytes: ByteArray,
        ext: String,
        dir: File = permanentDir,
        preferredName: String? = null
    ): String? {
        val cleanExt = ext.lowercase().trimStart('.')
        if (cleanExt !in RASTER_EXTS) return null
        if (bytes.size < MIN_IMAGE_BYTES) return null
        storage.ensureDir(dir)
        val name = if (preferredName != null && isValidFileName(preferredName)) {
            preferredName
        } else {
            newFileName(cleanExt)
        }
        File(dir, name).writeBytes(bytes)
        return name
    }

    fun saveFile(source: File, preferredName: String? = null): String? {
        val ext = source.extension.lowercase().ifBlank { "jpg" }
        return saveBytes(source.readBytes(), ext, permanentDir, preferredName)
    }

    fun promoteStagedImages(stagingDir: File?, referencedNames: Collection<String>) {
        if (stagingDir == null || !stagingDir.isDirectory || referencedNames.isEmpty()) return
        val destDir = permanentDir
        storage.ensureDir(destDir)
        referencedNames.distinct().forEach { name ->
            if (!isValidFileName(name)) return@forEach
            val source = File(stagingDir, name)
            val destination = File(destDir, name)
            if (source.isFile && !destination.exists()) {
                source.copyTo(destination, overwrite = false)
            }
        }
    }

    fun pruneOrphans(referencedNames: Set<String>) {
        val dir = permanentDir
        if (!dir.isDirectory) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name !in referencedNames) {
                runCatching { file.delete() }
            }
        }
    }

    companion object {
        private val SAFE_NAME_RE = Regex("^[A-Za-z0-9._-]+$")
        private val RASTER_EXTS = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")
        private const val MIN_IMAGE_BYTES = 512
        private val seq = AtomicInteger(0)

        fun isValidFileNameImpl(name: String): Boolean {
            if (name.isBlank() || name.length > 120) return false
            if (name.contains("..") || name.contains('/') || name.contains('\\')) return false
            return SAFE_NAME_RE.matches(name)
        }

        fun isValidFileName(name: String): Boolean = isValidFileNameImpl(name)

        fun newFileName(ext: String = "jpg"): String {
            val cleanExt = ext.lowercase().trimStart('.').takeIf { it in RASTER_EXTS } ?: "jpg"
            val uid = UUID.randomUUID().toString().replace("-", "").take(8)
            val number = seq.incrementAndGet()
            return "qimg_${uid}_$number.$cleanExt"
        }
    }
}