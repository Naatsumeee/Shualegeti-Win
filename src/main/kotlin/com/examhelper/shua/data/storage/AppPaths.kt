package com.examhelper.shua.data.storage

import java.io.File

class AppPaths(rootDir: File = defaultRootDir()) {
    val rootDir: File = rootDir.absoluteFile

    val questionImagesDir: File = ensureDir(File(this.rootDir, "question_images"))
    val kbImagesDir: File = ensureDir(File(this.rootDir, "kb_images"))
    val themeAssetsDir: File = ensureDir(File(this.rootDir, "theme_assets"))
    val importsDir: File = ensureDir(File(this.rootDir, "imports"))
    val exportsDir: File = ensureDir(File(this.rootDir, "exports"))

    companion object {
        fun defaultRootDir(): File {
            val appData = System.getenv("APPDATA")?.trim().orEmpty()
            return if (appData.isNotEmpty()) {
                File(appData, "ShuaGeLeTi")
            } else {
                File(System.getProperty("user.home"), ".shualegeti")
            }
        }

        private fun ensureDir(dir: File): File {
            if (!dir.exists()) dir.mkdirs()
            return dir
        }
    }
}