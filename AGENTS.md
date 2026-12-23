# AGENTS.md — 刷了个题 · Windows 桌面端 (Shualegeti-Win) 项目记忆

> 本文件是项目的长期公共记忆，供任何模型/Agent 无缝接手开发。最后更新：2026-12-23（**M2 已完成**：在 M1 基础上接入 Apache PDFBox JVM `2.0.32`、纯 JVM ONNX Runtime `1.20.0` 离线 OCR（PP-OCRv5 det/rec/cls + 词典 + PP-DocLayout-S + 双栏重排）、`.docx/.doc/.pptx/.pdf/.md/.txt/图片` 导入流水线与批量串行队列、>120 页扫描 PDF 自动切分、AI 批量补全答案与三省六部、窗口拖拽导入与 `Ctrl+V` 剪贴板粘贴；**8 suites / 35 tests** 全绿、`--smoke-test` 通过）。
>
> **文档分工**（别把四份混在一起）：
> - `AGENTS.md`（本文件，**入库**）—— 项目的长期公共记忆：架构、决策、踩过的坑、路线图。所有 Agent 都该读。
> - `README.md`（入库）—— 给**用户**看的：功能、快捷键、构建运行与路线图。
> - `快速上手.md`（入库）—— 给**用户**看的操作手册：启动 → 配置 API Key → 导入备份 → 三栏刷题 → 主题与同步。
> - `MEMORY.md`（**不入库**，见 `.gitignore`）—— 某个 Agent 阶段的**私有工作交接**：当前本地状态、测试记录、下一步待办。会随交接过期，绝不推送到公开仓库。

## 项目一句话

