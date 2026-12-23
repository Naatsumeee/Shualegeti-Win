# 刷了个题 · Windows 桌面端 (Shualegeti-Win)

> ## 📖 第一次用？从这里开始
>
> 先看 **[快速上手.md](快速上手.md)** —— 从启动桌面端、配置 API Key（含 OpenCode 请求头）、导入手机 `.shua` 或文档，到三栏快捷键刷题、知识图谱与番茄钟专注，一份文档走完全流程。
>
> 配套 Android 移动端：**[Naatsumeee/ShuaLeGeTi](https://github.com/Naatsumeee/ShuaLeGeTi)**（`.shua` / `.qbk` / `.kbk` / `.shuatheme` 与 Room v25 字节级无损互通）。

[![License: MIT](https://img.shields.io/badge/License-MIT-brightgreen.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Windows%2010%2F11%20%7C%20JVM%2017%2B-0078D4.svg)](#运行与打包)
[![Data Sync](https://img.shields.io/badge/schema-Room%20v25%20%7C%20.shua-orange.svg)](#与-android-端无损互通)

**「刷了个题 · Desktop」**是「刷了个题」的原生 Windows 桌面端（Compose Multiplatform Desktop / JVM），已完整交付 **M1–M4**：极光毛玻璃三栏工作台、纯 JVM 离线 OCR、知识库神经图谱、AI 定制出题、错题本、统计热力图、PDF 导出以及番茄钟桌面悬浮球与系统托盘。

> **注意**：AI 深度解题、问 AI 与定制出题由你自己的 API Key 驱动（兼容 DeepSeek / OpenAI / OpenRouter / OpenCode / 自定义 OpenAI 兼容接口）；不配置 Key 也能完全离线导入 `.shua` / `.qbk` / `.kbk` / 文档并刷题、记笔记。

## ✨ 核心特性（M1–M4 完整版）

### 1. 极光毛玻璃工作台与内置排印
- **左侧 `52dp` 磨砂导航栏**：一键切换 **刷题 / 错题本 / 统计 / 知识库 / 搜索**，顶部可开启 **计时模拟考** 与 **番茄钟**。
- **三栏桌面刷题布局**：左栏题库与章节树、中栏专注刷题画布（无选中题库时显示 **欢迎看板** 快捷续刷）、右栏常驻检视栏（**解析 / 笔记 / 问 AI / 答题卡**），支持拖拽调宽与一键折叠。
- **动效与视觉**：极光毛玻璃背景（`flatSurface` 风格 E-Ink / 包豪斯自动关闭模糊）、弹簧交互反馈、方向性切题滑动、连对 `3 / 5 / 5n` 彩花与 `10+` 容错护盾。
- **内置字体家族**：默认内置 **Noto Sans SC**（无衬线）、**Noto Serif SC**（衬线中文）+ **TeX Gyre Pagella**（衬线西文），以及 **6 款 KaTeX 数学字体**，行内/行间公式原生排版。

### 2. 多源文档导入与纯 JVM 离线 OCR
- 支持 **`.docx` / `.doc` / `.pptx` / 文字与扫描 PDF / `.md` / `.txt` / 图片**，支持**拖拽到窗口**与全局 **`Ctrl+V`** 粘贴图片/文件。
- 内置 `onnxruntime:1.20.0` 与 5 个 ONNX 模型（PP-OCRv5 det/rec/cls + 词典 + PP-DocLayout-S），支持版面分析、双栏重排与 1–4 路并发。
- 支持 `.json` / `.qbk` / `.shua` / `.kbk` 快速分流、暂存队列、`>120` 页纯图扫描 PDF 自动切分、复制 AI 格式化提示词、无模型离线兜底提示、AI 批量补全答案与 **三省六部** 多模型交叉验证。
- 内置 `PdfBoxFontBootstrap`，避免 Windows 大字库环境下 PDFBox 首次扫描系统字体卡顿。

### 3. 知识库、AI 出题与学习闭环（M3）
- **知识库**：大纲管理 + **Obsidian 风格神经图谱**（力导向布局、拖拽/缩放/连线）+ `.kbk` 导入导出。
- **AI 定制出题**：按知识点与掌握度生成专项练习并回写节点掌握度。
- **错题本 / 统计热力图 / 全局搜索 / 计时模拟考**：支持 `8 / 16 / 32` 周活跃热力图与跨题库检索。
- **PDF 导出**：纯 JVM PDFBox + 内置 `Noto Sans SC`，支持导出题库、错题本与知识大纲为 A4 中文 PDF。

### 4. 番茄钟桌面专注与系统托盘（M4）
- 桌面置顶 **圆形番茄钟悬浮球**、刷题页 **`20dp` 紧凑倒计时条**、Windows **系统托盘**控制菜单。
- 可选 **JNA Win32 增强模式防切出监控**，番茄钟记录写入 Room v25 `pomodoro_sessions` 并随 `.shua` 同步。

### 5. 与 Android 端无损互通 & 8 套主题
- Room KMP `2.7.1` + `BundledSQLiteDriver`（与 Android v1.8.0 完全一致的 **Room v25**，20 张表 / 12 DAO），无损导入/导出 `.shua`、`.qbk`、`.kbk`、`.shuatheme`。
- 内置 **8 套**日/夜预设主题（暖纸赤陶、极简水墨、瑞士包豪斯、极简原生、复古书房、北欧极夜、樱雪透粉、奶芙布丁）及完整外观自定义工作台。
- AI 模型配置支持 **OpenCode 请求头开关、自定义 User-Agent、`OpenCode` 快捷芯片与 `OpenCode Go` 模板**。

## ⌨️ 键盘快捷键

| 快捷键 | 功能 |
|---|---|
| `A–E` / `1–5` | 选择 / 切换选项（A–E） |
| `←` / `→` | 上一题 / 下一题 |
| `Space` | 提交答案 / 显示解析 |
| `F` / `X` | 收藏 / 斩题 |
| `Ctrl+1` / `2` / `3` / `4` | 切换右栏 Tab（解析 / 笔记 / 问 AI / 答题卡） |
| `Ctrl+K` | 跳到「问 AI」Tab 并聚焦输入框 |
| `Ctrl+B` / `Ctrl+I` | 折叠或展开左栏 / 右栏 |
| `Ctrl+V` | 粘贴剪贴板图片/文件直接发起导入 |
| `Esc` | 取消输入框聚焦 / 关闭弹窗 |

> 在文本框输入笔记、搜索或追问 AI 时，或处于非刷题页 / 模拟考弹窗时，单键快捷键会自动停用。

## 运行与打包

环境要求：**JDK 17+**（Windows 10/11）。若使用便携版 `.zip`，解压后双击 `Shualegeti-Win\Shualegeti-Win.exe` 即可运行，无需预先安装 Java。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot'

# 启动桌面端
.\gradlew.bat run

# 无界面冒烟检查（验证 DB + 全部内置字体）
.\gradlew.bat run --args="--smoke-test"

# 运行全量单元测试（12 suites / 50 tests，含真实样张 E2E 与 ONNX OCR）
.\gradlew.bat test --rerun-tasks --console=plain

# 构建 Windows 便携版 app-image（输出到 build\compose\binaries\main\app\Shualegeti-Win\）
.\gradlew.bat createDistributable --console=plain

# 或使用打包脚本（加 -Msi 尝试构建安装包，需排查 WiX 3.x 环境）
.\scripts\build-windows-dist.ps1
```

数据默认存放在 `%APPDATA%\ShuaGeLeTi`。

## 里程碑状态

| 阶段 | 状态 | 内容 |
|---|---|---|
| **M1** | ✅ 已完成 | 工程底座、Room KMP v25、三栏工作台、8 套主题与外观工作台、KaTeX 6 TTF、`.shua`/`.qbk`/`.shuatheme` 互通、流式问 AI 与深度解题 |
| **M2** | ✅ 已完成 | `.docx`/`.doc`/`.pptx`/文字与扫描 PDF 导入、纯 JVM ONNX Runtime 离线 OCR、AI 补全答案/三省六部、拖拽与 `Ctrl+V` 粘贴 |
| **M3** | ✅ 已完成 | 知识库大纲与神经图谱、AI 定制出题、错题本、统计热力图、全局搜索、模拟考、PDF 导出 |
| **M4** | ✅ 已完成 | 番茄钟置顶悬浮球、`20dp` 倒计时条、系统托盘、JNA Win32 防切出监控、Windows 便携版 `.exe`/`.zip` 打包 |

## 开源许可

本项目基于 [MIT License](LICENSE) 开源；内置 KaTeX 字体遵循 MIT License（见 `src/main/resources/licenses/LICENSE-KaTeX.txt`）。
