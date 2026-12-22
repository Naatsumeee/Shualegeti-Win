package com.examhelper.shua.data.storage

import java.io.File

class AppStorage(val paths: AppPaths) {
    val questionImagesDir: File get() = paths.questionImagesDir
    val kbImagesDir: File get() = paths.kbImagesDir
    val themeAssetsDir: File get() = paths.themeAssetsDir
    val themeBackgroundsDir: File get() = ensureDir(File(paths.themeAssetsDir, "backgrounds"))
    val themeFontsDir: File get() = ensureDir(File(paths.themeAssetsDir, "fonts"))
    val importsDir: File get() = paths.importsDir
    val exportsDir: File get() = paths.exportsDir

    fun ensureDir(dir: File): File {
        if (!dir.exists()) dir.mkdirs()
        return dir
    }
}