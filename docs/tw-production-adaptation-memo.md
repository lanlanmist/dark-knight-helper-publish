# 台服生产端适配备忘录（2026-12-29）

> 触发：2026-12-29 尝试用生产端 GUI（`DK_RESOURCE_PACK=tw-sonet` + `:app:run`）做 D7 实机闭环验证（3 层 BOSS 多队 → 区域 4 末商店 7,499 到店）。GUI 能启动，但无法驱动台服；目前全部台服实机验证只能在 `src/probe/TwLiveProdProbe`（`:app:probeGraph`，临时探针）里跑。本备忘记录要修的生产端缺口，以后处理。

## 一、已确认的缺口（2026-12-29 复核代码）

1. **服务器枚举没有台服**
   - `core/.../protocol/bilibili/GameServer.kt`：只有国服 B 服 + 8 个渠道服，包名全是 `com.bilibili.priconne*`；无台服 `tw.sonet.princessconnect` → 账号页选不到台服、`selectedGameServer` 无法指向台服。
2. **客户端解析只认 CN 包名**
   - `core/.../automation/GameClientResolver.kt`：`resolve()` 只拿 `GameServer.packageName` 比对已安装包；`Known` 但未安装 → `NotInstalled`；`NoAccount` 时只按已安装 CN 包推断（台服设备恒 `Unavailable`）。
3. **批量/识别入口硬要求 CN 客户端可用且前台**
   - `app/.../DesktopAppGraph.kt`：`startLabyrinthAutoRun` 入口即 `gameClientResolution !is Available → return false`，并冻结 `frozenPackage = server.packageName`；`verifyBatchClient()` 校验 `loadLoginMaterial(id).server.packageName == frozenPackage == gamePackageName`（「账号服务器与游戏客户端尚未同步」）；`prepareBatchClient` 按 CN 包名关闭/重启客户端。
   - `startRecognition` 同样要求 `gameClientResolution is Available`（否则「无法确定游戏客户端，请检查账号服务器与模拟器中安装的客户端」）+ `checkVisualStart(gamePackageName)`。
   - 真实设备的 `DeviceService.queryForeground()` 返回 `tw.sonet.princessconnect`，所有 `expectedPackage` 比对都会拒绝。
4. **账号/凭据模型面向国服**
   - `GraphControlService.startTask` 非 `RECOGNIZE` 任务要求绑定/选中账号、`loadLoginMaterial(id)`、`AccountStartLease`；账号表单只有 B 服账密或渠道服 uid/access_key → 台服没有「免登录占位账号」模型。
   - 首次运行数据目录（`%LOCALAPPDATA%\LimingjieAssistant`）为空：无账号、无设备绑定。
5. **台服局入口不是正式能力**
   - 台服路线的唯一来源是 `labyrinthController.importTwCapture(capturePath)`（MITM 抓 `/labyrinth/enter`、`/labyrinth/top` 解密响应），目前只有探针调用；生产端没有「导入台服抓包 → 局内接管」的正式入口。
   - 开局角色（`joinedCharacters`）在新数据目录里为空：探针用 `TW_PROBE_SEED_ROSTER` 写 `RoomLabyrinthRunStateStore.recordPage(NODE_SELECTION, ...)` 兜底；生产端需要从实机识别/确认。
6. **测试/构建覆盖缺口**
   - 无台服 `GameServer` 相关单测；端到端只能手动跑 `:app:probeGraph`（`src/probe` 不进常规 `test/check`）。

## 二、当前临时替代（2026-12-29 现状）

