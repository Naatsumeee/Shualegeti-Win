import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(compose.ui)
    implementation(compose.materialIconsExtended)

    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.sqlite.bundled)
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.onnxruntime)
    implementation(libs.pdfbox)
    implementation(libs.jna)
    implementation(libs.jna.platform)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
    application {
        mainClass = "com.examhelper.shua.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "Shualegeti-Win"
            packageVersion = "1.0.0"
            vendor = "Naatsumeee"
            description = "ShuaGeLeTi Windows Desktop"
            modules(
                "java.sql",
                "java.desktop",
                "java.naming",
                "jdk.unsupported",
                "java.management",
                "java.logging",
                "java.instrument",
                "jdk.crypto.ec",
                "java.xml"
            )
        }
    }
}

tasks.test {
    // Skiko unpacks its native library into skiko.data.path; keep it inside the repo
    // so tests never depend on (or write to) the user profile directory.
    val skikoDataDir = layout.buildDirectory.dir("skiko-data").get().asFile
    doFirst { skikoDataDir.mkdirs() }
    systemProperty("skiko.data.path", skikoDataDir.absolutePath)
}