「刷了个题 · Windows 桌面端」（`Shualegeti-Win`）：基于 **Compose Multiplatform Desktop (JVM)** 的独立桌面刷题工作台，与 Android 端 [ShuaLeGeTi](https://github.com/Naatsumeee/ShuaLeGeTi) v1.8.0（Room v25）保持 `.shua` / `.qbk` / `.kbk` / `.shuatheme` 字节级无损互通。

- 仓库：https://github.com/Naatsumeee/Shualegeti-Win （公开）
- 配套 Android 仓：https://github.com/Naatsumeee/ShuaLeGeTi （保持零改动独立演进）
- 主分支：`main`
- 默认开发语言与交流：中文

## 已确认的核心架构决策

1. **完全独立仓库**：不与 Android 仓做 Composite Build 或 Monorepo 合并，Android v1.8.0 零回归风险，纯 JVM 业务层按需同步。
2. **首版聚焦 Windows 10/11**：默认数据目录 `%APPDATA%\ShuaGeLeTi`（无环境变量时回退 `${user.home}/.shualegeti`）；通用代码保持跨平台 `java.io.File` / Path 习惯，便于以后扩展 macOS。
3. **Room KMP 2.7.1 + BundledSQLiteDriver 2.5.1**：严格对齐 Android **Room v25** 全部 20 张实体表与 12 个 DAO（`Entities.kt` / `Daos.kt`），编译期校验 SQL。
4. **离线 OCR 已在 M2 落地**：采用纯 JVM `com.microsoft.onnxruntime:onnxruntime:1.20.0`（自带 Windows x64 DLL，免装 MSVC/MinGW）复用 Android 端 5 个 ONNX 模型（PP-OCRv5 det/rec/cls + 词典 + PP-DocLayout-S）。**关键通道约定**：`DbNet`/`CrnnNet`/`AngleNet` 全走 **BGR** CHW，`LayoutNet` 走 **RGB** CHW（letterbox `480×480`）。
5. **全新三栏桌面工作台**：左栏题库章节树 + 中栏刷题画布 + 右栏常驻检视栏（解析与深度解题 / 时间戳笔记 / 流式问 AI / 答题卡），配齐键鼠快捷键。

## 开发环境与常用命令

| 项 | 值 |
|---|---|
| JDK | `C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot`（`jvmToolchain(17)`） |
| Gradle | `8.9` wrapper（腾讯镜像，已配置 `gradle-wrapper.properties`） |
| Kotlin / CMP | Kotlin `2.1.20`（`kotlin("jvm")`）· Compose Multiplatform `1.8.0` · KSP `2.1.20-2.0.1` |
| 数据与网络 | Room `2.7.1` · `sqlite-bundled:2.5.1` · OkHttp `4.12.0` (`okhttp` + `okhttp-sse`) · `kotlinx-serialization-json:1.7.3` · `onnxruntime:1.20.0` · `pdfbox:2.0.32` |
| 本地 Gradle 缓存 | 若沙盒/权限受限可指向项目内 `.gradle-user-home`（已 `.gitignore`） |

```powershell
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot'
# 可选：复用本地缓存
# $env:GRADLE_USER_HOME = 'E:\Projects\Shualegeti-Win\.gradle-user-home'

# 1. 启动桌面窗口
.\gradlew.bat run

# 2. 无界面启动冒烟（验证 DB 打开 + 6 款 KaTeX 字体加载，输出 SMOKE_TEST_OK）
.\gradlew.bat run --args="--smoke-test"

# 3. 全量单元测试
.\gradlew.bat test --rerun-tasks --console=plain
```

## 目录与模块结构

```text
src/main/kotlin/com/examhelper/shua/
├── Main.kt                  # Compose Desktop 窗口入口 (1380×860, min 960×640, --smoke-test)
├── AppContainer.kt          # 手工依赖容器（paths / db / settings / stores / llm / repos）
├── AppVersion.kt            # 当前桌面端版本号 (1.8.0-win.1)
├── data/
│   ├── db/                  # Entities.kt (20表), Daos.kt (12 DAO), AppDatabase.kt (v25 + withTransaction)
│   ├── model/               # 纯 JVM 数据模型、StudyFilter、判分选项、错题导出、JSON 导入
│   ├── llm/                 # OkHttp + SSE 流式客户端、Prompts、用量/余额统计
│   ├── parse/               # AI/正则题目解析、分块规划、答案表回填、选项归一化
│   ├── export/              # .shua / .qbk / .kbk / .shuatheme 压缩包编解码
│   ├── storage/             # AppPaths / AppStorage / QuestionImageStore / KbImageStore / ThemeAssetStore
│   ├── settings/            # SettingsStore (原子写入 settings.json + StateFlow<AppSettings>)
│   ├── knowledge/           # GraphSettings (供 AppSettings 序列化与 .shua 互通)
│   └── repo/                # BankRepository / StudyRepository / LocalDataRepository / MergeSnapshot
└── ui/
    ├── theme/               # 8 套预设主题、CustomTheme、ThemeWallpaperLayer、KatexFonts、Latex、Markdown、Glass
    ├── platform/            # DesktopFileDialogs (AWT FileDialog EDT 封装) + Skia loadImageBitmap
    ├── study/               # StudyController (会话队列、作答/判分、连对护盾、流式深度解题/问AI、笔记、时长)
    ├── workbench/           # DesktopWorkbench / BankTreePane / StudyCanvasPane / InspectorPane
    ├── settings/            # AppearanceWorkbenchDialog (8 套预设 + 自定义主题 + .shuatheme)
    └── dialogs/             # ShuaBackupDialog (.shua/.qbk 导入导出预览) / ProvidersDialog (LLM 模型 CRUD + 测试)

src/main/resources/
├── fonts/                   # 6 款 KaTeX TTF 字体 (Main/Bold/MathItalic/AMS/Size1/Size2)
└── licenses/LICENSE-KaTeX.txt
```

## 关键约定与踩坑记录

1. **Room KMP 事务扩展**：Room 2.7 JVM 不再提供 Android 的 `RoomDatabase.withTransaction`，项目已在 `AppDatabase.kt` 中封装为 `useWriterConnection { it.immediateTransaction { block() } }`。
2. **`.shua` 恢复字段对齐**：`LocalDataRepository.restoreShua` 在 M1 单测中被发现漏恢复了 `Question.sourcePage`，已补齐并由 `ShuaArchiveRoundTripTest` 断言保护。
3. **Skiko 测试路径**：`build.gradle.kts` 将 `tasks.test` 的 `skiko.data.path` 指向 `build/skiko-data`，避免测试污染用户目录。
4. **Kotlin 编译器模式**：`gradle.properties` 开启 `kotlin.compiler.execution.strategy=in-process` 以规避受限环境下 Kotlin daemon 写入失败。
5. **图片与字体零 Android 依赖**：KaTeX 6 款 TTF 通过 `src/main/resources/fonts/` 加载；自定义 `.ttf/.otf` 与壁纸通过 CMP Desktop `Font(identity, bytes)` 和 `org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()` 渲染，带文件时间戳/长度缓存。
6. **快捷键与文本输入冲突保护**：`DesktopWorkbench` 通过 `Modifier.onPreviewKeyEvent` 拦截全局快捷键；任意输入框聚焦时禁用单键快捷键（`A–E`/`1–5`/`←`/`→`/`Space`/`F`/`X`），仅保留 `Esc` 和 `Ctrl+...`。
7. **绝不入库的文件**：`MEMORY.md`、`.agents/`、`output/`、`.gradle-user-home/`、`build/`、`local.properties`、`*.log`、`_ref/`。

## 里程碑路线图

- **M1（已完成）**：工程底座 + Room KMP v25 + 三栏桌面工作台 + 8 套主题与外观工作台 + KaTeX 6 TTF + `.shua`/`.qbk`/`.shuatheme` 无损互通 + AI 模型配置与流式问答。
- **M2（已完成）**：`.docx` / `.doc` / `.pptx` / 文字与扫描 PDF 导入 + 纯 JVM ONNX Runtime 离线 OCR（PP-OCRv5 + PP-DocLayout-S + 双栏重排）+ 多文件串行队列与 >120p 扫描 PDF 自动切分 + AI 补全答案/三省六部 + 拖拽与 `Ctrl+V` 剪贴板粘贴图片。
- **M3（规划中）**：知识库大纲与 Obsidian 神经图谱 + AI 定制出题 + 错题本 + 统计热力图 + PDF 导出。
- **M4（规划中）**：番茄钟桌面悬浮球 + 系统托盘 + JNA 增强模式防切出监控 + `jpackage` Windows 安装包分发。