- **实机执行**：`:app:probeGraph` → `TwLiveProdProbe`（`app/src/probe/.../TwLiveProdProbe.kt`）
  - `TwAdbDevice` 包装 `DeviceService`：直接报告真实台服包 `tw.sonet.princessconnect`（identity/foreground 均为真实包）；`tap/swipe/back` 走真 adb（1920×1080）；`launch/forceStop/isPackageRunning/home` 被 stub。
  - 建占位账号 `alias=tw-live-probe`、`serverId=tw-sonet`（`GameServer.TW_SONET`，无需登录凭据）、`credentialKey=synthetic-unused`；`ResourcePacks.activeId=TW_SONET`；`selectDifficulty(7)`；`TW_PROBE_GUILD` 仅在显式设置时覆盖页面公会，缺省跟随抓包 `top.guild_id`（导入后 `selectedGuildId` 同步）。
  - `TW_PROBE_CAPTURE_DIR` 指向抓包目录 → `importTwCapture`；`TW_PROBE_SEED_ROSTER="id:name,..."` 种子开局角色；`TW_PROBE_GUILD` 显式覆盖公会（不设置则跟随抓包 `top.guild_id`）；`TW_PROBE_STRATEGY` 默认 `d7`（创建并启用 `Difficulty7Guild1Preset.strategy`），`off/account/default` 不套用；`<outDir>/STOP` 优雅停止；`TW_PROBE_TIMEOUT_MINUTES` 超时。
  - 关键页存证：`RELIC_CHOICE`/`EVENT_CHOICE`/`EVENT_ANIMATION`/`LINK_CHOICE`/`ITEM_REWARD`/`CHARACTER_JOINED`/`SHOP*`/`BATTLE_RESULT`/`TW_DEPART_REWARD` 另存 `<outDir>/shots/key/`（不受 `shots/` 前 200 张上限限制）。
  - 启动脚本：`.cache/run_probe.ps1`（参数 OutDir / CaptureDir / TimeoutMinutes / IncludeNormalBosses / Seed / Guild / Strategy / KeepData / SkipImport；adb `E:\Games\MuMu Player 12\nx_main\adb.exe`，serial `127.0.0.1:16480`）。
- **抓包链路**（`.cache/tw_mitm` 全部 gitignored）：
  - 一键入口：`python tools/tw_capture.py start`（证书 → `adb root` → `/data/local/tmp/cacerts` 复制与 CA push → `/system/etc/security/cacerts` 与 `/apex/com.android.conscrypt/cacerts` bind mount + zygote 命名空间 `nsenter` 补挂载 → 后台 MITM 代理 → `settings put global http_proxy 10.0.2.2:8888`）；`status` 只读核对，`stop` 停代理并清代理键，`cleanup` 调 `tools/tw_cleanup_network.bat`（重启恢复系统 CA）。
  - 证书：`python tools/tw_mitm_certs.py` → `ca.pem` / `server.pem` / `server.key` / `ca_hash.txt`（当前 hash `0e4d3d39`；`tw_capture.py` 会在缺失时自动调用）。
  - 代理：`python tools/tw_mitm_proxy.py --listen 0.0.0.0:8888 --upstream http://127.0.0.1:<本地代理端口> --out <captureDir>`（上游为宿主机本地 HTTP 代理）；后台进程由 `tw_capture.py start` 托管（`.cache/tw_mitm/proxy.pid`、`logs/proxy.log`）。
  - 设备（MuMu，SDK 35 / Android 15，`adb root` 可用）：`settings put global http_proxy 10.0.2.2:8888`；CA 注入系统证书存储（bind mount 覆盖 `/system/etc/security/cacerts` 与 `/apex/com.android.conscrypt/cacerts`，并用 `nsenter` 进 zygote mount namespace 补挂载；重启游戏生效）。
  - 抓到 `/labyrinth/enter` 后：代理直接写 `<out>/labyrinth_enter.json` + `labyrinth_top.json`；按 enter_seq 精确导出用 `python tools/tw_capture.py export [--enter-seq N]`（替代旧 `.cache/make_capture.py`，例：`.cache/tw_mitm_capture_118`）。
  - 收尾清理：`python tools/tw_capture.py stop`（停代理 + 清代理键，不删 cacerts）；`python tools/tw_capture.py cleanup` 调 `tools/tw_cleanup_network.bat`（删 proxy keys、`/data/local/tmp/cacerts`、adb 映射、无障碍残留，重启恢复 CA 并只读核对 hosts/iptables/VPN）。

## 三、后续修复清单（建议顺序）

