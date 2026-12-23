# 刷了个题 · Windows 桌面端 (Shualegeti-Win)

> ## 📖 第一次用？从这里开始
>
> 先看 **[快速上手.md](快速上手.md)** —— 从启动桌面端、配置 API Key、导入手机 `.shua` 备份，到三栏工作台快捷键高效刷题，一份文档走完全流程。
>
> 配套 Android 移动端：**[Naatsumeee/ShuaLeGeTi](https://github.com/Naatsumeee/ShuaLeGeTi)**（`.shua` / `.qbk` / `.shuatheme` 与 Room v25 字节级无损互通）。

[![License: MIT](https://img.shields.io/badge/License-MIT-brightgreen.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Windows%2010%2F11%20%7C%20JVM%2017%2B-0078D4.svg)](#运行与构建)
[![Data Sync](https://img.shields.io/badge/schema-Room%20v25%20%7C%20.shua-orange.svg)](#与-android-端无损互通)

**「刷了个题 · Desktop」**是「刷了个题」的原生 Windows 桌面端（Compose Multiplatform Desktop / JVM），采用全新**三栏桌面工作台**，把大屏阅读、键盘盲操、公式排版、AI 深度解题与手机端数据无缝结合。

> **注意**：AI 深度解题与「问 AI」功能由你自己的 API Key 驱动（兼容 DeepSeek / OpenAI / OpenRouter / 自定义 OpenAI 兼容接口）；不配置 Key 也能离线导入 `.shua` / `.qbk` 正常刷题、记笔记。

## ✨ 当前版本特性（M1 + M2）

### 1. 全新三栏桌面工作台
- **左栏 · 题库与章节树**：实时订阅本地数据库，支持搜索、`全部 / 置顶 / 归档` 筛选、题库分组折叠、置顶/归档/重命名/导出 `.qbk`/删除，底部一键导入 `.shua` 或 `.qbk`。
- **中栏 · 专注刷题画布**：居中限宽舒适排版，支持 **标准 / 速刷 / 背题 / 随机** 四种模式与 **刷本轮错题**；内置 **6 款 KaTeX 数学字体**（行内/行间公式原生渲染）、题干配图灯箱放大、连对 `3 / 5 / 5n` 双侧粒子彩花与 `10+` 容错护盾。
- **右栏 · 常驻检视栏（4 Tab）**：
  - **解析**：参考答案与 AI/原答案冲突双展示、Markdown + KaTeX 解析、流式 **深度解题**。
  - **笔记**：每题独立时间戳笔记，支持新增/编辑/删除与实时 Markdown+KaTeX 预览。
  - **问 AI**：流式多轮追问（历史随题持久化），支持快捷提问芯片、停止生成与清空重问。
  - **答题卡**：按状态着色（正确 / 错误 / 无参考答案 / 未答 / 当前），点击即跳转。
- 左右分隔条支持**自由拖拽调宽**与一键折叠，适配不同屏幕尺寸。

### 2. 8 套日/夜主题与外观工作台
内置 **8 套**预设风格（暖纸赤陶、极简水墨 E-Ink、瑞士包豪斯、极简原生、复古书房、北欧极夜、**樱雪透粉**、**奶芙布丁**），支持日/夜/跟随系统切换、`fontScale` / `uiScale` 缩放、自定义 Hex 配色/圆角/描边/材质、自定义 `.ttf/.otf` 字体、Skia 壁纸渲染、Token JSON 源码编辑，以及 `.shuatheme` 主题包导入导出。

### 3. 与 Android 端无损互通
桌面端使用 Room KMP `2.7.1` + `BundledSQLiteDriver`（与 Android v1.8.0 完全一致的 **Room v25** 表结构，20 张表 / 12 DAO），支持：
- **`.shua` 全量备份与恢复**：包含题库、配图、学习进度、错题/收藏/斩题、时间戳笔记、问 AI 历史、每日时长、知识库、番茄钟记录、自定义主题与主题资源（导入前展示数量校验预览）。
- **`.qbk` 题库包导入/导出**：方便单本分享与迁移。

### 4. 自带 API Key 驱动 AI
支持多模型管理（DeepSeek / OpenAI / OpenRouter / 自定义模板）、主模型切换、连通性测试、全局思考强度（`Off / Low / High / Max`）、自定义 `requestParamsJson` 以及自定义系统提示词。

### 5. 文档导入与纯 JVM 离线 OCR（M2 新增）
- **多源文档导入**：支持 `.docx` / `.doc` / `.pptx` / 文字型 PDF / 扫描型 PDF / `.md` / `.txt` / 图片多选导入，支持**直接拖拽文件到窗口**与**全局 `Ctrl+V` 剪贴板粘贴图片/文件**。
- **纯 JVM 离线 OCR（免装额外环境）**：内置 `onnxruntime:1.20.0` 与 5 个 ONNX 模型（PP-OCRv5 det/rec/cls + 词典 + PP-DocLayout-S），支持版面分析、页眉页脚去噪、双栏阅读顺序重排与 1–4 路并发。
- **串行队列与自动切分**：支持多文件串行队列、`>120` 页纯图扫描 PDF 自动切分（`<200` 页对半切分，`≥200` 页每份 ≤80 页）、页级断点续传、解析审计报告（缺答案/失败分块明细）与 LaTeX 预览确认入库。
- **AI 批量补全答案**：左栏题库菜单支持「AI 补全答案」（仅补缺失 / 极简补全 / 全部重生成），可选 **三省六部** 多模型交叉验证，实时显示进度、Token 与估算费用。

## ⌨️ 键盘快捷键

| 快捷键 | 功能 |
|---|---|
| `A–E` / `1–5` | 选择 / 切换选项（A–E） |
| `←` / `→` | 上一题 / 下一题 |
| `Space` | 提交答案 / 显示解析 |
| `F` | 收藏 / 取消收藏 |
| `X` | 斩题 / 恢复 |
| `Ctrl+1` / `2` / `3` / `4` | 切换右栏 Tab（解析 / 笔记 / 问 AI / 答题卡） |
| `Ctrl+K` | 跳到「问 AI」Tab 并聚焦输入框 |
| `Ctrl+B` / `Ctrl+I` | 折叠或展开左栏 / 右栏 |
| `Ctrl+V` | 粘贴剪贴板图片/文件直接发起导入 |
| `Esc` | 取消输入框聚焦 / 关闭弹窗 |

> 在文本框输入笔记、搜索或追问 AI 时，单键快捷键会自动停用，不会误触翻题或作答。

## 运行与构建

环境要求：**JDK 17+**（Windows 10/11）。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Microsoft\jdk-17.0.20.101-hotspot'

# 启动桌面端
.\gradlew.bat run

# 无界面冒烟检查
.\gradlew.bat run --args="--smoke-test"

# 运行全量单元测试（8 suites / 35 tests，含真实 ONNX OCR 测试）
.\gradlew.bat test --rerun-tasks --console=plain
```

数据默认存放在 `%APPDATA%\ShuaGeLeTi`（数据库、配图、主题资源、设置 JSON 全部留在本地）。

## 路线图

| 阶段 | 状态 | 内容 |
|---|---|---|
| **M1** | ✅ 已完成 | 工程底座、Room KMP v25、三栏工作台、8 套主题与外观工作台、KaTeX 6 TTF、`.shua`/`.qbk`/`.shuatheme` 无损互通、流式问 AI 与深度解题 |
| **M2** | ✅ 已完成 | `.docx`/`.doc`/`.pptx`/文字与扫描 PDF 导入、纯 JVM ONNX Runtime 离线 OCR（PP-OCRv5 + 版面分析）、AI 补全答案/三省六部、拖拽与剪贴板粘贴图片 |
| **M3** | 计划中 | 知识库大纲与神经图谱、AI 定制出题、独立错题本、统计热力图、PDF 导出 |
| **M4** | 计划中 | 番茄钟置顶悬浮球、系统托盘、JNA 增强模式防切出监控、`jpackage` Windows 安装包分发 |

## 开源许可

本项目基于 [MIT License](LICENSE) 开源；内置 KaTeX 字体遵循 MIT License（见 `src/main/resources/licenses/LICENSE-KaTeX.txt`）。
