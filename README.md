# 浮窗解题助手 (FloatQuizAssistant)

一款基于 **Android 无障碍服务（`AccessibilityService`）+ 全局悬浮窗** 的学习解题工具，支持通过自定义 OpenAI 兼容格式 API（DeepSeek、通义千问、硅基流动、OpenAI、Gemini 兼容接口等）实时流式解答屏幕题目。

## 核心特性

1. **无障碍控件树读字（主力模式）**
   - 不截屏、不存图，直接读取前台应用界面的 UI 文本节点（`AccessibilityNodeInfo`）。
   - 自动排除自身悬浮窗和系统状态栏，按屏幕阅读顺序（从上到下、从左到右）整理题干与选项并去重。
   - 自动检测题目区域是否包含图片控件，若检测到图片会主动提示可切换「识图解题」。

2. **无障碍内存取帧识图（可选兜底，Android 11+）**
   - 复用同一个无障碍权限，通过 `AccessibilityService.takeScreenshot()` 在**纯内存**中提取一帧画面并压缩为 JPEG Base64 发给视觉大模型。
   - 不保存任何图片到相册，无需每次弹录屏确认框；取帧瞬间自动短暂隐藏悬浮面板再恢复，避免遮挡题目。

3. **可拖拽高对比度悬浮窗**
   - 折叠态：悬浮球支持自由拖动、松手自动吸边，单击即可展开并自动读屏解题。
   - 展开态：支持拖动顶部栏调整位置、实时流式输出解答（兼容推理模型的思考过程）、一键查看提取到的屏幕原文、复制答案、停止生成与重答。

4. **通用 OpenAI 兼容 API（内置免费解题模型预设）**
   - 内置 **智谱 BigModel（全免费）**、**火山方舟/豆包 DeepSeek**、**魔搭 ModelScope（每日免费）**、**硅基流动 SiliconFlow**、**Gemini（免费额度）** 一键预设。
   - 支持分别配置「文本模型」与「视觉模型」、自定义解题提示词（System Prompt）以及一键测试连通性。

## 推荐免费解题 API 方案

| 平台 | Base URL | 推荐文本模型（读字） | 推荐视觉模型（识图） | 特点 |
| :--- | :--- | :--- | :--- | :--- |
| **智谱 BigModel**（默认推荐） | `https://open.bigmodel.cn/api/paas/v4` | `glm-4.7-flash`（或 `glm-4-flash`） | `glm-4v-flash`（或 `glm-4.1v-thinking-flash`） | 国内直连，文本+视觉均长期免费，刷题最省心 |
| **火山方舟 / 豆包** | `https://ark.cn-beijing.volces.com/api/v3` | 在方舟开通 `DeepSeek-R1` / `DeepSeek-V3` 后的 `ep-xxx` 接入点 ID | 开通豆包视觉模型后的 `ep-xxx` 接入点 ID | 新用户通常送免费体验 Token，DeepSeek-R1 理科推理极强 |
| **魔搭 ModelScope** | `https://api-inference.modelscope.cn/v1` | `deepseek-ai/DeepSeek-R1` | `Qwen/Qwen2.5-VL-72B-Instruct` | 阿里系开源社区，每日赠送免费推理额度，支持满血 DeepSeek |
| **硅基流动** | `https://api.siliconflow.cn/v1` | `Qwen/Qwen2.5-7B-Instruct`（免费） | `Qwen/Qwen2.5-VL-72B-Instruct` | 国内高速直连，部分小尺寸模型永久免费，注册另送体验金 |
| **Google Gemini** | `https://generativelanguage.googleapis.com/v1beta/openai` | `gemini-2.5-flash` | `gemini-2.5-flash` | 原生多模态且理科很强，免费层额度宽松（需海外网络） |

## 项目结构

```text
app/src/main/
├── AndroidManifest.xml
├── java/com/floatquiz/assistant/
│   ├── data/
│   │   ├── AppConfig.kt                # 配置模型与主流厂商预设
│   │   └── ConfigRepository.kt         # SharedPreferences 配置持久化
│   ├── network/
│   │   └── AiApiClient.kt              # OpenAI 兼容 SSE 流式客户端（文本 + 多模态）
│   ├── service/
│   │   ├── ScreenNodeExtractor.kt      # 无障碍节点遍历、阅读顺序重排与噪点过滤
│   │   ├── QuizAccessibilityService.kt # 无障碍服务（读字 + Android 11+ 内存取帧）
│   │   └── FloatingOverlayService.kt   # 全局悬浮窗前台服务与流式交互面板
│   └── ui/
│       └── MainActivity.kt             # 权限引导、API 配置、测试连接与浮窗开关
└── res/
    ├── layout/                         # 主界面与悬浮球/悬浮面板布局
    └── xml/accessibility_service_config.xml
```

## 如何编译为 APK

### 方式一：Android Studio 本地编译（推荐）
1. 使用 **Android Studio**（建议 Ladybug 及以上，内置 JDK 17）直接打开本目录。
2. 等待 Gradle 自动同步依赖。
3. 连接手机（开启 USB 调试）点击 **Run**，或在菜单选择 `Build -> Build Bundle(s) / APK(s) -> Build APK(s)`。

### 方式二：GitHub Actions 云端自动打包（无需本地安装 Android Studio）
1. 将本项目目录推送到你的 GitHub 仓库（分支 `main` 或 `master`）。
2. 在 GitHub 仓库页面的 **Actions** 标签下等待 `Build Android Debug APK` 工作流执行完成。
3. 在工作流底部的 **Artifacts** 中下载 `FloatQuizAssistant-debug-apk` 并安装到 Android 手机。

## 手机端使用步骤

1. 打开「浮窗解题助手」，点击**悬浮窗显示权限 -> 去开启**并授权。
2. 点击**无障碍读屏服务 -> 去开启**，在系统无障碍列表中找到「浮窗解题读屏服务」并打开。
   - *Android 13+ 提示*：如果是侧载安装 APK，系统可能提示「受限制的设置」。请到 **手机设置 -> 应用管理 -> 浮窗解题助手 -> 右上角三个点 -> 允许受限制的设置**，再回到无障碍设置中开启。
3. 在「AI 模型 API 配置」中选择一个厂商预设（或自定义 Base URL），填入你的 **API Key**，点击**保存配置**并可点击**测试连接**验证。
4. 点击**启动悬浮窗**，切到你的做题/学习软件，点击悬浮球即可读屏解题。