- [x] **P1 服务器枚举**：`GameServer` 增台服条目 `TW_SONET`（storageId `tw-sonet`，displayName `台服 So-net`，packageName `tw.sonet.princessconnect`），并新增 `requiresGameCredentials`（TW=false）；`GameClientResolver` 按 `GameServer.entries` 泛化自动支持台服包，`GameClientResolverTest` 已覆盖。
- [x] **P1 客户端解析与校验**：`GameClientResolver`、`DesktopAppGraph`（`selectedGameServer`/`gamePackageName`/`startLabyrinthAutoRun`/`verifyBatchClient`/`prepareBatchClient`/`startRecognition`/`checkVisualStart`）、`GraphControlService.startTask` 均按选中服务器的包名工作，台服包 `tw.sonet.princessconnect` 可用；`ManagedDeviceService` 的包集合来自 `GameServer.entries` 自动包含台服；`gameGatewayFor` 拒绝无需凭据的台服账号并给出清晰提示。
- [x] **P1 账号模型**：支持无需凭据的台服占位账号——`AccountInputValidator` 对 `!requiresGameCredentials` 跳过 loginId/密码必填；`AccountRepository.loadEditor/loadLoginMaterial` 缺失凭据时合成空凭据（编辑/启动检查视为凭据就绪）；`AccountViewModel` 不要求密码；`WorkPages.AccountEditor` 隐藏账密输入并显示台服占位提示；`BilibiliNativeLoginCoordinator.start` 与 `LabyrinthController.ensureGameSession` 对台服账号直接拒绝并提示使用抓包导入后执行局内任务；账号换服到台服无需重填密码（离开台服仍需）。
- [ ] **P2 台服局入口**：生产端正式支持「导入台服抓包（enter/top）→ 路线/门禁 → 局内接管」；开局角色从实机识别/确认（替代 probe 的 `TW_PROBE_SEED_ROSTER`）；GUI 给出对应提示。
  - [x] 2026-12-29 阶段一第 6 项（账号解耦·免租约）：`requiresGameCredentials=false` 的台服占位账号在 `GraphControlService.startTask`（共享/本地两分支）不再获取 `AccountStartLease` 与 UID 认证租约；`DesktopAppGraph.startLabyrinthAutoRun` 对台服账号快速拒绝（不查询/强停/拉起客户端）并提示改用抓包导入 + 执行入口流程；`RunConsolePresenter.startMissing` 对台服账号的 BATCH/REROLL/READ 给出台服专属提示。占位账号仍作为路线/检查点/运行态的 `accountId` 存储键保留。测试：`GraphControlServiceTest.twPlaceholderAccountStartsWithoutOccupyingAccountStartLease`、`SharedDataIntegrationTest.twPlaceholderSharedRuntimeStartsWithoutAccountStartLease`、`DesktopGraphIntegrationTest.twPlaceholderAccountBatchAutoRunFailsFastWithoutProtocolClient`、`RunConsolePresenterTest.twPlaceholderAccountRoutesProtocolTasksToCaptureAndEntry`。
  - [x] 2026-12-29 开局角色识别替代探针种子：`labyrinthBattleRosterRecoveryMatches`（`LabyrinthPageRuntimePolicy.kt`）在编组页 `STABLE` 帧只采纳 trusted、非空 id/displayName 且置信度 ≥ `LABYRINTH_BATTLE_CHARACTER_SAFE_CONFIDENCE`（0.35）的已识别卡片（角色列表 + 当前成员条，按 canonical id 去重）；`LabyrinthEntryRecognitionSession.persistObservation` 仅在 `joinedCharacters` 为空且无其它调和证据时调用，按 `replaceOpening` 路径落库（带公会赠送角色与 `openingRelicReceipt(enterId, complete=false)`，支持同 enterId 继续恢复），已有 roster 不会被编组页观测覆盖。正常从大厅开局仍走 `INITIAL_CHARACTER_SELECTION → CHARACTER_JOINED` 识别（run31 已验证）；该恢复覆盖「新数据目录 + 游戏已在中途」时规划器报「没有已获得的可用角色」的场景。测试：`LabyrinthBattleRosterRecoveryTest`（3 例）、`LabyrinthPageRuntimePolicyTest.battle team editor recovers owned roles when no roster is recorded yet`、`LabyrinthPageRuntimePolicyTest.battle team roster recovery only adopts stable safely identified cards`。
