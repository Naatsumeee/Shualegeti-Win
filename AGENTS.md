# AGENTS.md — 刷了个题 · Windows 桌面端 (Shualegeti-Win) 项目记忆

> 本文件是项目的长期公共记忆，供任何模型/Agent 无缝接手开发。最后更新：2026-12-23（**M1–M4 全部完成并完成真包打包验证**：基于 Compose Multiplatform Desktop 1.8.0 + Room KMP v25，完成极光毛玻璃 UI 重写与弹簧动效、内置 **Noto Sans SC / Noto Serif SC / TeX Gyre Pagella / 6 款 KaTeX** 字体、OpenCode 请求头支持、导入流程优化、**PdfBoxFontBootstrap**（解决 Windows 大字库 PDFBox 首次扫描阻塞 2–3 分钟问题）、M3 知识库/神经图谱/AI 出题/错题本/统计热力图/全局搜索/模拟考/PDF 导出、M4 番茄钟置顶悬浮球/刷题页 20dp 条/系统托盘/JNA Win32 防切出监控与 `jpackage` 便携版打包。全量 **12 suites / 50 tests** 通过、真实样张 E2E 全绿、真包 `Shualegeti-Win.exe --smoke-test` 输出 `SMOKE_TEST_OK banks=0`）。
>
> **文档分工**（别把四份混在一起）：
> - `AGENTS.md`（本文件，**入库**）—— 项目的长期公共记忆：架构、决策、踩过的坑、验证状态。所有 Agent 都该读。
> - `README.md`（入库）—— 给**用户**看的：功能、快捷键、打包分发与运行说明。
> - `快速上手.md`（入库）—— 给**用户**看的操作手册：启动 → 配置 API Key（含 OpenCode）→ 导入 → 三栏刷题 → 知识图谱/番茄钟/同步。
> - `MEMORY.md`（**不入库**，见 `.gitignore`）—— 某个 Agent 阶段的**私有工作交接**：当前本地状态、产物哈希、待办。绝不推送到公开仓库。

## 项目一句话

