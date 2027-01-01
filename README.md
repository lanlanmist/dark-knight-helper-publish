# 黎明界助手 · 台服「黎明界迷宮」桌面端

面向 Windows 的《超異域公主連結☆Re:Dive》台服（So-net）「黎明界迷宮」自动化辅助工具。游戏只在模拟器内运行，桌面端负责多设备隔离调度、本地画面识别与决策、运行记录，以及用于排障的诊断包导出。

本仓库是面向台服的桌面端分支，基于 [LimingjieDesktop](https://github.com/Flysky701/LimingjieDesktop) 的桌面架构做了台服资源、账号、入口与结算识别适配。仅供个人学习研究使用。各版本的更新记录见 [CHANGELOG.md](CHANGELOG.md)。

[下载最新 Release](../../releases/latest) · [更新日志](CHANGELOG.md) · [使用指南](assistant/docs/USER-GUIDE.md) · [开发说明](assistant/docs/DEVELOPMENT.md) · [已知限制](assistant/docs/KNOWN_LIMITATIONS.md) · [第三方声明](assistant/THIRD_PARTY_NOTICES.md)

> [!WARNING]
> **非官方工具**：本项目与游戏官方无关。自动化操作及非官方接口访问可能触发账号限制或封禁，使用前请自行评估风险。请遵守游戏用户协议与当地法律法规。

## 下载与启动

1. 前往 [Releases](../../releases) 下载 Windows 便携包 `LimingjieAssistant-desktop-*-win-x64.zip` 与同名 `.sha256` 文件。
2. 校验压缩包（PowerShell）：

   ```powershell
   Get-FileHash .\LimingjieAssistant-desktop-*-win-x64.zip -Algorithm SHA256
   ```

   将输出与 `.sha256` 文件中的哈希对比，一致后再解压。
3. 将压缩包**完整解压**到可写目录（例如 `D:\Tools\LimingjieAssistantTW`），解压后的结构应类似：

   ```text
   LimingjieAssistantTW\
   ├─ 启动台服.bat
   └─ LimingjieAssistant\
      ├─ LimingjieAssistant.exe
      ├─ app\
      ├─ models\
      ├─ runtime\
      └─ data\              （首次启动后生成）
   ```

4. **双击 `启动台服.bat` 启动，不要直接双击 `LimingjieAssistant.exe`。**

   `启动台服.bat` 会先设置 `DK_RESOURCE_PACK=tw-sonet`，再启动 `LimingjieAssistant\LimingjieAssistant.exe`。直接打开 exe 时资源包会回退到国服配置，台服的页面模板、繁体 OCR 与坐标 ROI 全部对不上，典型表现是识别不到页面或节点、任务立即停止、提示无法确定游戏客户端等。

   - 不要单独把 exe 移出目录，不要改名，也不要删除 `启动台服.bat`。
   - `启动台服.bat` 可以创建快捷方式放到桌面，但快捷方式的「起始位置」要指向解压目录，且不要修改 bat 内容。
   - 更新版本时先退出助手，备份 `LimingjieAssistant\data`，再用新版本文件替换 `LimingjieAssistant` 目录并把 `data` 放回原位。
   - 便携包未做代码签名，首次运行可能出现 SmartScreen 提示；确认来源与校验值后选择继续运行。

可选自检（不影响正式数据，用于确认运行时、模型与 OCR 资源完整）：

```powershell
.\LimingjieAssistant\LimingjieAssistant.exe --self-test --report report.json --data-dir '.\自检数据'
```

## 运行环境

| 项目 | 要求与说明 |
| --- | --- |
| 操作系统 | Windows 10（1809 或更高版本）/ Windows 11 64 位；便携包自带 Java 21 运行时 |
| 内存 | 至少 4 GB 可用内存，另为模拟器预留独立内存 |
| 模拟器 | MuMu Player 12（推荐）、雷电、蓝叠（Android 8.0 及以上实例），需开启本地 ADB 调试 |
| 游戏客户端 | 台服 So-net 客户端，包名 `tw.sonet.princessconnect` |
| 分辨率与画面 | **1920 × 1080 横屏**（推荐）；`1280 × 720` 为开放测试尺寸。隐藏 Android 虚拟导航栏，在游戏「黎明界设置」中关闭「播放角色加入动画」 |
| 网络 | 协议任务需能访问台服 API `https://api-pc.so-net.tw`；支持跟随系统代理、直连或自定义代理 |
| 触控 | 默认 MaaTouch（迷宫地图拖拽必需），常规点击可回退 ADB |

## 台服差异化适配

与国服桌面版相比，本分支针对台服做了以下适配：

### 1. 台服资源包 `tw-sonet`

- 由 `启动台服.bat` 注入 `DK_RESOURCE_PACK=tw-sonet`，启用台服的画面模板、入口/公会/难度/商店/编组/结算页面 ROI 与中文 PP-OCRv5 繁体识别资源。
- 奖励、事件、遗物与商店文本按台服用词处理（例如系列名「虛弱」映射为弱体体系）。
- 环境页与诊断包的 `environment.json` 会记录当前 `resourcePack` 与 `gameServer`，便于确认是否以台服资源启动。

### 2. 台服账号模型

- 服务器列表包含「台服 So-net」（`tw.sonet.princessconnect`），台服账号不需要国服登录账号与密码，与国服凭据分开保存。
- **占位账号**：台服三项凭据留空即可保存，用于路线、检查点与运行记录的账号键；适合「抓包导入 + 执行入口流程」。
- **三要素账号**：编辑台服账号时可填写 `udid / viewer_id / short_udid`，或使用界面上的两种获取方式：
  - 「玩家 ID + 引继密码」→「模拟登录并获取三要素」：纯协议模拟游客注册、引继与重登校验，不依赖模拟器，也不会切换模拟器内的登录账号；引继密码只用于本次请求，不保存。
  - 「从模拟器提取三要素」：需已连接设备并让游戏停在首页，通过 ADB 扫描模拟器内存并真实登录验证（可能需要 1–3 分钟）；`adb root` 可能让模拟器短暂断开，失败时重新连接后再试。
- 三要素等同免密登录凭据，仅通过 Windows DPAPI 加密保存在本机；切换助手内账号不会切换模拟器游戏内已登录的账号。
- 配置完整三要素后，台服账号可执行协议任务（刷开局、批量执行、读取当前开局）；占位账号执行协议任务时会收到明确提示，请改用抓包导入与入口流程。

### 3. 台服对局入口与刷开局

- 台服不通过国服 SDK 登录。需要在「刷开局设置」中使用「导入台服抓包」：选择包含 `labyrinth_enter.json` 与 `labyrinth_top.json` 的抓包目录。
- 导入会解析台服 `/labyrinth/enter`、`/labyrinth/top` 数据，生成本局节点、门禁与路线，并默认跟随抓包里的本局公会 `top.guild_id`（同时同步页面上的公会选择）。
- 导入后可执行「执行入口流程」或批量任务；局内初始角色、遗物、事件与战斗由画面识别接管。若游戏已经在中途，助手会在编组页识别稳定且可信的角色卡片，恢复本局已拥有角色。
- 抓包辅助脚本位于仓库 `tools/`（`tw_capture.py`、`tw_mitm_proxy.py`、`tw_cleanup_network.bat` 等）。抓包结束请务必执行清理：停止代理、清除模拟器代理键并重启模拟器恢复系统证书，避免后续登录或网络异常。

### 4. 结算得分识别

- 台服通关结果页的最终得分按台服繁中结算页适配：进入结果页后最多等待 4 秒，得分稳定 2 秒后点击关闭，避免越过结算页。
- 得分识别有两条链路：主链路 OCR 识别结果页总分区域；旁路 `RunScoreSidecar` 对结果页标题与总分做双帧一致性校验，识别成功后补记到本局记录。
- 这两条链路在结果页会自动保存结算截图（见「诊断包与日志」），用于后续核对识别是否正确。

### 5. 网络与环境检查

- 启动检查会分别探测国服 SDK 与台服 API，网络模式可选跟随系统代理、直连或自定义代理。
- 抓包时模拟器需要信任 MITM 证书并设置 HTTP 代理；清理脚本会恢复代理与证书挂载，若系统 CA 被影响会导致游戏内 HTTPS 失败，重启模拟器后恢复。

## 使用方式

1. **准备模拟器与游戏**：启动台服客户端并进入游戏，确认分辨率为 1920 × 1080 横屏、已隐藏虚拟导航栏、已关闭角色加入动画、已开启本地 ADB 调试。
2. **启动助手**：双击 `启动台服.bat`。
3. **连接设备**：打开「设置」页，等待自动探测在线模拟器并连接；也可手动填写 `127.0.0.1:端口`。找不到 ADB 时指定模拟器自带 `adb.exe` 或 Platform Tools。
4. **添加台服账号**：在「账号」页新建账号，服务器选择「台服 So-net」。
   - 只用抓包导入流程：三项凭据留空，直接保存为占位账号。
   - 要跑批量/刷开局协议任务：填写三要素，或用「模拟登录并获取三要素」/「从模拟器提取三要素」，核对后保存。
5. **绑定设备账号**：在「设备」页为模拟器绑定对应账号。多台模拟器各自拥有运行标签与后台 Worker，互不影响。
6. **配置策略与刷开局设置**：在「策略」页创建/编辑并启用方案；在运行页的刷开局设置中设置目标公会、难度、票数方式、目标分数与路线。
   - 台服新开局或中途接管：在刷开局设置里点击「导入台服抓包」，选择抓包目录。
7. **开始任务**：在运行台选择任务（批量自动执行 / 刷开局 / 读取当前开局 / 只读识别 / 执行入口流程），按 `F5` 开始，`F6` 暂停/继续，`F7` 停止当前设备，或使用「停止全部」。
8. **结束与退出**：先停止任务，再从托盘退出助手，避免后台 Worker 仍在操作模拟器。数据目录 `LimingjieAssistant\data` 可直接复制迁移；迁移前先退出助手。

## 诊断包与日志

为便于远程排障，助手提供事故现场、结算截图与一键诊断包导出。

### 界面入口

- 运行台与「环境 / 诊断」页会显示徽标：事故快照张数、结算截图张数。
- 点击结算截图徽标，或点击「导出诊断包」，选择保存位置即可得到 `limingjie-debug.zip`（默认文件名，可自行改名）。

### 诊断包内容

| 路径 | 内容 |
| --- | --- |
| `summary.txt` | `traceId`、事故快照数 `incidents`、结算截图数 `settlementShots` |
| `manifest.json` | 导出时间、计数、文件清单等摘要 |
| `latest-snapshot.json` | 最近一帧识别状态与页面快照（含 `runResultScore`、`settlementShotCount`） |
| `state-history.jsonl` | 状态历史 |
| `fast/history.ndjson` | 快速历史记录 |
| `environment.json` | 平台、运行环境、数据目录、`resourcePack`、`gameServer`、设备与账号摘要（已脱敏） |
| `runtime/history.ndjson` | 运行时历史 |
| `kernel/events.ndjson` | 七域事件内核事件 |
| `process.log` | 应用统一日志，带 `traceId`；含得分识别链路关键日志 |
| `user-console.log` | 控制台输出 |
| `incidents/` | 异常事故现场截图与快照（`序号_原因.png` + `.json`） |
| `settlement/` | 通关结果页结算截图环（`序号_原因.png` + `.json`） |

### 结算截图的触发规则

- 只在识别为「通关结果页（`RUN_CLEAR_RESULT`）」时截图，不干扰其他页面。
- 截图原因包括：
  - `result_enter`：进入结果页首帧；
  - `result_score_<得分>`：识别到的最终得分首次出现或发生变化；
  - `result_score_cleared`：原本识别到的得分丢失；
  - `result_interval`：停留在结果页期间每 1.5 秒最多补一张。
- 每轮结果页最多保存 6 张；全局只保留最近 10 张（总量上限约 24 MB），更早的自动淘汰。
- 每张截图配套的 `.json` 包含 `page`、`runResultScore`、`settlementReason`、`settlementShotIndex`、`settlementElapsedMillis`、`settlementCapturedAtMillis` 以及完整帧快照，可对照 PNG 判断是识别失败、等待超时还是页面未进入。

### 关键日志标签

在 `process.log` 中可按以下关键字检索：

- `RunScoreResolver`：结果页总分 OCR 进入/离开、识别文本与连续确认次数；
- `RunScoreSidecar`：旁路标题/总分双帧识别、跳过原因（帧数不足、时间跨度不足、分数不一致等）与补记结果；
- `Settlement`：结果页等待得分（`score-page-enter`、`score-ocr`、`score-settled`、`score-wait-timeout`、`final-score-closed`）；
- `LabyrinthNode`：`run-result-page`、`run-result-score` 与 `scoreSource`（collector / supplemented / external / unread）；
- `settlement-shot`：结算截图的保存与淘汰。

### 本地数据与日志

- 便携版的数据目录是 `LimingjieAssistant\data`，日志在其下的 `logs` 目录（包含 `crash-*.log` 崩溃报告）；也可用 `--data-dir` 指定数据目录。
- 反馈问题时请附上导出的诊断包，并说明：任务卡在哪一步、是否使用抓包导入、账号类型（占位/三要素，无需提供内容）、模拟器与分辨率、大致发生时间。

> 日志与快照会自动脱敏密码、token、`loginId`、`access_key` 等字段，但**不要**手动在反馈中附带账号密码、引继密码、三要素原文或抓包原始报文。

## 常见问题

**启动后识别不到任何页面，或提示无法确定游戏客户端**

确认是通过 `启动台服.bat` 启动，而不是直接双击 exe；确认使用的是台服客户端 `tw.sonet.princessconnect`、分辨率 1920 × 1080 横屏且已隐藏导航栏。

**协议任务提示台服账号尚未配置三要素**

在「账号」页编辑该账号，填写 `udid / viewer_id / short_udid`，或使用「模拟登录并获取三要素」「从模拟器提取三要素」；只跑抓包导入与入口流程时可以使用占位账号。

**提示另一个助手实例正在使用这个数据目录**

先检查系统托盘是否有正在运行的助手，完全退出后再启动；不要同时开两个指向同一 `data` 目录的实例。

**「导入台服抓包」失败**

确认所选目录或文件包含 `labyrinth_enter.json` 与 `labyrinth_top.json`，或选择抓包工具导出的目录；目录不能为空，文件需为完整 JSON。

**结算后最终得分没有记上 / 记错**

导出诊断包，查看 `settlement/` 里的结果页截图与对应 JSON，以及 `process.log` 中 `RunScoreResolver`、`RunScoreSidecar`、`Settlement` 的记录。若截图显示得分尚未出现就离开了结果页，可检查模拟器是否卡顿或动画过慢；把诊断包与现象一并反馈即可定位。

**模拟器突然连不上或 ADB 断开**

确认模拟器仍在运行，回到设置页点击重新检测；使用过抓包工具或 `adb root` 后，按 `tools/tw_cleanup_network.bat` 的提示清理并重启模拟器。

**抓包清理后游戏登录失败或 HTTPS 报错**

执行 `tools/tw_cleanup_network.bat` 清理代理与证书挂载，并按提示重启模拟器恢复系统 CA；恢复后重新连接模拟器内需要的系统 VPN/加速器。

## 目录结构

```text
.
├─ assistant/                 桌面端源码与文档
│  ├─ desktop/                Gradle 根工程（:app / :core / :device / :ocr / :platform）
│  ├─ launcher/启动台服.bat    便携包根目录的台服启动脚本
│  └─ docs/                   使用指南、开发说明、内核与已知限制
├─ docs/                      台服调研、抓包与玩法资料
├─ tools/                     台服抓包与 OCR 辅助脚本
└─ .github/                   Windows 构建与 Release 工作流
```

## 从源码构建

准备 **Windows x64** 与 **x64 JDK 21**，在仓库根目录执行：

```powershell
# 启动开发版（台服资源包）
$env:DK_RESOURCE_PACK = "tw-sonet"
assistant\desktop\gradlew.bat -p assistant\desktop :app:run

# 日常验证
assistant\desktop\gradlew.bat -p assistant\desktop check

# 打包 Windows 便携 ZIP 与 .sha256（输出到 assistant\desktop\app\build\dist\）
assistant\desktop\gradlew.bat -p assistant\desktop :app:packagePortableZip -PlimingjieNnBundleDir=<模型 bundle 目录>
```

- 打包任务会把 `assistant/launcher/启动台服.bat` 放在 ZIP 根目录，并校验便携包小于 2 GB、核对依赖清单与模型文件 SHA-256；模型 bundle（`r3_v3_a128_b128_dist4_s45`）可从 [LimingjieNN](https://github.com/Flysky701/LimingjieNN) 获取，也可用环境变量 `LIMINGJIE_NN_BUNDLE` 指定。
- 完整验证、OCR 离线评估与打包运行时自检的参数见[开发说明](assistant/docs/DEVELOPMENT.md)。
- 云端流程：推送到 `main` 或提交 PR 会运行 Windows 检查；推送与 `assistant/desktop/build.gradle.kts` 中 `version` 对应的标签（`v<版本>` 或 `desktop-v<版本>`）会运行检查、打包便携 ZIP 并自动创建 GitHub Release。也可在 Actions 中手动触发 `workflow_dispatch` 打包候选包。

## 已知限制

- 台服不提供国服协议的账号登录；新局入口依赖抓包导入或完整三要素的协议任务。
- 画面自动执行按 1920 × 1080 横屏校准（`1280 × 720` 为开放测试），其他分辨率仅建议用于连接、预览和只读识别。
- 台服部分事件、遗物与商店样本仍在补全，识别与策略以实际游戏版本为准；更多边界见[已知限制](assistant/docs/KNOWN_LIMITATIONS.md)与[使用指南](assistant/docs/USER-GUIDE.md)。

## 致谢与许可

- 桌面架构、识别与规划能力来自 [LimingjieDesktop](https://github.com/Flysky701/LimingjieDesktop) 与 [LimingjieNN](https://github.com/Flysky701/LimingjieNN)。
- 原始自动化思路与部分业务参考 [wbero/limingjie-assistant](https://github.com/wbero/limingjie-assistant) 等上游项目。
- 本项目自身贡献采用 [CC BY-NC-SA 4.0](assistant/LICENSE)；第三方代码、运行库、识别模型与游戏素材的来源、版权与许可见[第三方声明](assistant/THIRD_PARTY_NOTICES.md)。游戏内素材权利属于原权利人，请勿用于商业分发。