- [x] **P2 抓包工具产品化**：`tools/tw_capture.py` 单脚本收拢 MITM 证书 / CA 注入 / 代理 / 代理设置 / 抓包导出：`start`（证书 + `adb root` + `/data/local/tmp/cacerts` 复制与 CA push + `/system/etc/security/cacerts` 与 `/apex/com.android.conscrypt/cacerts` bind mount + zygote `nsenter` 补挂载 + 后台 `tw_mitm_proxy.py` + `http_proxy`）、`inject`、`status`（只读）、`export`（替代 `.cache/make_capture.py`，按进程 run 分组处理 `seq` 重置，导出 `labyrinth_enter.json`/`labyrinth_top.json` 并打印 `summon_unit`）、`stop`（停代理 + 清 5 个代理键，不删 cacerts 避免 `//deleted`）、`cleanup`（调 `tools/tw_cleanup_network.bat`）；桌面端已有「刷开局设置 → 导入台服抓包」目录入口（`LabyrinthController.importTwCapture`）。自检：`status` 离线不报错、`export` 对历史 `traffic.jsonl`（enter_seq 80 / enter_id 117）与 `.cache/tw_mitm_capture_117` 内容一致、后台代理启动/停止验证通过；设备侧 `start/inject/cleanup` 待模拟器在线后实机验证。
- [ ] **P3 清理探针**：生产端台服跑通后删除 `src/probe/TwLiveProdProbe.kt`（注释写的是 deleted before commit）。
- **验收标准**：`DK_RESOURCE_PACK=tw-sonet` 下用 `:app:run`（GUI）：添加台服账号 → 连接 MuMu 设备 → 识别/批量任务直接以 `tw.sonet.princessconnect` 前台运行 → 完成 D7 实机闭环（3 层 BOSS 多队 → 区域 4 商店 7,499 到店），不再依赖 `src/probe`。

## 四、2026-12-29 实机验证新增发现（run31 / enter 123，美食殿堂 D7）

背景：生产端探针首次在台服 D7 实机连着推进到区域 3 中段（自动完成开局出发奖励→3 名初始角色→邀请→关角色加入→按 36 节点路线推进，area1 普战/事件/连结/遗物、area2 连结×3/普战/EX战#20502/遗物×2、area3 普战#30202/事件#30302(获得镜华(哥德))/目标连结#30402，约 17 分钟 109 动作 597 帧），随后在「落点不符」处被会话保护逻辑 `stopImmediately`。需要以后修复/补齐的点：

1. **公会硬编码 → 跟随本局公会**（已正式化，探针改为缺省跟随抓包）
   - 探针原 `selectGuild(2)`（破曉之星）写死；新刷的局是美食殿堂 guild_id=1。`importTwCapture` 用 `selectedGuildId` 当 effectiveGuildId，参与路线评分、开局遗物规则与开局人选计划（`LabyrinthOpeningRosterPolicy`：guild1 = 1059 可可萝 / 1118 贪吃佩可(新年) / 1119 可可萝(新年)；guild2 = 1156 优衣(祭服) / 1001 日和 / 1089 怜(新年)）。
   - 正式化：`TwLabyrinthCaptureImporter.evaluate` 增加 `preferCaptureGuild`（默认 false 保持其他调用页面优先）；`LabyrinthController.importTwCaptureAdmitted` 传入 `preferCaptureGuild = true`，导入成功后将 `selectedGuildId` 同步为 `receipt.guildId`（抓包 top.guild_id 缺失时回退页面公会）。`TwLiveProdProbe.kt` 不再默认选 2，仅 `TW_PROBE_GUILD` 显式指定时覆盖。
