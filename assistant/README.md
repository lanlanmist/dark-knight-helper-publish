# 黎明界助手 · Windows 桌面端（开发说明）

《超異域公主連結☆Re:Dive》台服「黎明界迷宮」桌面自动化助手的源码目录。游戏只在模拟器内运行，桌面端负责多设备隔离调度、本地识别决策与运行数据记录。用户下载、启动方式、台服差异化适配与诊断包说明请先阅读仓库根目录的 [README](../README.md)。

> [!WARNING]
> 非官方工具，与游戏官方无关。自动化操作及非官方接口访问可能触发账号限制或封禁，请自行评估风险。

## 模块职责

| 模块 | 核心职责 |
| --- | --- |
| `:app` | Compose Desktop 界面、总控与共享数据服务、战斗 ONNX 加载、每设备 Worker JVM 调度、诊断包导出入口 |
| `:core` | 纯 Kotlin/JVM 业务逻辑、七域迷宫事件内核、路线与收益规划、Room 持久化与领域资源（无 UI 框架依赖） |
| `:device` | ADB 工具探测、模拟器端口发现、设备身份校验、Raw/PNG 截图与 MaaTouch 触控 |
| `:ocr` | 固定中文 PP-OCRv5 ONNX 异步识别、Skia 像素解码与离线样本评估 |
| `:platform` | 便携/用户数据目录解析、Windows DPAPI 凭据加密、防空闲睡眠与子进程生命周期 |

桌面端采用主控进程 + 每设备独立 Worker JVM 的多进程隔离架构；台服资源包 `tw-sonet` 通过环境变量 `DK_RESOURCE_PACK` 选择。

## 构建与验证

准备 Windows x64 与 x64 JDK 21，在仓库根目录执行：

```powershell
# 开发版运行（台服资源包）
$env:DK_RESOURCE_PACK = "tw-sonet"
assistant\desktop\gradlew.bat -p assistant\desktop :app:run

# 日常验证（快档）
assistant\desktop\gradlew.bat -p assistant\desktop check

# 完整常规验证（含 UI、集成与回放）
assistant\desktop\gradlew.bat -p assistant\desktop check -Pfull

# 打包便携 ZIP 与 .sha256（输出到 assistant\desktop\app\build\dist\）
assistant\desktop\gradlew.bat -p assistant\desktop :app:packagePortableZip -PlimingjieNnBundleDir=<模型目录>
```

- 便携包内置并逐文件校验 `LimingjieNN` 双塔 ONNX 战斗模型包（`r3_v3_a128_b128_dist4_s45`）；默认读取 `../LimingjieNN`，也可用 `-PlimingjieNnBundleDir=<目录>` 或环境变量 `LIMINGJIE_NN_BUNDLE` 指定。
- `packagePortableZip` 会把 `launcher/启动台服.bat` 放到 ZIP 根目录，并校验包体小于 100 MB 与依赖许可清单。
- 运行时自检：`assistant\desktop\gradlew.bat -p assistant\desktop :app:packagePortableZip -PincludePackagedRuntime`，或直接执行 `LimingjieAssistant.exe --self-test --report report.json --data-dir <目录>`。
- OCR 离线评估用 `-PincludeOcrEval` 加入 `check`。
- 云端 Windows 工作流位于仓库根 `.github/workflows/desktop-ci.yml`：推送到 `main`/PR 运行 `check`；推送 `v<version>` 或 `desktop-v<version>` 标签会打包并创建 GitHub Release。

## 目录说明

- `desktop/`：Gradle 根工程（`settings.gradle.kts` 在此）。
- `launcher/启动台服.bat`：设置 `DK_RESOURCE_PACK=tw-sonet` 后启动 `LimingjieAssistant.exe`，是发布包的唯一推荐启动入口。
- `docs/`：[使用指南](docs/USER-GUIDE.md)、[开发说明](docs/DEVELOPMENT.md)、[内核重构](docs/KERNEL_REFACTOR.md)、[已知限制](docs/KNOWN_LIMITATIONS.md)。
- `tools/`：角色/图标导入与离线核对脚本；台服抓包脚本位于仓库根 `tools/`。

## 诊断与日志

- 诊断记录器在 `:core` 的 `LabyrinthDiagnosticsRecorder`：自动保存异常事故现场（`incidents/`）与通关结果页结算截图环（`settlement/`），导出为 `limingjie-debug.zip`。
- 结果页截图按进入首帧、得分变化、1.5 秒间隔触发，每轮最多 6 张、全局保留最近 10 张（约 24 MB 上限）；PNG 同目录附 JSON 快照。
- 得分识别日志标签：`RunScoreResolver`、`RunScoreSidecar`、`Settlement`、`LabyrinthNode`、`settlement-shot`。诊断包用户侧说明见根 [README](../README.md#诊断包与日志)。

## 参考与许可

- 上游桌面项目：[Flysky701/LimingjieDesktop](https://github.com/Flysky701/LimingjieDesktop)，配套模型仓库：[Flysky701/LimingjieNN](https://github.com/Flysky701/LimingjieNN)。
- 历史参考项目（AutoPCR、LandosolRoster、priconne-database、MaaTouch 等）与完整许可边界见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- 本项目自身贡献采用 [CC BY-NC-SA 4.0](LICENSE)。