「刷了个题 · Windows 桌面端」（`Shualegeti-Win`）：基于 **Compose Multiplatform Desktop (JVM)** 的独立桌面刷题工作台，与 Android 端 [ShuaLeGeTi](https://github.com/Naatsumeee/ShuaLeGeTi) v1.8.0（Room v25）保持 `.shua` / `.qbk` / `.kbk` / `.shuatheme` 字节级无损互通。

- 仓库：https://github.com/Naatsumeee/Shualegeti-Win （公开）
- 配套 Android 仓：https://github.com/Naatsumeee/ShuaLeGeTi （保持零改动独立演进）
- 主分支：`main`
- 默认开发语言与交流：中文

## 核心架构决策

1. **完全独立仓库**：不与 Android 仓做 Composite Build 或 Monorepo 合并，Android v1.8.0 零回归风险。
2. **首版聚焦 Windows 10/11**：默认数据目录 `%APPDATA%\ShuaGeLeTi`（无环境变量时回退 `${user.home}/.shualegeti`）；通用代码保持跨平台 `java.io.File` / Path 习惯。
3. **Room KMP 2.7.1 + BundledSQLiteDriver 2.5.1**：严格对齐 Android **Room v25** 全部 20 张实体表与 12 个 DAO（`Entities.kt` / `Daos.kt`），编译期校验 SQL。
4. **离线 OCR（纯 JVM）**：`com.microsoft.onnxruntime:onnxruntime:1.20.0`（自带 Windows x64 DLL，免装 MSVC/MinGW）复用 Android 端 5 个 ONNX 模型（PP-OCRv5 det/rec/cls + 词典 + PP-DocLayout-S）。**关键通道约定**：`DbNet`/`CrnnNet`/`AngleNet` 全走 **BGR** CHW，`LayoutNet` 走 **RGB** CHW（letterbox `480×480`）。
5. **内置字体族**：全部打包进 `src/main/resources/fonts/` —— `NotoSansSC-VF.ttf`（无衬线）、`NotoSerifSC-VF.ttf`（衬线中文）、4 款 GUST `texgyrepagella-{regular,bold,italic,bolditalic}.otf`（衬线西文），以及 6 款 KaTeX 数学字体。
6. **极光毛玻璃工作台与动效**：左侧 `52dp` 磨砂 `DesktopActivityBar` 切换刷题 / 错题本 / 统计 / 知识库 / 搜索；背景 `AuroraGlassBackdrop`（在 `flatSurface` 风格 E-Ink/包豪斯下自动关闭模糊）；`FrostedGlassPanel` / `FrostedDialog` / 弹簧交互动效 / 方向性切题滑动。无选中题库时展示 `WelcomeDashboardView`，彻底消除无限 loading。

## 开发环境与常用命令

| 项 | 值 |
|---|---|
| JDK | `C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot`（`jvmToolchain(17)`） |
| Gradle | `8.9` wrapper（腾讯镜像，已配置 `gradle-wrapper.properties`） |
| Kotlin / CMP | Kotlin `2.1.20`（`kotlin("jvm")`）· Compose Multiplatform `1.8.0` · KSP `2.1.20-2.0.1` |
| 数据/网络/OCR/桌面 | Room `2.7.1` · `sqlite-bundled:2.5.1` · OkHttp `4.12.0` · `kotlinx-serialization-json:1.7.3` · `onnxruntime:1.20.0` · `pdfbox:2.0.32` · JNA `5.15.0` |
| 本地 Gradle 缓存 | 若沙盒/权限受限可指向项目内 `.gradle-user-home`（已 `.gitignore`） |

```powershell
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot'
# 可选：$env:GRADLE_USER_HOME = 'E:\Projects\Shualegeti-Win\.gradle-user-home'

# 1. 启动桌面窗口
.\gradlew.bat run

# 2. 无界面启动冒烟（验证 DB 打开 + 全部内置字体加载，输出 SMOKE_TEST_OK）
.\gradlew.bat run --args="--smoke-test"

# 3. 全量单元测试（12 suites / 50 tests）
.\gradlew.bat test --rerun-tasks --console=plain

# 4. 构建 Windows 便携版 app-image
.\gradlew.bat createDistributable --console=plain
```

## 目录与模块结构

```text
src/main/kotlin/com/examhelper/shua/
├── Main.kt                  # Compose Desktop 入口、PdfBoxFontBootstrap、极光背景、悬浮球/托盘、--smoke-test
├── AppContainer.kt          # 手工依赖容器（paths / db / settings / stores / llm / repos / ocr / pdf / pomodoro）
├── AppVersion.kt            # 当前桌面端版本号
├── data/
│   ├── db/                  # Entities.kt (20表), Daos.kt (12 DAO), AppDatabase.kt (v25 + withTransaction)
│   ├── model/               # 纯 JVM 数据模型、StudyFilter、判分、错题导出、JSON 导入
│   ├── llm/                 # OkHttp + SSE 流式客户端、Prompts、OpenCode 请求头、用量/余额统计
│   ├── ocr/                 # OnnxRapidOcrEngine / OnnxLayoutEngine / LayoutAnalyzer / ReadingOrder
│   ├── ingest/              # DocumentIngestor / PdfBoxFontBootstrap / Docx/Doc/Pptx 提取器
│   ├── importjob/           # DesktopImportRunner（队列、断点续传、>120p 扫描 PDF 自动切分）
│   ├── generate/            # DesktopGenerateRunner（AI 批量补全答案 + 三省六部）
│   ├── parse/               # AI/正则题目解析、分块规划、答案表回填、选项归一化
│   ├── knowledge/           # KnowledgeRepository / DesktopKnowledgeBuilder / ForceDirectedLayout / GraphSettings
│   ├── practice/            # AiPracticeRepository / DesktopAiPracticeRunner
│   ├── pdf/                 # DesktopPdfExporter（内置 Noto Sans SC A4 PDF 导出）
│   ├── pomodoro/            # PomodoroEngine / Win32FocusGuard (JNA) / DesktopPomodoroController
│   ├── export/              # .shua / .qbk / .kbk / .shuatheme 压缩包编解码
│   ├── storage/             # AppPaths / AppStorage / QuestionImageStore / KbImageStore / ThemeAssetStore
│   ├── settings/            # SettingsStore (原子写入 settings.json + StateFlow<AppSettings>)
│   └── repo/                # BankRepository / StudyRepository / LocalDataRepository / MergeSnapshot
└── ui/
    ├── theme/               # AppFonts / Motion (AuroraGlassBackdrop/FrostedGlassPanel/FrostedDialog) / 8 主题 / KaTeX / Latex / Markdown
    ├── platform/            # DesktopFileDialogs / DesktopInputBridge (拖拽 + Ctrl+V) / Skia 图片缓存
    ├── study/               # StudyController (会话队列、作答/判分、护盾、流式深度解题/问AI、笔记、时长)
    ├── workbench/           # DesktopActivityBar / DesktopWorkbench / WelcomeDashboardView / BankTreePane / StudyCanvasPane / InspectorPane
    ├── wrongbook/           # WrongBookView
    ├── stats/               # StatsView (8/16/32 周热力图)
    ├── knowledge/           # KnowledgeView (大纲 + Obsidian 神经图谱 + AI 定制出题)
    ├── search/              # SearchView
    ├── exam/                # ExamView (计时模拟考)
    ├── pomodoro/            # PomodoroFloatingOrbWindow / PomodoroStudyBar (20dp) / PomodoroSystemTray / PomodoroDialog
    ├── settings/            # AppearanceWorkbenchDialog
    └── dialogs/             # ImportDocumentDialog / GenerateAnswersDialog / ShuaBackupDialog / ProvidersDialog

src/main/resources/
├── fonts/                   # NotoSansSC-VF.ttf, NotoSerifSC-VF.ttf, TeX Gyre Pagella 4 OTF, KaTeX 6 TTF
├── models/                  # PP-OCRv5 det/rec/cls ONNX + ppocrv5_dict.txt + pp_doclayout_s.onnx
└── licenses/LICENSE-KaTeX.txt
```

## 关键约定与踩坑记录

1. **PDFBox Windows 字体扫描卡顿修复（`PdfBoxFontBootstrap`）**：PDFBox 2.0.32 默认的 `FileSystemFontProvider` 在 Windows 上首次解析含未嵌入标准字体的 PDF 时会全量扫描并哈希 `C:\Windows\Fonts`（可冻结 2–3 分钟）。启动时与 `DocumentIngestor`/`DesktopPdfExporter` 入口均已调用 `PdfBoxFontBootstrap.installOnce()` 切换为内置 Noto 字体映射。
2. **`jpackage` 中文 `--description` 坑**：JDK 17 Windows `jpackage.exe` 用系统默认编码（GBK）读取 UTF-8 `@args.txt`，中文 `description` 会触发 `Input length = 1` 报错。`build.gradle.kts` 中 `nativeDistributions.description` 必须保持纯 ASCII（`"ShuaGeLeTi Windows Desktop"`）。
3. **Room KMP 事务扩展**：Room 2.7 JVM 不提供 Android 的 `RoomDatabase.withTransaction`，已封装在 `AppDatabase.kt` (`useWriterConnection { it.immediateTransaction { block() } }`)。
4. **`.shua` 恢复字段对齐**：`LocalDataRepository.restoreShua` 已修复 `Question.sourcePage` 恢复并由 `ShuaArchiveRoundTripTest` 断言保护。
5. **Skiko 测试路径 & 编译器模式**：`build.gradle.kts` 将 `tasks.test` 的 `skiko.data.path` 指向 `build/skiko-data`；`gradle.properties` 设置 `kotlin.compiler.execution.strategy=in-process`。
6. **绝不入库的文件**：`MEMORY.md`、`release/`、`.gradle-user-home/`、`build/`、`_ref/`、`.agents/`、`output/`、`local.properties`、`*.log`。

## 里程碑状态

- **M1（已完成）**：工程底座 + Room KMP v25 + 三栏桌面工作台 + 8 套主题与外观工作台 + KaTeX 6 TTF + `.shua`/`.qbk`/`.shuatheme` 无损互通 + AI 模型配置与流式问答。
- **M2（已完成）**：`.docx` / `.doc` / `.pptx` / 文字与扫描 PDF 导入 + 纯 JVM ONNX Runtime 离线 OCR（PP-OCRv5 + PP-DocLayout-S + 双栏重排）+ 多文件串行队列与 >120p 扫描 PDF 自动切分 + AI 补全答案/三省六部 + 拖拽与 `Ctrl+V` 剪贴板粘贴图片。
- **UI 重写与优化（已完成）**：极光毛玻璃 + 弹簧动效 + Noto Sans/Serif SC + TeX Gyre Pagella 字体 + `WelcomeDashboardView` + OpenCode 请求头 + 导入弹窗快速分流与暂存队列。
- **M3（已完成）**：知识库大纲与 Obsidian 神经图谱 + AI 定制出题 + 错题本 + 统计热力图 + 全局搜索 + 计时模拟考 + PDFBox 中文 PDF 导出。
- **M4（已完成）**：番茄钟置顶悬浮球 + 刷题页 `20dp` 倒计时条 + 系统托盘 + JNA Win32 增强模式防切出监控 + Windows 便携版 `.exe` / `.zip` 打包验证（`.msi` 因本机 WiX 3.11 `light.exe` 退出码 `216` 暂未产出）。