2. **新事件 id 1124（競技場类变体）未收录**
   - 服务端 `/labyrinth/move` 返回 `status: {type: 4, event_id: 1124}`，画面为「出現了事件！發現了魔物們聚集的競技場！」二选一：左「挑戰戰鬥格子（NORMAL）的敵人 +始源盧幣×400」/ 右「挑戰戰鬥格子（EXTREME）的敵人 +始源盧幣×600」。
   - 现有代码只认 `1105/1109/1113/1117` 四个 arena 变体（`LabyrinthEventRecognition.variantIds`、`LabyrinthEventChoicePlanner.plannedEventIds`、UnknownEventPool 等），OCR 把它归一到 area3 的 1113。planner 侧「最后一项=EX」的规则对外观一致；但事件表、OCR、测试夹具要补 1124，并把「选完直接进入战斗」的后续（`choice_event` → `event_effect` 返回 `status.type=5 quest_id=770422402` → `battle_start` → 结算 → 回地图/下一节点）纳入识别与路线游标推进验证。
3. **点击目标与实际落点不一致（本轮最关键 bug）**
   - 探针日志：点击「连结#30402」→ 识别移动确认弹窗 → 确认移动 → 游戏实际进入的却是相邻格 **30403**（事件格 block_type=5，MITM `/labyrinth/move req block_id=30403`），弹出事件页。
   - 30402(block_type=4 連結) 与 30401/30403(block_type=5 事件) 同为 30302 的下一列可达子格（`next=[30401,30402,30403]`），疑似「节点→屏幕坐标」在该列/该镜头下点偏到相邻行；也可能与地图滚动/镜头偏移补偿有关。要查 `LabyrinthNodeClassifier`/地图点击坐标（area3 30402 点击点 (960,332)）。
   - 连带问题：fork 节点确认后落点类型不符（期望 LINK_CHOICE 实得 EVENT_CHOICE）时，`LabyrinthEntryRecognitionSession.kt:12038-12042` 的 `continuationThroughObservedSibling` 找不到与保存路线/策略一致的分支，直接 `finishFromPlanner(..., stopImmediately = true)` 整个会话 STOPPED 退出，期间无法恢复、也不能降级为暂停等人工确认。建议：① 落点校验里把「实际进入的相邻节点」视为可归因分叉（30403→30503 与 30503→30601→30701 仍能到 BOSS），按实际落点重新规划后继续；② 无法唯一续接时改为可恢复暂停（保留会话/状态）而不是终止整个 runtime；③ 点击坐标修正验证（先校验地图节点命中再点确认）。
4. **探针刷开局 TARGET 条件等价于 BOSS 筛选**（本轮 5 局实测）
   - 默认只选 EASY：area3 = [301206 碎裂魔像, 306604 猛毒火蠑螈]，area5 = [310103 狂怒綠龍, 315004 哥布林領主]；`TW_PROBE_INCLUDE_NORMAL_BOSSES=1` 才放宽 NORMAL。
   - 实测 119（a3 303306 闇黑石像鬼/a5 301701 賈巴沃克 HARD）→ NOT_TARGET；120（303306/302501 奇美拉）→ NOT_TARGET；121、122（306604/319401 究極守護獸 HARD）→ NOT_TARGET；123（301206/310103 双 EASY）→ TARGET。import 失败时 probe 立即 start-failed 且不改设备状态。
   - 撤退/重进无损循环已确认：票 96↔97，撤退确认框三要素（將不獲得獎勵並結束。+ 迷宮通行證 96▶97 + ❗將會退還迷宮通行證。）后才点 OK(1180,740)；重进：出發(1150,600) → 公会 進行選擇(285,797) → 出發(1392,936)。
5. **抓包清理注意**（本轮踩到的坑）
   - `rm -rf /data/local/tmp/cacerts` 后，之前 bind mount 到 `/system/etc/security/cacerts` 与 `/apex/com.android.conscrypt/cacerts` 的挂载点会指向 `cacerts//deleted`（空目录），系统 CA 存储变 0 个，所有 HTTPS 信任失败；必须重启模拟器（`adb reboot`）恢复（恢复后 145 个）并重新拉起模拟器内系统 VPN 类加速器（需手动点连接 VPN）。`tools/tw_cleanup_network.bat` 已补「[3/6] 重启模拟器恢复系统 CA → 核对 CA 数量（145）→ 拉起模拟器内系统 VPN 类加速器（手动点连接 VPN）」步骤。
6. **D7 实测探针未套用 D7 策略预设（run31 无弱体遗物的策略层根因，已临时修复）**
   - run31 的 4 次遗物选择 reason 全是默认配置：「区域1/2：补4层仅作加分；加速/会心…」「本轮没有加速，不切换主追印记」→ `relicMarkPriority` 为空、`baselineLastArea=3`、`baselineTarget=4`、`debuffPivotMinimum=12`。`Difficulty7Guild1Preset.strategy`（弱体首位、`debuffPivotMinimum=5`、`baselineLastArea=0`、`ShopPolicyPreset.D7`）已定义但未被 `TwLiveProdProbe.kt` 引用；默认规则里 `baselineMarks=[加速,会心,守备]` 区域 1–3 补 4 层的加分压过弱体候选，`debuffCanPivot` 又要弱体 ≥12 层才触发，所以前期即使刷出弱体牌也会判输。
   - 本轮 run31 直接原因是候选没出：4 次选择（遗物格 10601/20401/20701 + EX 战 #20502 奖励）的候选/已选全部是 强化/加速/会心/守备，21 个 `mark=弱体` 遗物 id 在 `proxy_118.log` 命中 0 次；D7 弱体 15 核心来源区域 4 末商店 32006 霜影虛裝深淵大帝（虛弱+5，7,499）也未到店（全程无 `/labyrinth/shop` 调用）。
   - 临时：`TwLiveProdProbe.kt` 默认创建并启用「难度7 · 美食殿堂」策略预设（`Difficulty7Guild1Preset.strategy`），`TW_PROBE_STRATEGY=off/account/default` 退回账号原策略；`.cache/run_probe.ps1` 增 `-Strategy`。正式版应让策略预设与难度/攻略绑定，不要落在 `LabyrinthStrategySettings()` 默认值。
7. **探针存证缺口（已临时修复）**
   - `shots/` 只保存前 200 张（`shotIndex >= 200` 直接 return），run31 后期（a23 之后）的遗物三选一/事件/商店/战斗结果页没有 PNG；MITM 控制台 `data:` 截断 400 字节，导致 EX 战 #20502 三选一的后两张候选看不到（完整 JSON 在 `traffic.jsonl`）。
   - 临时：关键页（`RELIC_CHOICE` / `EVENT_CHOICE` / `EVENT_ANIMATION` / `LINK_CHOICE` / `ITEM_REWARD` / `CHARACTER_JOINED` / `SHOP*` / `BATTLE_RESULT` / `TW_DEPART_REWARD`）单独存入 `<outDir>/shots/key/`，不计入 200 张上限；`tools/tw_mitm_proxy.py` 控制台 data 截断 400→4000。生产端实机验证时关键页也建议留图。
8. **台服系列名「虛弱」别名（预防性已补）**
   - 台服游戏内系列名是「虛弱」（攻略称「弱体」）；`LabyrinthRelicMark.fromLabel` 原来只认「弱体/削弱/崩弱」，已补「虛弱/虚弱」→ DEBUFF；`LabyrinthRelicDetailText.parseVisibleSeries` 标题正则同步补 `虛弱|虚弱`；单测 `LabyrinthRelicDetailTextTest` 覆盖。下次实机见到弱体系时确认 OCR 文本是否确为「虛弱」。

## 五、相关文档

- `docs/tw-network-capture-memo.md`（抓包链路拓扑确认：模拟器 → 宿主机 MITM → 宿主机本地代理，启动与清理）
- `README.md`（台服：`DK_RESOURCE_PACK=tw-sonet` 启动、自检命令）
- `docs/tw-jp-research.md` §6.3–§6.10（入口四页、planner、会话层、难度 7、冷启动流程）
- `docs/d7-playbook.md`（D7 实机手册、坐标、撤退三要素）
- `desktop/docs/USER-GUIDE.md`（账号/设备/任务操作说明）
