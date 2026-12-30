# 台服「黎明界迷宮」调研：实测机制、繁中 OCR 抽样与日/台服资料汇总

> 记录日期：2026-12-25（2026-12-26 补充 §3.5：难度 6 单局延长实测，区域 3→5）  
> 证据目录：`docs/captures/2026-12-25/`（共 200+ 张 1920×1080 截图，下文以文件名引用）；`docs/captures/2026-12-26/`（282 张，难度 6 单局全程，见 §3.5）  
> 基线项目：`vendor/LimingjieDesktop`（Flysky701/LimingjieDesktop，commit `b62699d`，2026-12-24，v2.1.3-beta.2，仅 `--depth 1`）

---

## 0. 结论速览

1. 台服（So-net 代理，`tw.sonet.princessconnect`）「黎明界迷宮」与日服「黎明界ラビリンス」、国服「黎明界迷宫」是同一套玩法，界面文案为**繁体中文**，可直接对照日服资料做决策。
2. 台服当前版本已有 **难度 1–10**：难度 1–5 为 β 版首发档位，难度 6–10 为 2026-09 追加（官方 FB 预告：更高分数倍率 + 宝箱升级机率提升）。本账号 **难度 10 未解锁（锁定）**，难度 6 可自由选择。
3. 全部 14 个公会的「公會詳情」（出發獎勵 / 可以取得的獎勵）已截图采集。
4. **票务铁律（实测验证）**：
   - `撤退（無獎勵）` → 确认框写「將不獲得獎勵並結束。」+「迷宮通行證 91 ▶ 92」+ 红字「❗將會退還迷宮通行證。」；
   - `返回（有獎勵）` → 确认框写「將結束目前挑戰，帶回已獲得的獎勵。確定嗎？」，**没有**票数箭头与退票红字。
   - 所有自动化测试**只允许走 `撤退（無獎勵）`**。本轮难度 6 全程一局（2 战 + 連結印記 + EVENT + 迷宮遺物 → 区域 2/5）收尾后，大厅仍 92/99，验证成功。
   - 2026-12-26 难度 6 单局（走完 5 区域、停在终局 BOSS 前）第二次验证：`撤退（無獎勵）` 确认框 `91 ▶ 92` → 大厅 `92/99`（§3.5）。
5. 繁体 OCR 抽样（RapidOCR / PP-OCRv6 small）显示：**正文繁体识别基本可用（置信度 ≥0.95）**，但**专有名词（公会名、遗物名、货币名）会错**，需要词表纠错或扩充字典；`vendor/LimingjieDesktop` 自带的 PP-OCRv5 识别模型为中文（简体）词表，迁移台服必须替换/扩充字典并补充繁体样本。

---

## 1. 台服 ↔ 日服 ↔ 国服 术语对照（从截图中实测采集）

| 台服（繁中，截图所见） | 日服 / 国服（简体） | 备注 |
| --- | --- | --- |
| 黎明界迷宮 | 黎明界ラビリンス / 黎明界迷宫 | 大厅入口：底部 `冒險` → 卡片 `黎明界` |
| 迷宮通行證 | 迷宮通行證 / 迷宫通行证 | 上限 99；每日 12:00 发 1 张 |
| 出發 | 出発 / 出发 | 大厅主按钮，显示 `持有的通行證 92/99` |
| 出發獎勵 | 出発報酬 | 公会详情页第一个 tab |
| 可以取得的獎勵 | 獲得可能な報酬 | 公会详情页第二个 tab（宝箱抽选池） |
| 公會詳情 | ギルド詳細 | 弹窗标题 |
| 變更難易度 | 難易度変更 | 左上图标按钮 |
| 進行選擇 | 選択する | 公会卡片按钮 |
| 確認移動目的地 | 移動先確認 | 地图节点点击后弹窗（取消 740,738 / OK 1185,738） |
| 編組隊伍 | 編成 | 战斗前选最多 5 人（实际可选到 4–5 张卡） |
| 總戰力 | 総戦力 | 编组页显示 |
| 戰鬥開始 | バトル開始 | 1700,908 |
| 獲得道具機會！ | アイテム獲得チャンス | 三选一，右上「還有1次」 |
| 出現事件！ | イベント発生 | 如「公會管理協會」二选一 |
| 撤退（無獎勵） | 撤退（報酬なし） | **唯一允许的结束方式**，退票 |
| 返回（有獎勵） | 帰還（報酬あり） | 禁止在测试中确认 |
| 結束確認 | 終了確認 | 确认框标题 |
| 始源盧幣 | 始源ルピ / 始源虚币 | 台服原文即「始源盧幣」（OCR 1.00 + 裁图复核），不是「虚幣」 |
| 始源碎片 / 始源強化 | 始源のかけら / 始源強化 | 迷宫外养成 |
| 迷宮遺物 / 遺物圖鑑 | 迷宮遺物 / 遺物図鑑 | 局内限时道具 |
| 迷宮商店 / 迷宮硬幣 | 迷宮ショップ / 迷宮コイン | 购买 EX★5 配件等 |
| 跳過（右上） | スキップ | 扫荡：需该公会已通关该难度 |

---

## 2. 官方规则（公告原文要点）

### 2.1 台服官方公告（So-net，2025-10-09，newsDetail/3573）

- 消耗 1 张「迷宮通行證」挑战，可把奖励带回家；没有通行证仍可挑战，但**无法获得奖励 / 达成任务 / 解放新难度 / 计入通关次数**。
- 开始挑战时选择 1 个同行公会，除了该公会所属角色可作为出发伙伴邀请之外，还能获得与该公会相关的「迷宮遺物」。
- 迷宮遺物在通關、返回、撤退时消失，不可带到下次。
- 通行證：首次进入迷宫给 3 张；之后每天 12:00 给 1 张（不登录也发，可累加，上限 99）；**不帶回獎勵直接撤退会归还已消耗的通行證**。
- 难度：最初 5 阶，最初只能打难度 1；任一公会通关当前最高难度后解放下一阶；难度越高区域数越多、敌人越强，各难度都有影响战局的效果（从「難度變更」或局内地图「難度詳細資訊」查看）。
- 扫荡：已通关的难度可用通行證扫荡（该公会未通关的难度不可扫荡）；扫荡奖励少于正常通关。
- 始源強化：消耗局内限定「始源碎片」点节点，获得迷宫内生效的恩惠（可在通关或中途返回时获得）。
- 任务：普通任务 + 公会任务。
- 奖励一览：获得「迷宮代幣」到一定数量后领取。
- 遺物圖鑑：每次登录新遺物可领奖励。
- EX★5 配件：从宝箱有几率获得，也可在迷宮商店买；不能普通强化/上限解放，可用「究極鍊成」加副能力；分解得 EX 装备强化 Pt/鍊成 Pt/EX 配件币/阿爾克絲幣（400 枚）。
- 解锁条件：通关主线 65-1（NORMAL）；在底部「選單 → 幫助 → 黎明界迷宮」可看游戏内说明。

### 2.2 追加难度（台服 FB 更新预告 2026-09-15 / 日服公告 2026-04-30）

- 追加难度 **6、7、8、9、10**；高难度分数倍率更高，且**宝箱升级机率提升**；同时追加可选公会（台服列表已到 14 个）。

---

## 3. 台服实测流程（2026-12-25，1920×1080，MuMu 12，`emulator-5554`）

### 3.1 入口与选关（大厅 → 出发）

| 步骤 | 操作 | 截图 |
| --- | --- | --- |
| 1 | 底部 `冒險`（1073,1045）→ 卡片 `黎明界`（1745,575） | `128_back_to_lobby.png` |
| 2 | 大厅 `出發`（1150,595）→ 进入公会选择页（显示 `持有的通行證 92/99` 与 `出發獎勵 取得數+1`） | `128` |
| 3 | 左上 `變更難易度`（1685,80）→ 难度面板（滚动选择 D1–D10，D10 锁定） | 难度面板截图 |
| 4 | 点选 `難度6` 单选（567,617，滑到可见区域后）→ `變更`（1185,952） | `45_guild_d6.png` |
| 5 | 公会卡片点 `進行選擇`（如美食殿堂 288,815）→ 确认框显示 `難度6`、`迷宮通行證 92 ▶ 91` | `46` |
| 6 | `出發`（1408,946）→ `出發獎勵` 弹窗 → `關閉`（960,958） | `48` |
| 7 | `選擇角色`（0/3，从自己池里挑 3 人，卡片带序號徽章）→ `進行邀請`（1635,952） | `49`、`50` |
| 8 | `角色加入` 弹窗（列出 凯留/凯留(夏日)/凯留(插班生) 等，關閉 958,868）→ `AREA 1` 过场 → 地图 | `52`、`54` |

### 3.2 难度倍率（从难度面板读取；随版本可能微调）

| 难度 | 分数倍率 | 难度 | 分数倍率 |
| --- | --- | --- | --- |
| 1 | ×1.0 | 6 | ×2.2 |
| 2 | ×1.2 | 7 | ×2.4 |
| 3 | ×1.4 | 8 | ×2.6 |
| 4 | ×1.7 | 9 | ×2.8 |
| 5 | ×2.0 | 10 | ×3.0（**本账号锁定**） |

### 3.3 局内地图（实测结构）

- 顶部：`區域 N/5`、寶箱计数（例如 `寶箱 0`，**点击无反应，只是展示**，结算时才开箱）、始源盧幣数。
- 节点类型（截图所见）：
  - `NORMAL` / `EXTREME` / `BOSS`（普通、极限、首领战斗格）
  - 粉色格 = `連結印記` 格子（获得随机印记×3）
  - 蓝色立方 = `迷宮遺物` 格子（遺物三选一：如 `聖滅術大地禮服 2★【強化+2】` / `薔薇飾帽消除 2★【虛弱+2】` / `加速玉飾 1★【加速+1】`，显示 `目前：N` 与效果文本，卡片底部 `選擇`）
  - 金色 = `EVENT` 格（如 `公會管理協會`：二选一 `想讓掩護者成為夥伴！→ 掩護者職階的隨機印記×2 + 始源盧幣×200` / `想讓治療者成為夥伴！→ 治療者職階的隨機印記×2 + 始源盧幣×200`）
- 地图节点位置可能因动画/弹窗**错位**（例：立方体节点实际在 (955,545) 而不是预览坐标），所以点击前必须截图确认当前实际坐标；异步弹窗（`取得道具`，關閉 958,950）会吃掉点击。
- 战斗预览页：敌人等级与数量（如 `Lv.410 ×3`）、`屬性獎勵有效`、按钮 `獎勵 / 地圖 / 跳過 / 進行挑戰（1680,910）`。
- 编组页：最多 5 人可选（`編組隊伍`），底部显示 `總戰力`（例 412180 / 547039），按钮 `EX裝備 / 取消 / 戰鬥開始（1700,908）`。
- 战斗结算：`WIN!` → `下一步（1665,980）` → `獲得道具`（卢币 + 宝箱）→ `下一步` → `角色加入獎勵!`（三选一，右上 `還有1次`，`選擇` 405/770/1500,887）→ `角色加入` 弹窗 → `關閉`（958,868）。
- 推进到下一区域时有黑屏过场（`區域 2/5`）。

### 3.4 两种结束方式（**关键差异**）

| 按钮（右下） | 确认框文案 | 票数显示 | 结论 |
| --- | --- | --- | --- |
| `返回（有獎勵）`（1725,970） | 「將結束目前挑戰，帶回已獲得的獎勵。確定嗎？」 | **无**箭头、**无**退票红字 | **禁止确认**（烧票，有奖励但测试不需要） |
| `撤退（無獎勵）`（1360,970） | 「將不獲得獎勵並結束。」 | `迷宮通行證 91 ▶ 92` + 红字「❗將會退還迷宮通行證。」 | **唯一允许**：`取消 740,738 / OK 1185,738` |

- 本轮实测：`110_retreat_dialog.png` 显示 `91 ▶ 92`（退票 +1）；确认后回到大厅仍 `92/99`，累計分未变化。
- 局内設定（MENU → 設定）可把「角色加入動畫」设为 `不播放`（README 同样建议），已在本账号设置。

### 3.5 难度 6 单局延长实测：区域 3→5、商店、FAILED 与第二次退票验证（2026-12-26）

> 证据目录 `docs/captures/2026-12-26/`（282 张，`00_`–`279_`，1920×1080，`emulator-5554`，美食殿堂 D6，通行證 92 ▶ 91 进局 → 撤退退票回 92/99）。一局走完 **区域 1→5**：区域 1–2 见 `00_`–`96_`，区域 3（含 BOSS）`97_`–`175_`，区域 4（印记×2、NORMAL×2、EVENT、EXTREME 失败后跳過、商店）`176_`–`223_`，区域 5（印记/遗物×2、NORMAL×2、角色加入×3、商店、BOSS 预览）`224_`–`277_`，撤退 `278_`、`279_`。

- **区域结构（D6 共 5 区域）**：顶部 `區域 N/5` + 5 段进度条：`✓` = 已通过，红角图标 = 该区域有 BOSS 格，橙色箭头 = 当前所在段。`202_area4_map5.png`（區域 4/5：✓ ✓ BOSS ● BOSS）、`223_area4_map_after_shop2.png` / `249_area5_map5.png`（區域 5/5：✓ ✓ BOSS ✓ BOSS，箭头在第 5 段）。即 **区域 3、区域 5 各有一个 BOSS 格，区域 4 没有 BOSS**；区域 5 的 BOSS 即终局（`狂怒綠龍`）。
- **节点类型补充**：`SHOP`（商店格）、`BOSS`（巨龙立绘节点，寶箱×3）。`263_area5_map9.png` 里 BOSS 带锁头、只有 `SHOP` 发光；打完商店出来才解锁发光（`274_area5_map_after_shop.png`）。`確認移動目的地` 弹窗按格类型换文案：`將移動到戰鬥格子（NORMAL）。` / `將移動到迷宮遺物格子。` / `將移動到商店格子。` / `將移動到Boss戰鬥格子。`（均 `取消 740,738 / OK 1185,738`）。
- **战斗预览页的 `地圖`（1070,910）可无成本退出**：BOSS 预览点 `地圖` 后回到地图，棋子已站到 BOSS 格但战斗未触发（`277_area5_back_to_map.png`），可再点该格重开预览或直接 `撤退（無獎勵）`；`跳過`（1335,910）只在已通关难度/已清格可用，未清时置灰（`276` 中 `跳過` 为灰）。
- **跳过确认**：`跳過` → `確認跳過`「將不獲得分數及戰鬥獎勵並跳過此戰鬥。確定嗎？」（红字强调前半句）→ `取消 740,738 / OK 1185,738`（`207_area4_extreme_retry.png`、`208_area4_skip_confirm.png`）。
- **FAILED 画面（`206_area4_extreme_end.png`）**：上方 `FAILED` + 右上 `傷害報告`；中部提示「蒐集始源碎片進行始源強化吧！/ 解放節點可獲得對攻略迷宮有利的效果！」（内嵌教学图，日服界面残留 `アルク…` 10,000）；底部三键（y 937..1026）：**`結束` x 760..1061（中心 911,982）/ `跳過` x 1114..1415（中心 1264.5,982）/ `再次挑戰` x 1466..1771（中心 1618.5,982）**。`再次挑戰` → 直接回到同一格的战斗预览（`207`：EXTREME，5×Lv.440，奖励 虛幣/券/遺物/寶箱×2），不额外扣步数；预览再点 `跳過` 才能离开该格。
  - 战力对照：本局 5 人编组 總戰力 680,753（Lv.398–403，`240_area5_normal2_team.png`）；区域 5 NORMAL 5×Lv.450 可胜，区域 4 EXTREME 5×Lv.440 会败 → **D6 下 EXTREME 不宜自动挑战**。
- **战斗结算**：`WIN!` → `下一步`（1665,980）→ `獲得道具` 弹窗（如 `始源盧幣×660`、`×720` + 寶箱图标）→ `下一步`（1665,980）→ `角色加入獎勵!` 三选一 → `角色加入` → `關閉`（960,868）。
- **迷宮遺物格三选一（本次抽到两组）**：

| 名称 | 星级/标签 | 效果文本 | 截图 |
| --- | --- | --- | --- |
| 暗劍劇毒 | 1★【虛弱+1】（目前：0） | 對敵方全體施加中毒（每秒【弱化】數×500傷害）（目前0個） | `235_area5_relic_page.png` |
| 炎王絕劍 | 2★【強化+2】（目前：1） | 物理/魔法攻擊力＋40% | `235`、`236`（取得道具 炎王絕劍×1） |
| 魔杖梅吉那耶 | 1★【虛弱+1】（目前：0） | 對敵方全體施加詛咒（每秒【弱化】數×500傷害）（目前0個） | `235` |
| 豐命輪 | 1★【守備+1】（目前：10） | HP＋10% | `251_area5_relic2_page.png` |
| 永天鏡之王笏 | 3★【加速+3】（目前：1） | TP消耗減輕＋6 | `251`、`252`（取得道具 永天鏡之王笏×1） |
| 劈裂拳套 | 1★【會心+1】（目前：5） | 普通攻擊強化＋30 | `251` |

- **`角色加入獎勵!` 三选一（`還有1次`，`選擇` 405/960/1500,887）本次抽到的候选**：`貪吃佩可（阿斯特賴亞）`5★ / `智`6★ / `剎鬼`5★（`230_current.png`）；`胡桃（舞台）`5★ / `克蘿茜`5★ / `優衣（公主）`5★（`246_area5_after_normal2.png`）；`妮諾`6★ / `可可蘿（公主）`5★ / `靜流`6★（`260_area5_map7.png`）。
- **EVENT 格（区域 4，`192_area4_event_page.png`）**：`出現事件!`，事件标题「能聽見箱子裡有聲音傳來……」，二选一：左「弟弟，這邊這邊♪」→ `始源盧幣×2000`；右「哥哥，這邊喔♪」→ `★1～3迷宮遺物×1`；`選擇`（670,890 / 1245,890）→ 剧情过场（右上 `跳過` 1750,85，`193_area4_event_result.png`）→ 回地图（`194_area4_event_reward.png`）。本次选右。
- **商店（`商店` 弹窗，副标题 `可以用始源盧幣購買道具。`）**：2 行 ×3 商品，底部 `地圖 / 角色 / 迷宮遺物 / 以300更新（300 卢币刷新）/ 持有的始源盧幣 / 關閉（1630,950）`。
  - 区域 4 商店（`217_area4_shop_page.png`，持有的始源盧幣 6,080）：`元素激流寶珠`5★ 屬性獎勵＋100%（系列：無系列）2,850；`霜影虛裝深淵大帝`5★【虛弱+5】（目前：0）敵方物理/魔法造成的傷害－25%、敵方受到的物理/魔法傷害＋25%，7,499；`風神的護風恩寵`5★【加速+5】（目前：1）TP上升＋100，7,499；`天戴冠的頂點之劍`5★【強化+5】（目前：1）戰鬥開始時展開提升物理/魔法攻擊力的領域（目前數值＋50%）；`天堂拳套`5★【會心+5】（目前：5）普通攻擊強化＋500、HP吸收＋50；`天命授環·伊邪那`5★【守備+5】（目前：10）HP＋100%。
  - 区域 5 商店（`265_area5_shop_page.png`、`266_area5_shop_scrolled.png`，持有的始源盧幣 5,045）：`破防帽消解`1★【虛弱+1】（目前：0）敵人的物理/魔法攻擊力－10%，1,350；`回生杖`1★【守備+1】（目前：10）恢復強化＋10，1,350；`進化耳環`2★【強化+2】（目前：3）增益強化＋60，2,100；`治療者職階的自選印記` 2,100「可從治療者職階的角色中選擇1位成為夥伴。」；`攻擊者職階的隨機印記` 900「可從攻擊者職階的角色中隨機獲得1位夥伴。」；`破防者職階的隨機印記` 900。
  - **购买流程**：点 `購買` → `購買確認`「確定要消耗始源盧幣×N來購買以下的道具嗎？」（含 `效果詳情` / `系列效果`，`持有的始源盧幣 a → b`）→ OK（1180,865）→ `購買完成`「已消耗始源盧幣×N購買了<道具>。」（`始源盧幣 a → b`）→ OK（960,740）；买印记类后弹 `選擇角色`（0/1 → 1/1，如治疗者职阶里选 `可可蘿`）→ `進行邀請`（1630,950）→ `角色加入`「可可蘿成為了你的夥伴。」→ `關閉`（960,868），回到商店该商品盖 `SOLD OUT`（`267`–`272`）。
  - **关店**：`關閉` → `商店確認`「將會退出商店。確定要這麼做嗎？ ❗一旦退出後將無法再次進入。」→ OK（1180,740）（`273_area5_shop_exit.png`），退出后 `區域` 计数直接推进（区域 4 商店退出后即 `區域 5/5`，`223`）。
- **终局 BOSS 预览（未开打）**：`275_area5_boss_confirm.png`（`將移動到Boss戰鬥格子。確定嗎？`）→ `276_area5_boss_preview.png`：`Boss戰鬥格子`，`狂怒綠龍 Lv.570`，`弱點` 图标为空白占位、`詳細` 按钮（1330,640），HP `450000000/450000000`（九位数，截图原样），奖励 寶箱×3；按钮 `地圖`（1070,910）/ `跳過`（灰）/ `進行挑戰`（1680,910）。**未点 `進行挑戰`**：通关会消耗通行证且无法退票，故停在预览后退回地图。
- **第二次退票验证（成功）**：地图右下 `撤退（無獎勵）`（1361,973）→ `結束確認`「將不獲得獎勵並結束。確定嗎？」+ `迷宮通行證 91 ▶ 92` + 红字「❗將會退還迷宮通行證。」（`278_retreat_dialog.png`）→ OK（1180,740）→ 大厅 `持有的通行證 92/99`（`279_lobby_after_retreat.png`，累計 10,919,690）。
- **异常与恢复**：区域 3 BOSS 预览后曾整局重启回标题（`153`–`155`），重新登录后**局内进度仍在区域 3**（`156_current.png`），但地图滚动位置不同 → BOSS 节点坐标从默认 (960,560) 移到 (1500,600)（`157_area3_boss_confirm2.png`）。**点击地图节点前必须截图确认实际坐标**。
- **出发确认框（美食殿堂 D6）**：`03_depart_confirm.png`「公會選擇確認 / 將消耗1張迷宮通行證，與【美食殿堂】一起出發。確定要進行嗎？/ 難度 6 / 持有的迷宮通行證 92 ▶ 91」；`開始時可獲得的迷宮遺物` 两张 3★：`公主之力`（HP＋15%、物理/魔法造成的傷害＋15%【守備+1】）与 `公主附魔`（物理/魔法攻擊力提升（加入角色人數×4%，最大10%）【強化+1】）。
- **EX 装备（編組頁）**：編組頁右下 `EX裝備`（1228,910）→ `設定EX裝備` 页「可變更隊伍角色的EX裝備。」4 列人物×3 槽（武器/防具/配件，EX 饰品带 `EX` 角标；玩家本人列显示「❗不可變更」），底部 `取消`（300,955）/ `自動裝備`（1180,955）/ `確定裝備`（1620,955）；`自動裝備` → `設定自動EX裝備`「指定條件並自動裝備EX裝備。」優先能力：全部/武器/防具/配件 各自 `稀有度`，勾选 `選擇其他角色裝備中的EX裝備`，`取消`（740,955）/ `OK`（1180,955）→ 装备完成回編組（`15_ex_equip.png`–`18_team_after_ex.png`）。
- **未完成**：区域 5 BOSS 未打 → **`通關結算` 画面仍未取得**（需再用 1 张票并在允许烧票的前提下补拍）。

---

## 4. 14 个公会的「出發獎勵」（实测）

> 每个公会的截图：`docs/captures/2026-12-25/gNN_<tag>_a1..a3.png`（出發獎勵，滚动 3 页）与 `..._b1..b3.png`（可以取得的獎勵）。
> 公会列表横向滚动，各停靠点的公会图标中心 x 坐标（y=607）：stop1 `480/1020/1558`；stop2 `360/900/1445`；stop3 `180/720/1265`；stop4 `30/570/1110/1655`；stop5 `1825`（滑动 1700,560→200,560，每次移约 3 张卡）。
> 注：公会详情弹窗背后是半透明的公会卡片列表，所以截图里会混入背景文字（如 `美食殿堂/小小甜心/昌王/騎士團/重国王/流星群/月光學院`），OCR 时会误检，匹配时要排除。

| # | 公会（繁体） | 出发奖励 1 | 出发奖励 2（Buff/遗物） | 出发奖励 3 | 截图 tag |
| --- | --- | --- | --- | --- | --- |
| 1 | 美食殿堂 | 【美食殿堂】的自選印記 | 公主之力 | 始源盧幣×1000 | `g01b_meishi`（旧 `g01_03_s1`） |
| 2 | 破曉之星 | 【破曉之星】的自選印記 | 星素爆發 | 始源盧幣×1000 | `g02_poXiao` |
| 3 | 咲戀育幼院 | 【咲戀育幼院】的自選印記 | 咲戀育幼院戰鬥狀態 | 始源盧幣×1000 | `g03_xiaolian` |
| 4 | 王宮騎士團 | 【王宮騎士團】的自選印記 | 信仰騎士 | 始源盧幣×1000 | `g04_wanggong` |
| 5 | 拉比林斯 | 【拉比林斯】的自選印記 | 拉比林斯專家 | 始源盧幣×1000 | `g05_labyrinth` |
| 6 | 慈樂之音 | 【慈樂之音】的自選印記 | 輝煌的慈樂之音 | 始源盧幣×1000 | `g06_cile` |
| 7 | 惡魔偽王國軍 | 【惡魔偽王國軍】的自選印記 | 殘虐之夜 | 始源盧幣×1000 | `g07_akuma` |
| 8 | 伊麗莎白牧場 | 【伊麗莎白牧場】的自選印記 | 伊麗莎白守護者 | 始源盧幣×1000 | `g08_elizabeth` |
| 9 | 墨丘利財團 | 【墨丘利財團】的自選印記 | 高貴紫藤 | 始源盧幣×1000 | `g09_mercury` |
| 10 | 暮光流星群 | 【暮光流星群】的自選印記 | 兵法二海一流 | 始源盧幣×1000 | `g10_twilight` |
| 11 | 小小甜心 | 【小小甜心】的自選印記 | 羈絆蝴蝶結 | 始源盧幣×1000 | `g11_xiaotianxin` |
| 12 | 哞哞自衛隊 | 【哞哞自衛隊】的自選印記 | 琉球犬甲歌 | 始源盧幣×1000 | `g12_huahua` |
| 13 | 森林守衛 | 【森林守衛】的自選印記 | 森林和諧 | 始源盧幣×1000 | `g13_senlin` |
| 14 | 月光學院 | 【月光學院】的自選印記 | 致命魅惑 | 始源盧幣×1000 | `g14_yueguang` |

### 4.1 「可以取得的獎勵」（`*_b1..b3.png` 逐张转录）

> 页面文案固定为「寶箱將從以下獎勵進行抽選。」，列表共 6 项：5 个属性的 `黎明{屬性}{型}始源{系列}`（火 / 水 / 風 / 光 / 闇）+ `EX裝備鍊成Pt`。
> OCR 原文见 `docs/tw-ocr-guild-rewards.txt`（42 张 b 图）。每个公会只有「型 + 系列」不同，其余结构完全一致。

| # | 公会（繁体） | 可以取得的獎勵（6 项） | 截图 tag |
| --- | --- | --- | --- |
| 1 | 美食殿堂 | 黎明火/水/風/光/闇輪始源讚歌 + EX裝備鍊成Pt | `g01b_meishi_b1..b3` |
| 2 | 破曉之星 | 黎明火/水/風/光/闇環始源主宰 + EX裝備鍊成Pt | `g02_poXiao_b1..b3` |
| 3 | 咲戀育幼院 | 黎明火/水/風/光/闇裝始源尊爵 + EX裝備鍊成Pt | `g03_xiaolian_b1..b3` |
| 4 | 王宮騎士團 | 黎明火/水/風/光/闇玉始源珍寶 + EX裝備鍊成Pt | `g04_wanggong_b1..b3` |
| 5 | 拉比林斯 | 黎明火/水/風/光/闇飾始源榮耀 + EX裝備鍊成Pt | `g05_labyrinth_b1..b3` |
| 6 | 慈樂之音 | 黎明火/水/風/光/闇輪始源戒律 + EX裝備鍊成Pt | `g06_cile_b1..b3` |
| 7 | 惡魔偽王國軍 | 黎明火/水/風/光/闇環始源崇高 + EX裝備鍊成Pt | `g07_akuma_b1..b3` |
| 8 | 伊麗莎白牧場 | 黎明火/水/風/光/闇裝始源剛毅 + EX裝備鍊成Pt | `g08_elizabeth_b1..b3` |
| 9 | 墨丘利財團 | 黎明火/水/風/光/闇玉始源之初 + EX裝備鍊成Pt | `g09_mercury_b1..b3` |
| 10 | 暮光流星群 | 黎明火/水/風/光/闇飾始源包容 + EX裝備鍊成Pt | `g10_twilight_b1..b3` |
| 11 | 小小甜心 | 黎明火/水/風/光/闇衣始源輝光 + EX裝備鍊成Pt | `g11_xiaotianxin_b1..b3` |
| 12 | 哞哞自衛隊 | 黎明火/水/風/光/闇鎧始源決意 + EX裝備鍊成Pt | `g12_huahua_b1..b3` |
| 13 | 森林守衛 | 黎明火/水/風/光/闇絹始源鍾愛 + EX裝備鍊成Pt | `g13_senlin_b1..b3` |
| 14 | 月光學院 | 黎明火/水/風/光/闇玄始源典雅 + EX裝備鍊成Pt | `g14_yueguang_b1..b3` |

---

## 5. 繁体 OCR 抽样（可复现）

- 抽样 A（RapidOCR 默认管线）：`tools/ocr_sample.py`（Python 3.12 + `rapidocr` 3.10.1 + `onnxruntime` 1.32，默认 `PP-OCRv6_det_small/PP-OCRv6_rec_small`）。
- 抽样 B（vendor 自带管线）：`tools/ocr_vendor.py`（`vendor/LimingjieDesktop/desktop/ocr/.../ocr/` 的 `ch_PP-OCRv5_det_mobile.onnx` + `ch_PP-OCRv5_rec_mobile_ctc.onnx` + `ppocrv5_dict.txt`，推理直接用 onnxruntime，预处理/后处理逐项对齐 vendor 的 `OcrPipeline.kt` / `OnnxBackend.kt`；`selftest` 对 `self-test.png` 输出 `攻击型职能的随机印记` 1.00，与 `self-test.txt` 一致）。
- 用法：`python tools/ocr_sample.py [截图名…] [--out=输出文件]` / `python tools/ocr_vendor.py [截图名…] [--out=输出文件]`，输出 `文本\t置信度`。
- 本次结果：`docs/tw-ocr-sample.txt`（抽样 A，6 张关键界面）、`docs/tw-ocr-guilds.txt`（抽样 A，14 张公会详情 a1）、`docs/tw-ocr-guild-rewards.txt`（抽样 A，42 张公会 b 图）、`docs/tw-ocr-v5.txt`（抽样 B，10 张：6 张关键界面 + 4 张公会详情）。

### 5.1 抽样结论

| 类型 | 表现 | 例子 |
| --- | --- | --- |
| 繁体正文/说明 | **好**（≥0.94） | 難易度 1.00、請選擇要同行的公會 1.00、將不獲得獎勵並結束 1.00、可以取得的獎勵 1.00、靈/寶/活動/任務/獎勵 等均正确 |
| 繁体按钮/标签 | **好** | 關閉 1.00、取消 1.00、選擇 1.00、前往、變更難易度 1.00 |
| 美术字 Logo / 小字号 | 中 | `黎明界迷宮` 标题 logo 0.54（99 事件页）；`難度` 小字 0.76–0.87；`T`/`Z` 杂检 |
| 专有名词（公会名/货币/遗物） | **有错，需词表纠错** | 咲戀→唉戀；哞哞自衛隊→咋眸自衛隊；聖滅→聖減；虛弱→虚弱；減少/聖滅型生僻字易混；`選擇` 偶被读成 `退择`（注：`始源盧幣` 实为台服原文，不是误读） |
| 背景穿透 | 会误检弹窗后面的列表文字 | 公会详情 b/a 截图混入 `美食殿堂/小小甜心/昌王/騎士團/重国王/流星群/月光學院` |

### 5.2 对迁移的含义

- `vendor/LimingjieDesktop/desktop/ocr/src/main/resources/ocr/` 里只有 `ch_PP-OCRv5_det_mobile.onnx` + `ch_PP-OCRv5_rec_mobile_ctc.onnx`（中文/简体词表）。抽样证明「通用中文 PP-OCR」读繁体正文没问题，**卡点在词表与专名**：
  1. 需把识别词表替换为含繁体/日文汉字的 PP-OCRv5 词典（或自训），并保留原有简体键做别名归一；
  2. 建立「台服术语/公会名/遗物名/货币名」规范词表 + 模糊匹配（编辑距离/别名），把 `唉戀育幼院→咲戀育幼院`、`咋眸自衛隊→哞哞自衛隊`、`聖減→聖滅`、`虚→虛` 等纠正；
  3. 小字（难度数字、角落标签）需裁剪放大 ROI 再 OCR；弹窗检测优先于全屏文本（遮罩/背景过滤）。

### 5.3 抽样 B：vendor 自带 ch_PP-OCRv5 复测与对比（`docs/tw-ocr-v5.txt`）

| 项目 | 抽样 A（RapidOCR 默认 PP-OCRv6 small） | 抽样 B（vendor ch_PP-OCRv5 + ppocrv5_dict 18383 字） |
| --- | --- | --- |
| 历史/简体自检 | — | `self-test.png` → `攻击型职能的随机印记` 1.00（与 `self-test.txt` 一致） |
| 繁体正文 | 好：「將不獲得獎勵並結束。」1.00、「請選擇要同行的公會」1.00、「可以取得的獎勵」1.00 | 好：「將不獲得獎勵並結束。」1.00、「請選擇要同行的公會」1.00、「寶箱將從以下獎勵進行抽選」1.00 |
| 输出粒度 | 每框一行，坐标和原文分离 | 按行合并多列（如「出發獎勵 可以取得的獎勵」一行），置信度取行内最小 |
| 值得的胜出 | 「魔法防禦力」「變更難易度」「選擇」正确 | 「虛弱+2」正确（A 读成「虚弱+2」）；「還有1次」「黎明光玉始源珍寶」正确 |
| 共同错误 | 咲戀→唉戀；聖滅→聖減；選擇→退择/退擇；嘩嘩自衛隊→咋眸自衛隊；黎明界迷宮小 logo 不读 | 咲戀→唉戀；始源盧幣；聖滅→聖減；選擇→道择/遗择；嘩嘩自衛隊→哞哞自衛隊；「變更難易度」→「愛更難易度」；「魔法防禦力」→「魔法防力」；頂部 logo →「聚明界速室/愛更難易度」 |
| 漏检 | 置信度 <0.5（text_score）的框丢弃；小艺术字/小字易漏 | 置信度 <0.5 直接丢弃（与 vendor 一致）；「迷宮通行證 91 ▶ 92」的 ▶ 不输出 |
| 对迁移的启示 | v6 小模型跑得快、框粒度细，适合做多框解析 + 词表纠错 | 与基线项目现有 Kotlin 管线同源，但**同样不能直接读对台服专名**；两条路都必须补繁中词表/别名纠错 |

结论：**两条 OCR 路线对繁体正文都能用，对专名都不能直接用**。无论选哪条，迁移时都要做：专名规范词表（公会 14 个 / 货币 / 遗物系列 / 属性）+ 编辑距离或正则纠错；对关键判定（如撤退框的「將不獲得獎勵」「將會退還迷宮通行證」）用整句模糊匹配而不是精确串比对。

---

## 6. 迁移到台服的技术方案（基线：LimingjieDesktop）

- 模块：`:app`（Compose UI/总控）、`:core`（业务/事件内核/Room/资源）、`:device`（ADB/MaaTouch/截图）、`:ocr`（PP-OCR ONNX 异步识别）、`:platform`。
- 已具备的契合点：
  - 支持 **1920×1080** 横屏（与本次实测一致）；
  - MuMu 端口自动发现 + MaaTouch 触控 + 关闭「角色加入动画」即可跳过加入演出（本轮已设「不播放」）；
  - 离线回放/OCR 评估框架（`-PincludeOcrEval`）可直接拿本轮 200+ 张台服截图当样本集。
- 需要改动的点：
  1. **OCR 字典/词表**：见 §5.2；
  2. **公会列表**：台服为 **14 个**（详见 §4 坐标与 tag），不是国服的 5 个/日服当前数量；横向滚动与图标定位需按本表适配；
  3. **难度**：台服可选 1–10，倍率表见 §3.2；D10 在本账号锁定，需处理「未解锁」灰态；
  4. **结束流程**：只允许 `撤退（無獎勵）`，用 OCR 校验确认框是否含 `將不獲得獎勵` + `將會退還迷宮通行證` 与票数箭头，未匹配一律 `取消`；
  5. **数据资源**：把国服/日服的遗物、事件、角色数据按台服繁中名映射（`LandosolRoster` 名字 + 台服截图 OCR 校正）；
  6. 其余界面（地图节点/事件/遗物/编组/结算）与基线逻辑结构一致，属坐标与文字替换级适配。

### 6.1 正式工作副本与构建验证（P1-a 前置，2026-12-25）

- **工程位置**：`assistant/` = 上游仓库根（`assistant/desktop/` 才是 Gradle 根，含 `gradlew.bat`、`settings.gradle.kts`、`:app :core :device :ocr :platform`），由 `vendor/LimingjieDesktop`（commit `b62699d`）复制而来并去掉 `.git`；上游只读副本保留在 `vendor/`（被 gitignore），需要比对/更新时用。
- **适配落点**（已核对源码）：
  - 资源包：`core/src/main/resources/assets/resource-packs/cn-bilibili/` → 需新增 `tw-sonet/`（内含 `vision/` 模板、`vision.json`、`icons.json` + `icons/`、`characters.landosolroster.json`、`labyrinth-workbook.json`、`relics.laby-workbook.json`、`labyrinth-role-decision.json`、`labyrinth-event-ocr.json`、`manifest.json` 等）；
  - 硬编码 `resource-packs/cn-bilibili` 的 Kotlin 点：`LabyrinthNodeTemplateLoader`、`DesktopLabyrinthEntryFrameProcessor`、`LabyrinthBattleTeamTemplateLoader`、`LabyrinthCharacterTemplateLoader`、`LabyrinthEventChoiceResolver`、`LabyrinthRelicTemplateLoader`、`LabyrinthRoleRatingCatalog`、`LabyrinthRoleDecisionDataLoader`、`DesktopAppGraph`（`icons.json`）；
  - 服务器枚举：`core/src/main/kotlin/com/landosol/toolbox/protocol/bilibili/GameServer.kt` 现只有 `CN_BILIBILI("cn-bilibili", …, "com.bilibili.priconne", …)`；**终结论：不改它，改用 `ResourcePacks`，理由见 §6.2**。
- **Gradle 验证**：Gradle 8.12.1（wrapper 指定，sha256 `8d97a979…46c94`）从华为云镜像 `mirrors.huaweicloud.com/gradle/gradle-8.12.1-bin.zip` 下载，sha256 与官方一致后放入 `~/.gradle/wrapper/dists/gradle-8.12.1-bin/<hash>/`；`~/.gradle/gradle.properties` 写入 `systemProp.http(s).proxyHost/Port=127.0.0.1:8080`（本地 HTTP 代理端口，按需自备）。
  - 命令：`cd assistant\desktop; .\gradlew.bat check --console=plain`（`JAVA_HOME=C:\path\to\jdk-21`）。
  - 结果：**BUILD SUCCESSFUL in 7m 4s**，36 tasks（`:platform :ocr :device :core :app` 的编译+单测全过）；首次因代理 TLS 抖动报 `okio-jvm-3.6.0.jar (bad_record_mac) Tag mismatch`，重跑即过。
- **下一步（P1-a 编码）**：已完成（见下）。

### 6.2 P1-a 编码完成（2026-12-25）

- **资源包入口**：新增 `core/src/main/kotlin/com/landosol/toolbox/gamedata/ResourcePacks.kt`：
  - `CN_BILIBILI = "cn-bilibili"`、`TW_SONET = "tw-sonet"`、`DEFAULT_ID = CN_BILIBILI`；
  - `@Volatile var activeId`（默认 `cn-bilibili`，行为与改造前一致）；
  - `root(packId = activeId)` → `resource-packs/<packId>`；`asset(relative, packId = activeId)` → `resource-packs/<packId>/<relative>`（去前导 `/`，空值 `require` 失败）。
- **不动 `GameServer` 的原因**：`protocol/bilibili/GameServer.kt` 是**国服账号登录/渠道服枚举**（`CN_BILIBILI` 等 10 项，`storageId/displayName/packageName/isChannelServer`），main 代码 63 处引用且含 `when(server)` 穷尽分支（如 `ChannelLoginPrompts.forServer`）；台服不走 B 服登录（引继码不管），把它当资源包选择器会误导并牵连一堆穷尽分支。改为 `ResourcePacks` 专管资源包切换。
- **硬编码改造**（10 个文件，`const val` → `val ... get()`，map 改 getter 以便运行时切换包）：`LabyrinthNodeTemplateLoader`、`DesktopLabyrinthEntryFrameProcessor`（`LabyrinthEntryTemplateLoader` / `LabyrinthShopTemplateLoader` / `LabyrinthLinkChoiceTemplateLoader`）、`LabyrinthBattleTeamTemplateLoader`、`LabyrinthCharacterTemplateLoader`、`LabyrinthEventChoiceResolver`（`LabyrinthEventRecognitionDataLoader`）、`LabyrinthRelicTemplateLoader`、`LabyrinthRoleDecisionDataLoader`、`LabyrinthRoleRatingCatalog`、`DesktopAppGraph`（`icons.json`）。
- **`tw-sonet` 启动副本**：`core/src/main/resources/assets/resource-packs/tw-sonet/` 由 `cn-bilibili` 整包复制（37.5 MB / 1074 文件）；`manifest.json` 仅改 `packId=tw-sonet`、`version=…-tw-sonet-bootstrap`、`note` 前缀；文件清单与磁盘文件与 `cn-bilibili` 一致。
- **单测**：`core/src/test/kotlin/com/landosol/toolbox/gamedata/ResourcePacksTest.kt`（默认值/显式 packId/空值拒绝/`ResourcePackLoader` 成功加载 `tw-sonet`/两份包清单与磁盘文件一致）。测试并行安全：不修改全局 `activeId`。
- **验证**：`cd assistant\desktop; .\gradlew.bat check --console=plain` → **BUILD SUCCESSFUL**（36 tasks），`:core` 239 个测试类 / 2309 tests，0 failed，35 skipped（含新增 `ResourcePacksTest` 6 条）。
- **下一步**：P1-b 视觉模板（用本轮 200+ 张台服截图裁 `tw-sonet/vision/`）。

### 6.3 P1-b 台服入口四页模板与入口动作（2026-12-25）

- **模板清单**：`tw-sonet/vision/tw_entry/` 共 16 枚（`vision.json` assets 146 条、`manifest.json` files 1039 条）：
  - 公会选择页：`tw_guild_guide` (776,150,420,54)、`tw_guild_difficulty_switch` (1618,116,134,38)、`tw_guild_difficulty_six`/`nine` (1676,64,28,36)、`tw_guild_gourmet_name` (196,675,188,54)、`tw_guild_select_button` (150,772,274,142)；
  - 难度面板：`tw_difficulty_title` (840,58,244,54)、`tw_difficulty_cancel` (544,911,398,96)；
  - 出发确认框：`tw_depart_title` (836,58,262,54)、`tw_depart_cancel` (307,901,408,96)、`tw_depart_difficulty_six`/`nine` (811,939,25,28)、`tw_depart_go` (1199,902,422,98)；
  - 出发奖励弹窗：`tw_depart_reward_title` (872,62,176,44)。
  - 裁剪框由 `tools/crop_tw_templates.py` 的 `NEW_TEMPLATES`/`NEW_CROPS` 定义，与 `LabyrinthEntryFrameProcessor.DEFINITIONS` 的 `standard(id,x,y,w,h)` 及 `DesktopLabyrinthEntryFrameProcessor.OPTIONAL_TEMPLATE_PATHS` 一一对应；全部为 optional 模板，`cn-bilibili` 包不受影响。
- **6/9 数字分辨**：数字 ROI 内盾牌底图相同，6 模板在难度 9 截图上梯度相关底噪约 0.828（公会页）/0.862（出发框），单看 6 分数无法区分。新增两枚 NINE 对照模板（同 ROI，分别裁自 03/23），planner 判难度 6 的条件为 `six >= 0.90 && six - nine >= 0.08`。
- **新页面状态**（`LabyrinthEntryPageState`）：
  - `TW_GUILD_SELECTION` = min(guild_guide, guild_difficulty_switch)；
  - `TW_DIFFICULTY_SELECTION` = min(difficulty_title, difficulty_cancel)；
  - `TW_DEPART_CONFIRMATION` = min(depart_title, depart_cancel, depart_go)；
  - `TW_DEPART_REWARD` = min(depart_reward_title, item_reward_close)（「出發獎勵」与「取得道具」共用关闭按钮，靠 176×44 的标题区分，105 道具弹窗上 TW_DEPART_REWARD 仅 0.342）。
  - 四态均登记进 `PageStabilityPolicy.PAGE_IDENTITY` 的 2 帧分支；`PageStabilityPolicy` 的穷尽 `when` 保证新增状态不会漏登记。
- **入口动作**（`LabyrinthEntryActionPlanner`）：新增 `SELECT_TW_GUILD`、`SCROLL_TW_GUILD_TO_START`、`CONFIRM_TW_DEPART`、`CLOSE_TW_DEPART_REWARD`：
  - 公会选择页：难度 6 未确认 → `Wait` 提示人工点「變更難易度」，不盲点；难度 6 确认且「美食殿堂」名称与「進行選擇」按钮双锚点 ≥0.70 → 点选择按钮锚点中心（兜底 287,843）；否则横向滑回开头（280,560→1680,560，360 ms）最多 4 次，用尽后 `Wait` 提示人工；切回该状态时计数归零。
  - 难度面板：永远 `Wait`，由人工选 6 并点「變更」，程序不改难度、不自动确认 9/10。
  - 出发确认框：难度 6 未确认或「出發」锚点 <0.75 → `Wait`；确认后点「出發」锚点中心（兜底 1410,951）；「返回（有獎勵）」不在 planner 的任何锚点/兜底坐标中。
  - 出发奖励弹窗：点 `ITEM_REWARD_CLOSE` 锚点中心（兜底 960,965）；会话层 `dispatchAction` 对上述新 ActionKind 无额外副作用，`Wait` 仅更新提示。
- **探针实测**（`TwTemplateProbeTest`，49 帧，`core/build/tw-probe-tw-sonet.txt`）：
  - 03/04-09（D9 公会页）→ `TW_GUILD_SELECTION` 1.000（six=0.828, nine=1.000）；45/120-127（D6 公会页）→ 1.000（six=1.000, nine=0.828）；122-125 节 2-5 的 gourmet/select 均 <0.35，126 滑回左侧后 0.874/0.868；
  - 10/11-18 与 41-44（难度面板）→ `TW_DIFFICULTY_SELECTION` 1.000（该面板上 gourmet/select 仅 0.674/0.676）；
  - 23（D9 出发框）→ `TW_DEPART_CONFIRMATION` 1.000（six=0.862, nine=1.000）；46（D6）→ 1.000（six=1.000, nine=0.862）；
  - 25（出發獎勵）→ `TW_DEPART_REWARD` 1.000（次高 NODE_MAP_VIEW 0.834，margin 0.166）；105（取得道具）仍 `ITEM_REWARD` 1.000（TW_DEPART_REWARD=0.342）；
  - 34 撤退确认 → `NODE_MAP_VIEW` + nodeMove `RETREAT_REFUND`；108 返回确认 → `NON_REFUND_END`（与国服一致）。
- **测试**：`LabyrinthEntryActionPlannerTest` 新增 5 条（D6/D9 难判、滑回上限与 Wait、难度面板 Wait、出发确认条件与「出發」坐标、出发奖励关闭）；`TwEntryTemplateRegressionTest` 新增 1 条（上述页面分类、6/9 契约、节位可见性、25/105 区分）；`ResourcePacksTest` 将包清单校验改为「tw-sonet 是 cn-bilibili 的超集，磁盘多出文件与清单多出条目一致」。`cd assistant\desktop; .\gradlew.bat check --console=plain` → **BUILD SUCCESSFUL**（`:core:test` 全部通过）。
- **实机单步验证**（2026-12-25，`emulator-5554`，adb 直接点按 + `TwTemplateProbeTest` 逐帧探针；临时截图 `docs/captures/2026-12-25/live_*.png`，不入库）：
  - 冒險 `ADVENTURE` 1.000 → 点 `LABYRINTH_ENTRY` 锚点中心 (1755,665)；2.5 s 后传送门过渡帧分类 `UNKNOWN`（正常过渡，再等即恢复）；
  - 大厅 `DAWN_REALM_HOME_IDLE` 1.000（`dawn.start_standard`、`dawn.ticket_label_standard` 均 1.000，截图为「出發 / 持有的通行證 92/99」）→ 点锚点中心 (1183,607)；
  - 公会选择 `TW_GUILD_SELECTION` 1.000（six=1.000 / nine=0.828，gourmet=1.000、select=1.000）→ 点锚点中心 (287,843)；
  - 出发确认 `TW_DEPART_CONFIRMATION` 1.000（six=1.000 / nine=0.862，go=1.000；截图为「與【美食殿堂】一起出發」難度 6、通行證 92 ▶ 91）→ 点锚点中心 (1410,951)；
  - 出发奖励 `TW_DEPART_REWARD` 1.000（`item_reward.close`=1.000）→ 点锚点中心 (960,965)；
  - 选人 `INITIAL_CHARACTER_SELECTION` 1.000（「選擇角色 0/3」）；卡片网格 8 列，第一行卡片中心约 (215,383)…(1670,383)、第二行 y≈590，与国服 planner 的 `DEFAULT_CHARACTER_CANDIDATES` 不同（台服选人需另行适配）；人工点 3 张后 3/3 且「進行邀請」按钮高亮 → 点中心 (1637,950)（与 `INITIAL_INVITE` 兜底 1630,950 接近）；
  - 3 s 后「角色加入」弹窗（列出 3 名夥伴）→ 点「關閉」中心 (960,868)；
  - 3 s 后地图页 `NODE_SELECTION` 0.744（`node.retreat_standard`=1.000、`return_standard`=0.999、`characters`=0.997、`relics`=0.986）→ 点「撤退（無獎勵）」锚点中心 (1361,973)；
  - 撤退确认框：`nodeMove` = `RETREAT_REFUND` conf=0.898，confirm rect (975,690,415,105) 中心 (1183,743)、cancel rect (545,690,415,105)；截图核对为「將不獲得獎勵並結束。」+ `迷宮通行證 91 ▶ 92` + 红字「❗將會退還迷宮通行證。」→ 仅点 confirm 中心；
  - 4 s 后回到大厅 `DAWN_REALM_HOME_IDLE` 1.000（`ticket_label_standard`=1.000），截图显示「通行證 取得數+1」「持有的通行證 92/99」→ **92→91→92 退票闭环实机通过**。
- **尚未做 / 下一步**（后两项已在 §6.4 完成）：~~`ResourcePacks.activeId` 仍无运行时切换入口~~ → 已加 `DK_RESOURCE_PACK`；~~台服选人页卡片坐标适配~~ → 已按观测卡片 rect 驱动；余下：P1-b 局长录制（商店/EX 装备/区域 3–5）；~~P1-c OCR~~ → 已落地（§6.4）；P1-d 数据；P1-e 自动循环。

### 6.4 运行时资源包切换、P1-c 评估与台服开局选人（2026-12-25）

- **运行时资源包切换（`DK_RESOURCE_PACK`）**：`ResourcePacks` 新增 `PACK_ENV="DK_RESOURCE_PACK"`、`KNOWN_IDS=[cn-bilibili, tw-sonet]`、`resolveId(raw)`（trim 后命中已知 ID 原样返回，空/未知回退 `DEFAULT_ID`）与 `applyEnvironment(raw = System.getenv(PACK_ENV))`（设置 `activeId` 并返回生效 ID）。`app/Main.kt` 在 `main()` 最开头（`--worker` 分支之前）解析并切换，因此总控与 Worker（`ProcessBuilder` 继承父进程 env，`extraEnvironment` 用 `putIfAbsent`）共用同一个设置；`AppLogger.initialize` 之后记录「资源包：<id>」，未知值另记 warning 并回退。模板/资产路径通过 `ResourcePacks.asset(...)` 等读取，`activeId` 一变全链路生效。启动方式：
  ```powershell
  $env:DK_RESOURCE_PACK='tw-sonet'
  cd assistant\desktop; .\gradlew.bat :app:run --console=plain
  ```
  `ResourcePacksTest` 新增纯函数测试（不改全局 `activeId`）。`DesktopSelfTest` 新增 `resource-pack` 检查（验证当前 `activeId` 在资产清单中有条目且能解码一枚包内模板：tw-sonet 验 `vision/tw_entry/tw_guild_guide.png`，其他验 `vision/entry_title_logo.bmp`）；实跑 `:app:run --args="--self-test --offline-startup --data-dir build/selftest-tw"`（`DK_RESOURCE_PACK=tw-sonet`）与 `--data-dir build/selftest-cn`（`DK_RESOURCE_PACK=cn-bilibili`）均 `passed=true`，分别为 `1088 assets in tw-sonet`（模板 420×54）与 `1074 assets in cn-bilibili`（模板 847×323）。
- **P1-c 事件 OCR 评估（基线结论，已被下方实现取代）**：用 Python 复刻 `LabyrinthEventTextRecognizer` 打分（`score = title*0.35 + choice*0.65`；`choice = label*0.48 + desc*0.37 + digit*0.15`；候选门槛 `score>=0.62 && title>=0.62 && choice>=0.48`，trusted 需 `score>=0.72 && margin>=0.045`），把台服真实 OCR（`99_event_a`：公會管理協會/掩護者/治療者/職階/印記/始源盧幣×200/選擇）对 `tw-sonet/events.placeholder.json`（仍是国服简体 22 条）打分：最高仅 **0.307**（1101：title 0.248、choice 0.339），远低于门槛。台服术语与国服翻译不同（掩護者/治療者/職階/始源盧幣 vs 坦克型/治疗型/职能/阿尔法金币），且 22 个事件中只有 1101 有真实台服 OCR 证据（`docs/tw-ocr-sample.txt`、`docs/tw-ocr-v5.txt`）。**结论**：P1-c 需要台服事件文本证据（台服整局录制的事件截图/OCR 或台服文本来源），不能仅靠现有离线材料；`labyrinth-event-ocr.json` 的 `strategy.selectButtonLabel="选择"` 目前仅被校验、运行时未消费。
- **P1-c 事件 OCR 别名已落地（2026-12-26）**：采纳加性方案——`events.placeholder.json` 里的国服简体文本仍是事件/选项的规范身份（planner 固定分支、107石板、竞技场家族、重校验全部不动），只新增 OCR 识别别名字段：
  - 契约：`EventResource.ocrNames`（标题别名）、`EventChoiceResource.ocrNames` / `ocrDescriptions`（选项标签/奖励行别名），`ResourcePackDataValidator` 新增空别名校验（`ResourcePackContracts.kt`）。
  - 打分（`LabyrinthEventRecognition.kt`）：标题、选项标签、奖励描述均按「规范文本 + 别名」取最高分，`numericEvidenceScore` 改为多文本合并；`recognizeCustomTitle` 改为别名感知（`titleTexts`/`titleTextScore`/`bestTitle`）；新增 `LabyrinthArenaEvent.titleAliases(events)`，把 4 个竞技场变体的台服标题合并成同一家族，避免家族内互相抢占 margin。`labyrinth-event-ocr.json` 的 `strategy.selectButtonLabel` 改为「選擇」。
  - 数据：`tw-sonet/events.placeholder.json` 为 11/22 个有台服截图证据的事件补齐别名（1101–1105、1107–1109、1111、1113、1117；如标题「這裡是公會管理協會！請問在尋找怎麼樣的夥伴呢？」、选项「想讓掩護者成為夥伴！」、奖励「掩護者職階的 隨機印記×2 ＋始源盧幣×200」）；其余 11 个事件（1110、1112、1314–1316、2314–2316、3314–3316）当时无台服文本证据保持原样；2026-12-26 已由台服 master.mdb 原文补齐（见 §6.5）。
  - 离线验算（9 张台服真实事件页 OCR，`docs/tw-ocr-events-1226.txt`）：基线全部 `candidate=false`（最高 0.307）；加别名后 9/9 命中正确事件且 `trusted=true`：43_event_page→1103 0.966（margin 0.092）、365_event1→1101 0.966（0.112）、378_event2→1102 0.966（0.089）、89_event3→1104 0.919（0.098）、53_area2_event→1107 0.854（0.545）、447_event3→1108 0.904（0.660）、192_area4_event_page→1111 0.873（0.725）、116_area3_event_page→1113 0.970（0.106）、720_r4_event_content→1117 0.970（0.106）。
  - 测试：`LabyrinthEventRecognitionTest` 新增 `taiwan event page ocr resolves through the pack ocr aliases`（直接读 `tw-sonet` 包的 events 文件，输入含真实误读的 9 条 OCR 原文，逐条断言 id/trusted/margin），定向运行 10/10 通过（§6.5 又补 11 个事件与竞技场标题别名 2 条，现共 12 条）。
- **台服开局选人页识别实测**（`TwOpeningProbeTest` 诊断后已并入回归测试）：
  - `49_role_select.png` / `50_role_3picked.png`：`INITIAL_CHARACTER_SELECTION` 1.000；`openingCharacterSelection.recognitionState=STABLE`、`visible=18`；**卡片 rect 与选中标记有效**：`available_row_1_1` (123,283,195,195) … `available_row_1_8` (1604,283,195,195)，`available_row_2_1` (123,494,195,195)；`50` 帧 `selected=3` 为 `available_row_1_1/1_2/1_3`，与实机点按位置吻合。
    - **更正（2026-12-26）**：当时记录的 `characterId=null / trusted=false / conf=0.000` 并非台服缺图标模板，而是诊断探针用了默认 `LabyrinthEntryFrameProcessor`（空 `battleTeamRecognizer` → 空 `LabyrinthCharacterIconMatcher`）。接入图标匹配器（`tw-sonet` 800 图标 + `characters.landosolroster.json` + `labyrinth-role-decision.json` 属性）后，49 帧 18 槽全部 `trusted=true`（conf 0.481–0.752），按槽序 id 为 `1060,1078,1272,1120,1211,1059,1076,1119,1155,1253,1058,1075,1118,1279,1210,1064,1351,1207`；50 帧已选 3 槽（1060/1078/1272）同样可信。回归见 `TwEntryTemplateRegressionTest` 的 wired 用例（§6.11）。
  - 共享 `LabyrinthEntryFrameProcessor` 会把「紧接在另一选人帧后的第一帧选人」判为 `WAITING_FOR_STABILITY`（无卡片），连续第二帧才 STABLE；测试中每帧用新 processor（`processFresh`）。
  - 锚点：49 帧 `SELECTION_COUNT_NONE_STANDARD=1.000 / INVITE_DISABLED_STANDARD=1.000 / INVITE_ENABLED_STANDARD=0.958`；50 帧 `SELECTION_COUNT_COMPLETE_STANDARD=1.000 / INVITE_ENABLED_STANDARD=1.000`（`selectionReady` 门槛 0.45，成立）。
- **入口 planner 无身份选人分支（`LabyrinthEntryActionPlanner`）**：当 `openingCharacterMatches` 非空且全部不可信（`identityLess`）且未配置公会选人策略（`policy==null`）时：
  - 从观测卡片里挑第一张未选中、rect 非零的卡片，点其肖像主体中心（50% x / 45% y，避开下缘职阶徽章），记录 `pendingIdentityLessSlotId`；下一帧若该槽已 `selected` 清除，否则 `Wait`，超过 `openingSelectionFeedbackHardTimeoutMillis`（默认 12 s）则 `Stop`（不盲点重试）；`WAITING_FOR_STABILITY` 期间只 `Wait`；
  - 当 `selectionReady`（3/3 计数 + 邀请按钮高亮）且观测到 3 张已选卡片时直接邀请（`INITIAL_INVITE`，1630,950）；`invitedOpening` 取观测到的 3 张已选卡片，`confirmInviteExecuted` 后 `openingReceipt` 返回 3 张；无身份时不启用 45 s 身份复核超时；
  - 已识别身份（国服）或配置策略的路径完全不变。
  - 回归测试：`TwEntryTemplateRegressionTest` 新增 `opening roster layout drives three card picks and invite without character icons`（真实 49/50/51 帧 → 18 槽格 rect、0/3 与 3/3 选中集合、首击 (220.5,370.75)、未更新帧只 Wait、50 帧邀请 (1630,950)、51 帧关闭 (960,870)）。
- **台服入口流离线回放**（`TwEntryTemplateRegressionTest` 新增 `taiwan entry flow replay walks adventure lobby guild depart reward roster and map`）：用真实台服帧逐页送入 `LabyrinthEntryActionPlanner.decide`（`stableFrames=1`、各动作间隔 1 ms），断言决策序列：`00_home`→`OPEN_ADVENTURE`、`01_adventure`→`OPEN_DAWN_REALM`、`02_labyrinth_lobby`→`START_DAWN_REALM`、`45_guild_d6`→`SELECT_TW_GUILD`、`46_depart_confirm_d6`→`CONFIRM_TW_DEPART`、`25_after_depart_7s`→`CLOSE_TW_DEPART_REWARD`、`49_role_select`→`SELECT_INITIAL_CHARACTER`、`50_role_3picked`→`INVITE_INITIAL_CHARACTERS`（`openingReceipt` 3 张）、`51_after_invite`→`CLOSE_CHARACTER_JOINED`、`55_map_area1`→`Complete`。
- **实机 planner 决策驱动整条入口流 + 退票闭环**（2026-12-25，`emulator-5554`，`DK_RESOURCE_PACK=tw-sonet`；临时诊断 `TwLiveEntryProbeTest`：逐帧新 `LabyrinthEntryFrameProcessor` + 单 `LabyrinthEntryActionPlanner`（`stableFrames=1`、`pageAction=1200`、`title=3000`、`dawn=3000`、`entryRedundancy=1200`、`openingScroll=900`、`characterClick=2000`），按时间顺序回放 `live0..live12` 帧、每帧时间 +3 s，adb 只点 planner 返回的 `Execute` 目标；临时截图不入库）：
  - `live0` `DAWN_REALM_HOME_IDLE` 1.000（大厅「持有的通行證 92/99」）→ `START_DAWN_REALM` (1183,607)；
  - `live1` `TW_GUILD_SELECTION` 1.000（six=1.000、guildSelect=1.000）→ `SELECT_TW_GUILD` (287,843)；
  - `live2` `TW_DEPART_CONFIRMATION` 1.000（departSix=1.000、departGo=1.000；截图「公會選擇確認 / 將消耗1張迷宮通行證，與【美食殿堂】一起出發 / 持有的迷宮通行證 92 ▶ 91 / 難度 6」）→ `CONFIRM_TW_DEPART` (1410,951)；
  - `live3`（点击后约 4.5 s，出發獎勵弹窗淡入中）被分为 `NODE_MAP_VIEW` 0.855 → 仅 `WAIT`（安全，未误点）；约 1.5 s 后 `live4` `TW_DEPART_REWARD` 1.000 → `CLOSE_TW_DEPART_REWARD` (960,965)；
  - `live5` `INITIAL_CHARACTER_SELECTION` 1.000，roster `STABLE` 18 槽 `selected=0`、complete=0.973 / enabled=0.958 → `SELECT_INITIAL_CHARACTER 1/3 (available_row_1_1)` (220.5,370.75)；
  - `live6` `selected=1 [row_1_1]` → 2/3 (available_row_1_2) (432.5,370.75)；`live7` `selected=2` → 3/3 (available_row_1_3) (643.5,370.75)；`live8` `selected=3`、complete=1.000 / enabled=1.000 → `INVITE_INITIAL_CHARACTERS` (1630,950)；
  - `live9` `CHARACTER_JOINED` 1.000，`openingReceipt`=3（`available_row_1_1/1_2/1_3`）→ `CLOSE_CHARACTER_JOINED` (960,870)；
  - `live10` `NODE_SELECTION` 0.806（`node.retreat_standard`=1.000）→ `Complete NODE_SELECTION`（入口阶段完成）；
  - 退票：在地图页点「撤退（無獎勵）」锚点中心 (1361,973)；`live11` `nodeMove=RETREAT_REFUND` conf=0.897、confirm=(1182,742)、cancel=(752,742)，截图核对为「結束確認 / 將不獲得獎勵並結束。確定嗎？ / 迷宮通行證 91 ▶ 92 / ❗將會退還迷宮通行證。」→ 只点 confirm (1182,742)；
  - `live12`（约 4.5 s 后）`DAWN_REALM_HOME_IDLE` 1.000，截图「通行證 取得數+1」「持有的通行證 92/99」→ **92→91→92 退票闭环实机通过**；
  - 观察：`live12` 复用到同一 planner 实例时返回 `WAIT 等待关闭后的节点选择页面`（`characterAcquisitionActive` 仍为真、`joinedPageDetected` 已锁存），生产会话层在 `Complete` 后即结束入口阶段、且每次开局/回收入口流都会 `createActionPlanner()` 新建 planner，因此不影响自动流程；若将来要复用同一 planner 跨局，需在 `Complete` 时重置 `characterAcquisitionActive`/`joinedPageDetected`。
- **会话层台服入口流离线回归**（`TwEntrySessionFlowTest`）：用 `Batch2SessionFixture`（构造函数新增可选 `actionPlannerFactory`，默认行为不变）把上表真实台服帧送给真正的 `LabyrinthEntryRecognitionSession.processFrameResult`（`stableFrames=1`、各间隔同实机探针），校验会话层真的把 planner 决策逐条派发出去：`00_home`→「打开冒险」→`01_adventure`→「打开黎明界迷宫」→`02_labyrinth_lobby`→「点击出发」→`45_guild_d6`→「选择台服公会「美食殿堂」并进入出发确认」→`46_depart_confirm_d6`→「确认台服难度 6 出发（消耗 1 张迷宫通行证）」→`25_after_depart_7s`→「关闭台服出发奖励界面」→`49_role_select`→「选择初始角色1/3（available_row_1_1）」→`50_role_3picked`→「邀请三个初始角色」→`51_after_invite`→「关闭角色加入结果」（共 9 次动作），最后 `55_map_area1` 无路线时会话以「已完成随机三角色开局并进入节点选择」结束（验证 `openingReceipt` 在会话层被正确读取/核销并交接）。
- **D6 局长录制（2026-12-26，§3.5）已完成部分**：区域 1→5 全流程截图（包括区域 3 BOSS 战与奖励、区域 4/5 印记、EVENT、EXTREME 失败 `FAILED` 画面与跳過、区域 4/5 商店商品列表与购买/退店、編組頁 EX 装备、区域 5 终局 BOSS `狂怒綠龍 Lv.570` 预览、第二次退票 91▶92）共 282 张；区域 5 BOSS 未开打（用户已说明不需要通关结算画面：打通后自然会有，7,499 遗物也可直接从遗物图鉴获取）。
- **尚未做 / 下一步**：P1-b 余下模板裁切（商店/EX 装备/`FAILED`/`確認跳過`/`商店確認` 等；`通關結算` 已按用户意见不再补拍）；~~P1-c 台服事件文本证据~~ → 22/22 已全部落地（9 张事件页 OCR 11 个 + 台服 master.mdb 原文 11 个，§6.5）；P1-d 数据：~~BOSS 名对照 10/10~~、~~遗物 109 条名/效果/价~~、~~14 公会两套公会遗物~~、~~紡希（吉歐‧格黑納）134801~~ 已由 master.mdb 补齐，~~角色属性/職階、14 公会角色池、BOSS 名/HP~~ → 已落成 `tw-sonet/labyrinth-master-catalog.json` + `LabyrinthMasterCatalogData` 解析/测试（§6.5）；~~`クリス(アルファ)` master 查無此名 → 133901 克莉絲提娜（始源）~~ → 已由 master 描述/技能名/專武名與 GameWith 對照確認（§6.5）、借用角色仅视觉特征（master 无规则文本）、~~角色属性表未定位~~ → 屬性/職階表已定位（371 角色，光 77 名，§6.5）；P1-e 自动循环（入口阶段 planner 已实机驱动闭环、会话层派发已离线回归；余下：用 `DK_RESOURCE_PACK=tw-sonet` 启动桌面端实机跑一次会话层驱动的入口流，再接路线/事件/商店）。
  - 2026-12-26 接进流程：公会选项 10→14（`LabyrinthRerollOptions.guilds` + `LabyrinthOpeningRosterCatalog` 11–14 开局方案，自 `docs/lab-guild-start.md` 推定待实机；`LabyrinthOpeningRelicCatalog` 11–14 只认出发奖励 4001x，5001x 无系列遗物取得途径未确认故节点 31 下基线保持未知）；BOSS 选项 10 个改台服名（`LabyrinthBossEncounterCatalog` 319604 显示名同步 `冰霜獵犬`）；分级与默认名单按 D10 综合攻略更新：3 层 EASY=碎裂魔像/猛毒火蠑螈（默认接受）、NORMAL=厄勒克特拉夫人/冰霜獵犬、HARD=闇黑石像鬼，5 层 EASY=狂怒綠龍/哥布林領主（`defaultArea5BossIds` 由空改为这两个）、NORMAL=奇美拉、HARD=賈巴沃克/究極守護獸（`docs/lab-boss-pool.md` §2–§3）；抓光口径：不硬过滤，光为主其他属性为副、尾王哥布林→光暗、功能角色优先（原项目只有 `attributePairingBonusEnabled` 属性配队增伤开关与三队评分器，无只抓光开关；`docs/d7-playbook.md` §5）。

### 6.5 台服 `master.mdb` 直读（2026-12-26）

- **取数方式**：MuMu Player 12（`E:\Games\MuMu Player 12\nx_main\adb.exe`，serial `emulator-5554`，包名 `tw.sonet.princessconnect`）；`adb -s emulator-5554 root` 拿 uid=0 后，从 `/data/data/tw.sonet.princessconnect/files/manifest/master.mdb` pull 全库（47,681,536 字节）到本机磁盘（临时文件，已由 `.gitignore` 的 `.cache/` 排除，不入库）。
- **表名/列名哈希化**：SQLite 共 1002 张表，表名与列名都是 `v1_<hash>`，表内容为繁體中文；只能按内容扫描定位 —— 先 `sqlite_master` 取候选表，再扫列值找关键词（遗物名、公会名、`始源盧幣`、`借用` 等），按行结构确认语义列。
- **已定位的表**（均直接读自 `master.mdb`）：
  - 遺物 `v1_cf4d232d…`（109 行；`c1` 系列 0 無/1 加速/2 虛弱/3 會心/4 強化/5 守備，`c2` 系列點數（無系列 0；+1/+2/+3/+5），`c3` 名，`c6` 價，`c7` 迷宮遺物效果，`c8` 描述）；
  - 事件標題 `v1_a45f46e4…`（42 行）；事件選項 `v1_5693ebd1…`（81 行；`c2` 消耗 2000/4000，`c3` 標籤，`c4` 獎勵）；
  - 怪物名 `v1_06962a9c03b7…`（44 列；`c24=enemy_id`、`c6=名稱`）；
  - 公會 `v1_15d1ee9a943…`（14 行：名稱 / 序號 1–14 / 會長角色 id / 遺物 id 5000i / 排序值）；`v1_50911357…`（37 行，官方公會清單）；`v1_e37e4694…`（28 行，含 吉歐‧格黑納 / 吉歐‧提格尼亞 / 吉歐‧尼布爾黑爾 / 蠻賊三姊妹 / 媞雅 等）；
  - 角色名 `v1_8e22c9d9…`（1277 行，只覆盖 100901–138101，旧角色 100101 等不在其中）；全量名用 `v1_ed1b52317ac0…`（453 行，unit id 同时写在 `c5` 与 `c6`（`c5==c6` 的行才是可玩 unit；`c3` 是根 unit，如 170101→105701；`c11`=名，`c7`=0 的行也有效））＋ `v1_5b1381ce…`（351 行，`c0`=unit_id、`c8`=名、`c3`=公會）合并 → 371 角色全部有中文名（`v1_5b1381ce…` 覆盖 346 个；余下 25 个 17xxxx/4xxxxx 条目改由 `v1_ed1b52317ac0…` 按 `c5==c6` 补齐，如 170101 吉塔、407001 似似花、409201 古蕾婭；两张表仅 180901 名字字形不同，取角色表的全角 `秋乃＆咲戀`）；
  - 印記 `v1_7e8abdf2…`（43 行；`c3`=職階 1–8、`c6`=屬性 1–5，描述逐列对应，如 `可從火屬性角色中隨機獲得1位夥伴。`→`c6=1`）；
  - 屬性 `v1_b4484ae051df…`（371 行：unit_id、unit_id*100+1、`c2` 1 火 / 2 水 / 3 風 / 4 光 / 5 闇；分佈 火 69 / 水 75 / 風 74 / 光 77 / 闇 76）；職階 `v1_54507323236…`（371 行：`c0` unit_id、`c1` 1 攻擊者 / 2 破防者 / 3 增益者 / 4 減益者 / 5 增幅者 / 6 治療者 / 7 掩護者 / 8 妨礙者；分佈 65/53/65/42/44/25/41/36）；
  - 公會角色池 `v1_a4235c43a8c…`（25 行：`c9`=公會名，左側 29 列為 4 位數角色 id（與工程 `characters` 目錄同一套 id，含換裝、行內有重複）；14 个黎明界公會全在，另 9 行为其他公會；`c32` 是池內索引 1–22/100，**不是** UI 公會選擇順序——guildId 取公會表 `v1_15d1ee9a943…` 的序號 1–14，按名字匹配（清掉字面 `\n`、用前綴匹配 `王宮騎士團（NIGHTMARE）`），其餘公會 guildId 記 null；`c33` 為描述；500/501 兩行是空池跳過）；
  - 黎明界任務/實績 `v1_84b819b105511…`（155 行：通關難度 1–10、14 公會×難度 3–10、以 20/25/30 人通關、持有 15/20/25 遺物通關、始源強化節點 1–60、累積邀請 10–150 / 遺物 10–100；末列 1013 通用 / 1014 公會）；
  - BOSS 難度變體 `v1_1dd8bc48580e8…`（全表 1176 行，含「黎明界」10 行）：`黎明界迷宮 冰霜獵犬難度6..10`（enemy id 770332304…770334304）与 `黎明界迷宮 狂怒綠龍難度6..10`（770532304…770534304），每行 4 个 enemy id + 0 + 名稱。
- **拿到的结论**：
  - **事件 OCR 别名 22/22**：余下 11 个事件（1110、1112、1314–1316、2314–2316、3314–3316）的台服标题 / 选项标签 / 奖励行全部取自事件標題 / 事件選項表，写入 `tw-sonet/events.placeholder.json` 的 `ocrNames` / `ocrDescriptions`；`LabyrinthArenaEvent.recognizeArenaTitle` 改为别名感知（`titleAliases` + `isVariantId` 排除 4 个竞技场变体做 rival）。`LabyrinthEventRecognitionTest` 新增 `taiwan event aliases cover the remaining eleven events`（11 条 master 原文逐条断言 id/trusted/margin≥0.045）与 `taiwan arena title recognizes through the pack ocr aliases`（`發現了魔物們聚集的競技場！` 等三条 → arena，公会管理协会负例 → null），定向运行 12/12 通过。
  - **遺物 109 vs 圖鑑 100**：master 109 = 圖鑑 100 + 9（`35006 天命授環‧伊邪那` 守備+5 HP+100% 價 9999；公會遺物 `40001–40004`、`40012`、`40013`、`50012`、`50013`）；商店售價 = master 價 ×0.75（1800→1350、2800→2100、3800→2850、9999→7499），7,499 檔即價 9999 的 5 件 `31006/32006/33006/34006/35006`；14 公會 × 兩套公會遺物 `4000i`（出發獎勵）/ `5000i`（公會表關聯），見 `docs/tw-relic-book.md` §4.2、`docs/lab-guild-start.md`。
  - **BOSS 10/10**：按 enemy id 补齐 `301206 碎裂魔像`、`301701 賈巴沃克`（未实机碰到），见 `docs/lab-boss-pool.md`。
  - **屬性 / 職階（371 角色）**：光屬性 77 名（含換裝）与 14 公会角色池已写入 `docs/lab-guild-start.md`「角色屬性 / 職階」，并落成资源 `tw-sonet/labyrinth-master-catalog.json`（`units` 371 条、`guildPools` 23 条（14 个 guildId 1–14 + 9 个 null）、`bosses` 10 条含 3/5 层各 9 档等级 HP），解析在 `LabyrinthMasterCatalogData`（`LabyrinthMasterCatalogDataParser` 严格校验 schemaVersion/重复 id/同角色多個換裝屬性一致）+ `LabyrinthMasterCatalogDataLoader` + `LabyrinthMasterCatalogDataTest`；与 `labyrinth-role-decision.json` 对照：346 个交集 0 冲突，补 5 条空白（1399/1400/1401/1402/4031），1701 是同 id 不同角色（台服 master 1701=吉塔（1057 換裝）、国服评分表 1701=环奈（国服特供角色，台服/日服无））不补；驗算：131001 真步（夢想樂園）/ 101401 霞 / 137401 霞（修女）均为光（GameWith 光魔法队）、106001 凱留 闇、100101 日和 火（技能「日和燃燒衝擊」）、100301 怜 風；**133901 克莉絲提娜（始源）＝クリス(アルファ)**（闇屬性・攻擊者，特征核对见下条）。
  - **中文名核验**：`紡希（吉歐‧格黑納）` = 134801（「‧」U+2027）；角色名表 1277 条中无「阿爾法」，克莉絲提娜仅 聖誕節(111501 水) / 狂野(123801 風) / 始源(133901 闇·攻擊者) → 台服把日服「アルファ」译作「始源」。
  - **始源 = アルファ（特徵核對，2026-12-26）**：133901 在 unit 表的描述（`c8`）「【物理】位於前衛，使用始源冠裝之力的『誓約女君』。在第10次行動時會大幅度提升攻擊力，並獲得能讓技能產生追擊效果的【虛數】，以隔絕之力將反抗的敵人消除。」与 GameWith クリス(アルファ) 使い道原文（前衛・10行動目に攻撃力大幅アップ＋追撃を発生させる【虚数】＋隔絶した力）逐句对应；UB 名 `虛數魔境`（skill 表 `c40`）、專用裝備 `虛數槍勒‧菲` 对应 `虚数魔境` / `虚数槍ル・フェイ`；台服「始源」系恰 3 人 133701 拉比林斯達（水・魔法後衛，描述「始源冠裝」）/ 133801 似似花（闇・增幅者）/ 133901 克莉絲提娜，与 GameWith「アルファキャラ」3 人（ラビリスタα / ネネカα / クリスティーナα）一致，日服「始原の冠装」即台服「始源冠裝」；聲優 たかはし智秋、種族 人族（ヒューマン）、公會 王宮騎士團（NIGHTMARE）亦一致。
  - **借用角色**：全库文本扫「借用」仅 4 条无关命中（兽牙耳环、陛下权能、支援借用活动、妖精崩杖）；「支援角色」文本只在幻境龍后團體戰說明 `v1_f268a0b0b6ba2…`（9 行，与黎明界无关）→ 台服 master 没有黎明界借用角色的规则/命名文本，只能用视觉特征（右上角蓝色圆图标）判别。
  - **master 沒有的**：難度分數倍率表（扫「難度/倍率」文字与 float 2.4/1.7 数值均仅命中關卡腳本表等无关表）→ 仍以難度面板截图（§3.2：D1×1.0…D7×2.4…D10×3.0）为准；黎明界借用角色規則文本（見上）。
- **没读内存的原因**：本地 `master.mdb` 已覆盖静态数据（名/效果/价/公会/BOSS/事件文本）；进程内存只能读到运行时的同样字段，且要 root + ptrace、版本一变就失效，风险与收益不成正比。BOSS HP 已由 enemy 表补齐（含 Lv440 210M/175M 澄清，见 `docs/lab-boss-pool.md`）；实机数值（「有效效果」标签等）仍走截图采集更稳。
- **备注**：临时导出/查询脚本放在本机 `.cache/`（不入库）；pull 命令同本節首條。

### 6.6 P1-b 商店 / EX 装备模板与 FAILED / 確認跳過 像素判定（2026-12-26）

- **第四批模板（16 枚重裁，`tw-sonet/vision/`）**：框位全部等于 `LabyrinthEntryFrameProcessor.DEFINITIONS` 里对应锚点的 1920×1080 ROI，由 `tools/crop_tw_templates.py` 生成（`CROPS` 用 `2026-12-26/xxx.png` 日期前缀，`resolve_capture` 先找 `capture_dir` 再找 `docs/captures/<source_name>`）；`vision.json` 只刷新这 16 条的 sha256（宽高不变），`tw_entry` 14 条重跑字节一致无 diff，`special_equipment_battle_team_button.png` 沿用既有台服版。
  - `vision/shop/` 9 枚：`shop_title` (850,50,220,75)、`shop_instruction` (700,130,520,75)、`shop_close_button` (1420,900,430,115)、`shop_buy_button` (350,480,290,90)、`shop_refresh_button` (500,930,350,85) 均裁自 `265_area5_shop_page.png`；`shop_purchase_confirmation_title` (750,133,420,75) ← `267_area5_shop_buy_confirm.png`（台服比 legacy 候选位 125 低 8 px）；`shop_purchase_complete_title` (750,258,420,75) ← `268_area5_shop_bought.png`；`shop_exit_confirmation_title` (750,240,420,75) ← `273_area5_shop_exit.png`；`shop_exit_confirm_button` (980,706,400,80) ← `273_area5_shop_exit.png`。
  - `vision/special_equipment/` 7 枚：`special_equipment_dialog_anchor` (46,42,50,58)、`special_equipment_dialog_title` (835,59,264,54)、`special_equipment_auto_button` (995,922,387,71)、`special_equipment_equip_confirm_disabled` (1428,917,396,81) 裁自 `15_ex_equip.png`；`special_equipment_equip_confirm_enabled` (1428,917,396,81) ← `17_ex_auto_done.png`；`special_equipment_auto_dialog_anchor` (760,56,400,58)、`special_equipment_auto_dialog_confirm_button` (982,917,396,91) ← `16_ex_auto.png`。
  - 同一枚 OK 按钮模板 `shop_exit_confirm_button` 同时覆盖两个候选位：購買確認 `267` 的 OK 在 y=832 候选位（与裁切源 273 y=706 的 OK 为同一美术，ncc 0.985），商店確認 `273` 在 y=706；实测 `267`/`273` 的 `SHOP_EXIT_CONFIRM_BUTTON` 分别 0.988 / 1.000。
- **命名与清单核对**：`vision/shop/` 9 + `vision/special_equipment/` 8 + `vision/tw_entry/` 14 共 31 条 asset 磁盘存在、sha256 与宽高同 `vision.json` 一致、路径命中 `DesktopLabyrinthEntryFrameProcessor` 模板表（`vision/shop/shop_buy_button.png` 另被 `LabyrinthShopTemplateLoader` 直接读取）；`vision/shop/*` 9 条在 `manifest.json`，`vision/special_equipment/*` 8 条与 `cn-bilibili` 上游基线一致不在清单（两包同样缺，不改，保持 `ResourcePacksTest` 的「tw 多出文件与清单多出条目一致」）。
- **探针实测**（`TwTemplateProbeTest`，26 帧，`core/build/tw-probe-tw-sonet.txt`）：
  - 商店列表 `217`/`265` → `SHOP` 1.000（title / instruction / close / buy_button / refresh_button 五枚均 1.000）；`266`（下滑）/ `272`（售罄回顶）→ `SHOP` 0.736（购买按钮离屏，其余四枚 1.000）；`220`（购买后）→ `SHOP` 1.000（buy_button 0.917）。
  - 購買確認 `218`/`267` → `SHOP_PURCHASE_CONFIRMATION` 0.999（purchase_confirmation.title 1.000、exit_confirm_button 0.988）；購買完成 `219`/`268` → `SHOP_PURCHASE_COMPLETE` 0.999（purchase_complete.title 1.000）。
  - 商店確認：`221` → 0.944、`273` → 0.999（exit_confirmation.title 0.944 / 1.000、exit_confirm_button 1.000 / 1.000）；两帧 `nodeMove` 因红字行命中为 `RETREAT_REFUND`（0.911，非 `NODE_MOVE`）。
  - EX 裝備：`15`/`105` → `MAIN_DIALOG` 0.999（四枚锚点 0.999–1.000，`equipConfirmEnabled=false`，内芯亮度 98.3 / B-R 85.2）；`17`/`107` → `MAIN_DIALOG` 1.000（`equipConfirmEnabled=true`，158.9 / 107.7）；`16`/`106` → `AUTO_DIALOG` 0.995–1.000；`18_team_after_ex` → `BATTLE_TEAM_SELECTION` 0.644、`special_equipment_button` 1.000、entryButtonRect 非空（`15`–`17` 页面状态本身为 `UNKNOWN`，特装弹窗不走页面分类，属正常）。
- **FAILED 画面 / 確認跳過 / 商店確認 没有模板槽位**：`vision.json`（国服、台服一致）无 failure / skip 类 asset，三者由像素规则检测器判定，离线实测：
  - `206_area4_extreme_end.png` → `BATTLE_FAILED` conf 0.665、`THREE_BUTTON`（endLight 0.732 / retryBlue 0.834 / legacyReportLight 0.741 / titleBlue 0.352）；`retryButtonRect=(1405,935,430,110)` 中心 (1620,990) 落在台服「再次挑戰」内；台服三键分支实测 `endButtonRect=(760,937,302,90)` 中心 (911,982) 落在「結束」内（「跳過」中心 1264.5,982，见 §3.5）；
  - `208_area4_skip_confirm.png` → `BATTLE_CHALLENGE` 1.000 + `nodeMove = NON_REFUND_END` 0.913（confirm (975,690,415,105) 中心 1182.5,742.5、cancel 中心 752.5,742.5）；`207` 再次挑戰预览 → `BATTLE_CHALLENGE` 1.000；`264` 移动目的地确认仍 `NODE_MOVE` 0.893；`278`「撤退（無獎勵）」→ `RETREAT_REFUND` 0.898；
  - 已修复（2026-12-26）：台服 FAILED 三键 y 937..1026 为 `結束`（x 760..1061）/ `跳過`（x 1114..1415）/ `再次挑戰`（x 1466..1771），旧国服 `END_BUTTON_RECT` (945,935,430,110) 中心 (1160,990) 落在「跳過」上。`LabyrinthBattleFailureRecognition` 新增台服三键分支（`TAIWAN_GAP_SAMPLE=(1066,960,44,50)` 的间隙亮部占比 `minTaiwanGapLightCoverage=0.25` 判台服，`endRect = TAIWAN_END_BUTTON_RECT=(760,937,302,90)`）；`SessionExpiryFrameTracker.sessionInvalidationTrigger` 在 `206` 由旧中心改落 (911,982)（不再指向「跳過」），`208`（`NON_REFUND_END`）与 `73` 不触发，`278`（`RETREAT_REFUND`）落确认点 (1182.5,742.5)，`279` 大厅用 `DAWN_HOME_MY_HOME_TAB` 锚点。`LabyrinthBattleFailureDetectorTest` 增台服三键用例、`TwEntryTemplateRegressionTest` 断言 `206` 新 `endButtonRect` 与中心。
- **测试**：`TwEntryTemplateRegressionTest` 新增 2 条（`shop and special equipment templates match the d6 captures`、`failure page and skip confirm are measured without templates on d6 captures`，读 `docs/captures/2026-12-26/`）；`:core:test --tests "*TwEntryTemplateRegressionTest*" --tests "*ResourcePacksTest*"` → BUILD SUCCESSFUL（10/10、7/7，0 skipped）。

### 6.7 商店台服文本适配：印記标题归一化与弹窗提示词（2026-12-26）

- **问题**：台服印記标题是 `{職階}職階的{自選|隨機}印記`（D6 区域 5 实测：`治療者職階的自選印記` 2,100 / `攻擊者職階的隨機印記` 900 / `破防者職階的隨機印記` 900，§3.5），而 `LabyrinthShopItemText` 原先只做 職→职、隨→随、選擇→选择、記→记，角色词表仍是简体「坦克/治疗/…」且判定依赖「职能」→ 归一化后为「治療者职阶的自選印记」，`looksLikeRoleImprint` 假、`roleImprintLabel` 为 null，印記商品会被当成遗物候选，自动购买与选择印記的选人池全部失效。
- **改法**（`vision/LabyrinthShopRecognition.kt` 的 `LabyrinthShopItemText`；规范标签仍是 CN 词表，下游 `LabyrinthShopPolicy` / `LabyrinthEntryRecognitionSession` / `LabyrinthRoleRewardChoicePlanner.imprintChoicePool` 零改动）：
  - `foldTaiwan`：只在印記词表内做繁→简单字折叠（職階、隨機、選/擇、記/紀、療、擊、減、礙、護、體），并把「自选」→「选择」、「随机职阶」→「随机职能」；遗物标题查找 `withoutWhitespace` 仍用原文。
  - 8 个台服職階名（掩護者/治療者/增幅者/增益者/減益者/妨礙者/攻擊者/破防者）映射回 CN 标签（坦克/治疗/强化/增益/减益/干扰/攻击/破防）：`{職階}職階的{自选|随机}印記`（容一个 OCR 错字，同 CN 规则）→ `{role}型职能的{选择|随机}印记`；未识别職階的「职阶」统一折为「职能」，仍可过粗筛进入 12 秒 nameless grace 重读。
  - 「全體選擇印記 / 全體自選印記」折叠后得 `全体选择印记`；「隨機職階的 隨機印記 / 自選印記」得 `随机职能印记`（随机/选择形态不变）。
- **商店弹窗文案**（`vision/LabyrinthShopRefreshDialog.kt` 的 `LabyrinthShopRefreshDialogText`）：`normalize` 增繁体折叠（誤錯訊連線標題畫斷變為費結購），`errorPromptText` 增「通讯错误 / 重新连线 / 连线中断 / 连线错误 / 标题画面」；台服 `商店確認`「將會退出商店。確定要這麼做嗎？…」（`273` 截图）与「離開商店」归 EXIT，`以300更新` 弹窗归 REFRESH。EX 装备两弹窗是纯像素锚点（`LabyrinthSpecialEquipmentRecognizer`），无文本匹配点。
- **后续（2026-12-26，D6 离线回放时补齐）**：遗物标题兜底表 `relicsByTitle` 已补 109 条台服标题（`LabyrinthShopCategoryResolution.twTitles`，来自 master.mdb `v1_cf4d232d…`，与 D6 商店实拍 `天擊之弓`/`吸收戰斧`/`回生杖`/`元素激流寶珠`/`破防帽消解`/`進化耳環` 核对），`resolveRelic` 对未识别候选按 `titleKey(text)`（去空白 + 点号 `[\u2027\u30fb\uff65\u2022]` 归一为 `\u00b7`）查表二次确认，仍需 `match.confidence >= item.minRelicConfidence`（0.50）且 `suspectedRelicId` 一致；`LabyrinthShopCategoryResolutionTest` 增台服标题用例。**仍未改**：`isPrincessFestivalImprint` 的「公主庆典」台服译名（台服实测未遇到，无凭据）。
- **测试**（`:core:test` 定向 7 个测试类 → BUILD SUCCESSFUL，136/136）：
  - `LabyrinthShopItemTextTest` +3（8 職階映射与 D6 真实标题、自选/随机与全体/随机职阶形态、OCR 错字与 D6 遗物名负例）→ 8/8；
  - `LabyrinthShopCategoryResolutionTest` +1（3 条台服 D6 标题经 resolver 分类/标价/决策：随机优先、单独选择印記在区域 5 关闭）→ 20/20；
  - `LabyrinthShopRefreshDialogTest` +1（台服退出/更新/错误/日期变更文案）→ 2/2；其余 4 个商店测试类 106/106 通过。

### 6.8 D6 单局离线回放（2026-12-26）

- **新增 `TwD6RunOfflineTest`**（`core/src/test/kotlin/.../labyrinth/vision/`，8 条，读 `docs/captures/2026-12-26/`，缺帧时 `assumeTrue` 跳过；tw-sonet 从磁盘直读，不改 `ResourcePacks.activeId`）。原拟名 `TwD6ReplayTest` 被 `:core:test` 默认排除规则 `**/*Replay*Test*` 过滤，故改名使默认任务可运行。逐帧驱动真实 `LabyrinthEntryFrameProcessor` / `LabyrinthShopItemResolver` / `LabyrinthEventChoiceResolver` / `SessionExpiryFrameTracker` / `LabyrinthEntryRecognitionSession`，覆盖：
  - 入口/地图/确认 22 帧：`ADVENTURE`、`DAWN_REALM_HOME_IDLE`（`01`/`279`）、`TW_GUILD_SELECTION`、`TW_DEPART_CONFIRMATION`、`TW_DEPART_REWARD`、`NODE_SELECTION` 9 帧（conf ≥0.70）、`NODE_MAP_VIEW` 8 帧（`44/54/90/117/193/97/277/278`）；
  - 战斗/奖励/选择：31 帧 `NODE_MOVE`（conf ≥0.85，confirm (975,690,415,105)、cancel (545,690,415,105)）、7 帧 `BATTLE_CHALLENGE` + `exChallenge`（`204/207` 为 `multiMonsterLikely=true`，其余 false；`slot3InfoButtonRect=(995,599,70,70)`）、7 帧 `BATTLE_TEAM_SELECTION` + `specialEquipment.entryButtonRect=(1180,858,97,97)`、7 帧 EX 弹窗两态（`MAIN_DIALOG` equipConfirmEnabled=false/true、`AUTO_DIALOG`）、2 帧 `BATTLE_IN_PROGRESS`、16 帧 `BATTLE_RESULT`、9 帧 `ITEM_REWARD`、6 帧角色奖励（`INITIAL_CHARACTER_SELECTION` + `labyrinthIsRoleRewardPage`，`role_reward_*` 无身份匹配）、6 帧 `CHARACTER_JOINED`（`joined_*` 无身份匹配）、5 帧 `EVENT_CHOICE`（`eventChoiceSelection=null`）、4 组遗物三选一（`48/94/235/251` 的 id/属性/星级）、3 组链接选择（`130/177/212` 首选与元素/秩/卡面 rect）；
  - 商店：顶行 `67/74/146/217/265`（viewport `atTop=true, position=0, rowPitch=381`，6 槽 FULL/RELIC/UNKNOWN 与标题 rect）、底行 `68/69/72/266/272`（`atBottom=true, position=1000`，1–3 槽 PARTIAL 不读，4–6 槽仅疑似 `40005/33002/32004`、confidence 0.70–0.85、rivalMargin<0.05）、购买确认 `70/147/218/267`（候选 `33002/23004/30001/null`）、购买完成 `71/148/219/268`、退店 `73`（`EXIT_CONFIRMATION` + `NON_REFUND_END`）vs `149/221/273`（`RETREAT_REFUND`，confirm 中心 1182.5,742.5）；
  - FAILED/撤退 expiry 锚点：`206` → `ScreenPoint(911,982)` 落「結束」、`208`（`NON_REFUND_END`）不触发且非 1182.5,742.5、`73` 不触发、`278` → (1182.5,742.5)、`279` → 非空（`DAWN_HOME_MY_HOME_TAB`）；
  - 事件 OCR 别名 5 帧：`43/53/89/116/192` 用 `LabyrinthEventChoiceResolver` 同步注入 OCR 原文（`docs/tw-ocr-events-1226.txt`），分次推进至 `event.id` = `1103/1107/1104/1113/1111`、`trusted=true`、`catalogMatched=true`；
  - 商店标题 OCR 注入（两帧：首帧排队读、次帧缓存确认）：`146` 三遗物 READY（`23004/23005/15001`）且区域 3 `LabyrinthShopPolicy.decide` → `BuyRelic(shop_item_3, 15001)`；`217` 仅一号位 `30001` 读取（售罄位不读）；`265` 顶行 `12004/15001/24001` READY；`266`/`272` 底行台服印記 → `ROLE_IMPRINT`（`治疗型/攻击型/破防型职能印记`，choice 仅首位）且区域 5 `decide` → `BuyRoleImprint(shop_item_5, 攻击型职能印记, opensRolePicker=false)`；
  - 选人：`269`（空）19 槽 STABLE 全未选、`270` 仅 `available_row_1_8` 选中且无身份图标匹配（`selectedCharacters`/`characterMatches` 空）；同一 processor 连馈 `269→270` 因去抖为 `WAITING_FOR_STABILITY` 且 `visibleCharacters` 空；
  - 会话层入口流：`Batch2SessionFixture` 逐帧馈 `00→09`（`entryPhaseComplete=false`），断言每帧 1 个动作与 `lastActionLabel`（「打开黎明界迷宫」→「点击出发」→「选择台服公会「美食殿堂」并进入出发确认」→「确认台服难度 6 出发（消耗 1 张迷宫通行证）」→「关闭台服出发奖励界面」→「选择初始角色1/3（available_row_1_1）」→「邀请三个初始角色」→「关闭角色加入结果」），`09` 后 `running=false` 且 message 含「已完成随机三角色开局并进入节点选择」。
- **录制文件名与画面错位**（写测试时的取证，已按实际画面引用）：`04_depart_reward.png` 实为 `NODE_MAP_VIEW` 0.874（淡入）；`05_role_select.png` 实为 `TW_DEPART_REWARD` 1.000；`07_role_3picked.png` 实为已选三人的 `INITIAL_CHARACTER_SELECTION`；`269_area5_shop_after_buy.png` 实为空选人页、`270_area5_healer_picked.png` 为选中 `available_row_1_8` 的选人页。
- **测试**：`:core:test --tests "*TwD6RunOfflineTest*"` → BUILD SUCCESSFUL（8/8，0 skipped，38 s）；广回归（`TwD6RunOfflineTest` + `TwEntryTemplateRegressionTest` + `TwEntrySessionFlowTest` + `LabyrinthShopCategoryResolutionTest` + `LabyrinthBattleFailure*` + `SessionExpiryFrameTrackerTest` + `VisionRedundancyHardeningTest` + `LabyrinthEventRecognitionTest` + `ResourcePacksTest` + `LabyrinthShopItemTextTest` + `LabyrinthShopRefreshDialogTest` 共 13 个测试类）→ BUILD SUCCESSFUL，110 条，1 skipped（`LabyrinthBattleFailureTwoButtonLayoutTest` 的既有缺帧用例）。

### 6.9 难度 7 入口支持与会话层实机入口流（2026-12-26）

- **背景**：实机难度按测试铁律统一为 7（`docs/d7-playbook.md` §1），但台服入口 planner 原先只认难度 6（模板只有 SIX/NINE），在 `TW_GUILD_SELECTION` 只能安全 `Wait`（0 票消耗）。本轮补齐难度 7。
- **新模板**（`tools/crop_tw_templates.py` 的 `NEW_TEMPLATES` / `NEW_CROPS`，已执行并刷新 `vision.json` / `manifest.json`）：
  - `tw_entry/tw_guild_difficulty_seven.png`：裁自 `docs/captures/2026-12-26/285_after_change.png` ROI `(1676,64,28,36)`（右上难度徽章）；
  - `tw_entry/tw_depart_difficulty_seven.png`：裁自 `docs/captures/2026-12-26/334_confirm.png` ROI `(811,939,25,28)`（出发确认框难度徽章）；
  - 新锚点 `EntryAnchorId.TW_GUILD_DIFFICULTY_SEVEN`（`entry.tw_guild.difficulty_seven`）/ `TW_DEPART_DIFFICULTY_SEVEN`（`entry.tw_depart.difficulty_seven`）加入 `optional`、`DEFINITIONS` 与 `OPTIONAL_TEMPLATE_PATHS`。
- **数字实测（探针）**：公会页 D6 `six=1.0 / seven=0.0985 / nine=0.8276`；D7（285 与实机）`seven=1.0 / six=0.0985 / nine=0.1627`；D9 `nine=1.0 / six=0.8276 / seven=0.1627`。出发确认框 D6 `six=1.0 / nine=0.862 / seven=0.248`；D7（334/321）`seven=1.0 / six=0.248 / nine=0.225`；D9 `nine=1.0 / six=0.862 / seven=0.225`。阈值 `TW_DIFFICULTY_MIN_SCORE=0.90` + `TW_DIFFICULTY_LEAD_MARGIN=0.08`。
- **planner**（`LabyrinthEntryActionPlanner`）：`twDifficultyConfirmed(six, seven, nine): Int?` 先判 7 再判 6，领先其它数字模板不足 0.08 即歧义 `Wait`；出发 label 动态为「确认台服难度 $difficulty 出发（消耗 1 张迷宫通行证）」；Wait 文案改「6 或 7」。
- **tw-sonet 无身份选人装配（已废弃，见 §6.11）**：原 `DesktopAppGraph` 传 `requireConfiguredOpeningRoster = ResourcePacks.activeId != ResourcePacks.TW_SONET`，且 `LabyrinthEntryRecognitionSession.createActionPlanner()` 里 `guildId = validatedRoute?.guildId.takeUnless { ResourcePacks.activeId == ResourcePacks.TW_SONET }`（当时误以为台服资源包无角色图标，保持 `openingRosterPolicy=null` 让无身份选人分支兜底）。2026-12-26 已移除 TW 特判，改为按公会配置抓人并提供 master 存在性过滤（§6.11）。
- **测试**：`TwEntryTemplateRegressionTest` 加 D6/D7/D9 数字契约（285、334、321）；`LabyrinthEntryActionPlannerTest` 加 D7 公会/出发用例与 7/9 歧义 `Wait`；`TwEntrySessionFlowTest` 改用 D7 真实帧 285/334。定向 4 个测试类（`TwEntryTemplateRegressionTest`、`TwEntrySessionFlowTest`、`LabyrinthEntryActionPlannerTest`、`TwD6RunOfflineTest`）+ `:app:compileKotlin` → BUILD SUCCESSFUL。
- **会话层实机验证**（`LabyrinthEntryRecognitionSession` + adb 截屏逐帧喂入 + adb 点击，1920×1080，难度 7）：大厅 `持有通行證 94/99` → 「点击出发」→ `TW_GUILD_SELECTION`（D7，conf 1.000）→ 横滑回开头 4 次 → 「选择台服公会「美食殿堂」并进入出发确认」→ `TW_DEPART_CONFIRMATION`（D7）→「确认台服难度 7 出发（消耗 1 张迷宫通行证）」（94→93）→ `TW_DEPART_REWARD` →「关闭台服出发奖励界面」→ 无身份选人 3/3（`available_row_1_1/1_2/1_3`）→「邀请三个初始角色」→ `CHARACTER_JOINED` →「关闭角色加入结果」→ `NODE_SELECTION`，session message「已完成随机三角色开局并进入节点选择」（7 次动作）。随后「撤退（無獎勵）」→ 結束確認「將不獲得獎勵並結束。」+「迷宮通行證 93 ▶ 94」+红字「❗將會退還迷宮通行證。」（`RETREAT_REFUND` conf 0.897，二次新帧复核）→ OK → 大厅 `94/99`（票数闭环 94→93→94）。
- **遗留观察**：① 过渡淡入帧会重复点按（「打开黎明界迷宫」「关闭台服出发奖励界面」各触发两次；后者第二次落在选人页但未造成误点，前者落点 (1755,665) 在大厅图上为「獎勵一覽」）；② 公会横滑 4 次用尽提示「未能定位」后靠兜底坐标 (287,843) 命中首站「美食殿堂」，滑动到位后 `TW_GUILD_GOURMET_NAME` 仍低于 0.70 的原因未查。

### 6.10 台服冷启动：开屏 → 标题 → 账号绑定「稍後」→ 加载 → 公告 → 主页（2026-12-26）

- **背景**：入口流验证此前都从大厅/主页开始；本轮从 `am force-stop` + `am start` 冷启动台服（模拟器内已手动开好加速器，包名 `tw.sonet.princessconnect/jp.co.cygames.activity.OverrideUnityActivity`），补齐开屏白屏/动画、标题点按、账号绑定询问、启动加载、主页过渡与公告拦截。
- **画面序列（1920×1080 实测）**：黑/白屏 + Cygames 开屏（右下 `Now Loading...`）→ 标题页（logo + 底部 `Touch To Start` + 左上 選單/資料連動/登出 + 右下 Ver/伺服器；**背景场景每局随机轮换**）→ 点中心 → 右上 `CONNECTING` + 「帳號綁定設定」弹窗（「稍後」在左 (693,711)-(789,770)、蓝色「帳號綁定」在右，绝不能点）→ 「遊戲啟動中 12.50%」进度条 → 黑底 `CONNECTING` + 漫画剪影 + `Now Loading` → 主页过渡帧（仅底部导航+立绘）→ 「公告」弹窗（`關閉`）→ 主页（主頁/角色/強化/劇情/冒險/公會小屋/轉蛋/選單）。
- **模板/几何（`tools/crop_tw_templates.py` 第五批 + `LabyrinthEntryFrameProcessor.DEFINITIONS`）**：新增 6 个台服 standard ROI（`TITLE_LOGO` (445,640,1030,315)、`TITLE_TAP_PROMPT` (764,980,392,54)、`LOADING_NOTICE_STANDARD` (808,990,164,42)、`LOADING_PROGRESS` (534,1030,64,28) 只框进度条左端固定圆角避开百分比变化、`DATA_CONNECTING` (1495,42,380,64)、`LOADING_INDICATOR` (1524,956,302,64) 避开剪影与动画尾点），`HOME_LEVEL` 与公告头/关闭沿用现有几何仅重裁模板；`TITLE_TAP_PROMPT` 取中性暖色场景（`cold_title_scene2.png`）并收紧到文字本身，使三种随机场景梯度与亮度相关均为正（0.70/0.98/1.0；此前白天场景模板在夜晚场景被 `score()` 的 `min < 0.0` 归零）。
- **Analyzer 繁体规则**（`LabyrinthEntryRedundancyAnalyzer`，不改 `normalizeText`，各表追加繁体项）：
  - 新增 `ACCOUNT_BIND_PROMPT`：全文含「帳號綁定」→ 在 y 540..980 找「稍後」，点它拒绝绑定；找不到则 `BLOCKED_DANGEROUS` 交人工；`綁定`/`帳號綁定`/`稍後綁定` 进禁用按钮表。
  - 新增 `APK_UPDATE_REQUIRED`：含「前往應用程式商店/更新客戶端/請更新至/APPSTORE/GOOGLEPLAY」等强提示且存在商店/更新动作按钮（或「版本」+「更新/升級」+按钮）→ 只提示「检测到需要更新客户端APK，请人工更新后重试」，不自动点击；无按钮时回落到 `SCREEN_HARD_VETO`。公告正文出现「版本/更新/更新情報」+`關閉` 不误判。
  - 补充繁体：下载弹窗/无语音/进度/重试、跳过剧情、兰德索尔杯、关闭/领取、底部导航（主頁/劇情/公會小屋/扭蛋/選單/冒險）、消费/登出等。
- **Planner**（`LabyrinthEntryActionPlanner`）：`ACCOUNT_BIND_PROMPT` 加入 `PRE_LABYRINTH_REDUNDANCY_KINDS`（自身即证明处于登录流程）与 `ALWAYS_INTERCEPT_OVERLAY_KINDS`（叠在标题/加载已知页也先点「稍後」）；`APK_UPDATE_REQUIRED` 加入 `WAIT_ONLY_OVERLAY_KINDS`（任何状态只 `Wait` 并记入最近阻塞原因，总超时 Stop 文案带「人工更新」提示）。
- **单测**：`LabyrinthEntryRedundancyRecognitionTest`（绑定弹窗点「稍後」/缺「稍後」转人工、繁体 APK 与公告不误判、繁体下载/无语音/进度/重试、底部导航与标题/加载/NowLoading 均不可点）与 `LabyrinthEntryActionPlannerTest`（UNKNOWN/标题叠弹窗点「稍後」、新建 planner 中途见绑定也能拒绝、APK 更新各页仅 Wait 且超时带人工更新）；`*LabyrinthEntry*` 全通过。
- **冷启动实机（临时 live 探针，提交前已删）**：force-stop → am start 约 1.4s 黑屏 `Wait`（未盲点）→ 11.7s `TITLE_WAITING_TAP` 0.915 点 `Touch To Start` (960,1007) → 14.5s 绑定弹窗点「稍後」(741,739.5)（同目标第二次点 (733,746.5) 仍落在「稍後」）→ 17.1s `GAME_LOADING_PROGRESS` 0.636（0.00%）`Wait` → 25.2s `PRE_HOME_DATA_LOADING` 0.929 `Wait` → 27.8s 漫画过渡帧 `UNKNOWN` 单次 `PRE_ANNOUNCEMENT_CONTINUE` 点中心跳过 → 29.7s `HOME_ANNOUNCEMENT` 0.979 关公告 (968,961.5) → 31.4s `HOME` 1.000 点「冒險」→ 34.9s `ADVENTURE` → 黎明界大厅 `DAWN_REALM_HOME_IDLE` 点「出發」→ 37s 后到达台服难度/公会选择页（`請選擇要同行的公會`）因探针 120s 总超时 `Stop`；停在该页未开始任何对局、未消耗通行证。本次运行未出现下载新资料弹窗与 APK 更新弹窗（相关规则为预留）。
- **观察**：绑定弹窗在 1.2s 间隔下会连点两次「稍後」（同一按钮、无害）；主页首帧因 OCR 底部导航已满足 `BOTTOM_NAV_ADVENTURE` 但 `attemptsForState=0` 仍走 `OPEN_ADVENTURE` 锚点点「冒險」，行为正确。

### 6.11 开局身份识别 wired 回归与 14 公会推荐抓人（2026-12-26）

- **背景**：按「先打通身份、再谈推荐；先规则、后 NN」推进。此前 §6.4 误判台服缺图标模板，实为诊断探针未注入 `LabyrinthCharacterIconMatcher`；生产 `DesktopLabyrinthEntryFrameProcessor.create` 本就通过 `LabyrinthBattleTeamTemplateLoader(context).loadMatcher(characterAttributes)` 注入图标匹配器。
- **wired 回归**（`TwEntryTemplateRegressionTest` 新增 `opening roster cards keep trusted identities with the taiwan icon templates`）：
  - 按生产同款装配（tw-sonet `icons.json` + `characters.landosolroster.json` + `labyrinth-role-decision.json` 属性 → `LabyrinthBattleTeamRecognizer(requiredStableFrames = 1)`）处理 `49_role_select.png`：18 槽 `trusted=true`、conf ≥ 0.35，槽序 id 为 `1060,1078,1272,1120,1211,1059,1076,1119,1155,1253,1058,1075,1118,1279,1210,1064,1351,1207`。
  - 用该识别结果喂 `LabyrinthEntryActionPlanner`（公会 1 美食殿堂）：依次点 `1059 可可萝` / `1118 贪吃佩可(新年)` / `1119 可可萝(新年)`，tap 点落在对应卡片 rect 内。
  - `50_role_3picked.png`：18 槽仍可信，已选槽 `available_row_1_1/1_2/1_3` 身份 `1060/1078/1272` 且 `trusted=true`。
  - 保留原 identity-less 用例（无图标匹配器时退化为布局驱动）作为兜底语义。
- **14 公会推荐重排**（`LabyrinthOpeningRosterCatalog`）：1–14 全部换成 `docs/lab-guild-start.md` 的 GameWith 推荐（1–10 重排、11–14 不变），42 个推荐角色在 `tw-sonet` 的 master（4 位 `characterId`）/icons/roster 均存在；`LabyrinthMasterCatalogDataTest` 新增 `every shipped opening pick exists in the taiwan master catalog` 守卫。
- **台服可用性过滤**：`LabyrinthOpeningRosterCatalog.configFor/policyFor` 新增 `availableCharacterIds: Set<String>?`，按槽过滤候选（跳过未实装/超前日服角色；同槽后续候选回退；空槽由策略报 `Missing` 且不随机补位；全部候选被滤空返回 `null`）。`LabyrinthEntryRecognitionSession` 新增 `openingRosterAvailableCharacterIds` 参数并透传到 `configureOpeningRoster`；`DesktopAppGraph` 用 `LabyrinthMasterCatalogDataLoader(context).load()` 的 `Ready` 目录取 `units.map { it.characterId }.toSet()` 作为可用集合。
- **移除 TW 特判**：`LabyrinthEntryRecognitionSession.createActionPlanner()` 改为 `guildId = validatedRoute?.guildId`；`DesktopAppGraph` 的 `requireConfiguredOpeningRoster` 固定为 `true`（未配置公会策略时 `Wait` 而非随机选人）。
- **测试**：定向运行 `TwEntryTemplateRegressionTest`、`LabyrinthOpeningRosterOverrideTest`、`LabyrinthMasterCatalogDataTest`、`LabyrinthEntryActionPlannerTest`、`TwEntrySessionFlowTest`、`LabyrinthRoutePolicyTest`、`LabyrinthConfigImportPlanTest`、`LabyrinthDecisionPolicyTest`、`LabyrinthEntryRecognitionSessionTest` 与 `:app:compileKotlin` 全部通过。
- **待做**：~~正式会话 `DK_RESOURCE_PACK=tw-sonet` 的实机开局确认~~（2026-12-26 已在难度 7 单局完成实机验证与退票闭环，见 §6.13；开局 14 公会流程与 P3 运行时验证均已跑通）；1701 冲突与繁中角色名维护已在 §6.12 完成。

### 6.12 台服规则评分档补齐：GameWith 快照 + TW master 技能文本派生（P3，2026-12-26）

- **背景**：`tw-sonet/labyrinth-role-decision.json` 起步是 CN `database-v2` 档案（300 条）加 62 条 `unavailable`；其中 35 个在 TW master/catalog 存在的角色 `userScore` 为 null，三选一/事件/商店选人/编队推荐只能拿到不完整档案或空分。另有 `1371 妮诺(夏日)` 有 `database-v2` 模型但无评分、`1403 媞雅` 完全没有档案、`1701` 与 CN 限定「环奈」撞 id（TW master `170101` 是「吉塔」= 1057 的换装）、`4031 骷髅` 在 TW master 无技能文本。
- **新增工具**（`assistant/tools/tw-role-decision/`）：
  - `gamewith-92923.json`：GameWith 全キャラ評価一覧快照（`https://gamewith.jp/pricone-re/article/show/92923`，capturedAt 2026-12-26，358 行，每行 `name/kind/score`，0–10 分）。
  - `apply_tw_role_decision.py`：`--dry-run --report <path>` 输出逐角色审计；正式运行重写 `tw-sonet/labyrinth-role-decision.json`（保持 CRLF、两空格缩进、`characters` 按字符串 id 升序，`source`/`scoring`/`roleChoice`/`teamPlan` 原样保留，schema 不增键）。默认读本地 `.cache/master_tw.mdb`（不入库，`--master` 可覆盖）。
- **名称匹配**（GameWith 行 → 角色 id）：NFKC + `覇→霸` + 去除空格/全角空格/`・‧·•∙‥＝=＆&`；候选取自 roster 的 `name`/`officialName`/`aliases` 与 catalog 全部 unit 名；`GAMEWITH_NAME_OVERRIDES` 补 2 个：`1403→ティア`（roster 无 1403）、`1701→ジータ`（与 1057 同一 roster 条目）。除 `4031`（无 GameWith 行）外 36 个目标全部命中。
- **评分映射**：GameWith 0–10 → CN `userScore` 0–100 用保序回归（PAVA）在 308 个同时有 GameWith 与 CN workbook 评分的角色上标定（MAE 11.76；原始分数锚点 12.21），写死为 `GAMEWITH_TO_USER_SCORE`（tenths 键）：60→43.3；65/70/75→45.7；80→46.1；81–85→49.6；86–90→56.3；91/92→61.4；93→63.3；94→72.2；95/96→86.7；97→91.7；98/99→93.4；100→100.0。命中时写 `userScore` 与 `userRatingCount = 1`（语义：1 个 GameWith 来源，不是玩家票数）。
- **TW master 三表定位**（不依赖混淆表名/列名）：`unit`（`v1_ed1b5231…`，453 行 25 列，pk 列 6）、`unit_skill`（`v1_4565ab78a142…`，2725 行 37 列全 INTEGER，pk = unit_id=characterId×100+1，行内 1e6–1e8 为 skill_id）、`skill`（`v1_ed3c6068334b…`，7800 行 48 列，pk 列 35，描述 TEXT 列 30）。`unit` 表按 12 个已知 unit 锚点命中定位；技能表按 unit_skill 抽出的技能 id 命中率定位；atk/position 列用现成 300 个 `database-v2` 档案（unit id）做列打分（atk 列 16：1 物理/2 魔法；pos 列 13/搜索宽度；命中数 ≥100 且同列不同才接受）。TW master unit 表存在但不在 TW catalog 的 7 个单位（1102、1234、1913、1914、1916、1917、9000）不处理。
- **繁中技能文本派生规则**：NFKC + 组合词展开（`物理與/、魔法攻擊力`→`物理攻擊力與/、魔法攻擊力`，防禦力同理）；按 `[。\n]` 分句并归属 ally（我方/成員/友方）/ enemy（敵人/敵方），同句都含时按 `[;；,，]` 切分继承，都无则丢弃；幅度 極大幅/特大幅=95、大幅=82、中幅=64、小幅=42、缺省 55；治疗 `(幅度)?恢復…HP`（跳过「持續」）；回复 `持續恢復…HP` 或 `回復…HP的領域`=68；护盾 75（護盾/傷害無效/攻擊無效/吸收物理|魔法/減少…受到的物理|魔法傷害）；控制 78（`CONTROL_RE`，排除匹配前 8 字上下文含 自身/我方/免疫/無效 —— 1390 镜华(哥德)「自身便會陷入長時間的混亂狀態」是自伤，不计）；持续伤害 82（`使/賦予/施加`+毒/詛咒/火傷/聖淨之光等，且非【】内物）；挑釁 82；AOE 82（`敵方全體/範圍內的敵人/所有敵人` + `造成/追加`，排除 `降低敵方全體造成的…傷害`）；单体 82（1名敵人/最遠的敵人等 + 24 字内有 `造成/追加…傷害`）；爆发 82（極大幅/特大幅…物理|魔法傷害）；`physical/magicDamagePotential = round(min(100, userScore × 職階係數 × (0.72 + min(hits,4)×0.08)))`，只算 atk_type 对应系，另一系 0（系数：攻击者 1.00、破防者 0.82、减益者 0.68、增幅者 0.48、增益者 0.45、掩护者 0.32、治疗者 0.22）；`bossMechanismValue = max(物/魔防下降, 物/魔攻下降, 挑釁 72)`；`pureTank = 72`（掩护者且 max(pot)<40）；`pureHealer = 72`（治疗者且 max(pot)<35）；`reliableVanguard = min(100, max(58, universalSurvival, selfSustain))`（position ≤300 且 掩护者/挑釁/自身防禦力提升）；`support` 5 项（physicalOffense/magicOffense/universalOffense/universalSurvival/control）+ `functions` 15 基础键 + 非零 `dot/taunt/shield/burstDamage`（float）。
- **写回结果**（`characters` 362 → 363）：
  - 34 个 `unavailable` 目标获得完整派生档案（1357–1365、1369、1374、1376、1379–1383、1387–1403）：`damageType/position` 来自 TW master（`database-fact`），`attribute/roleClass` 仅填空值且标 `database-fact`（保留原有 `excel-fact`），`dataConfidence.support = "skill-text-fallback"`，`modelStatus` 维持 `unavailable`（不伪造 database-vN），potentials 为整型，strict-ready。**1379 璃乃(新年)** 由 TW master 定为 `MAGIC`（原 damageType 空）；**1390 镜华(哥德)** control=0（修复自伤假阳性后）。
  - **1403 媞雅** 新增（排序位于 1402 与 1701 之间）：`WATER/减益者/MAGIC/744`，GameWith 10.0 → `userScore 100.0`，`count 1`，`dataConfidence` 全 `database-fact` + support fallback，strict-ready。
  - **1701** 由「环奈」改写为吉塔：`displayName 吉塔`、`LIGHT/增幅者/PHYSICAL/245`，GameWith ジータ 7.0 → `45.7`，`count 1`；functions 重算并去掉旧 `wideAoeCoverage`。
  - **4031 骷髅**：无 GameWith 行、无技能文本，只补 master facts（`DARK/破防者/PHYSICAL/300`，`dataConfidence` 4 项 `database-fact` + `support "missing"`），`userScore` 保持 null、potentials/support/functions 保持 null，非 strict-ready。
  - **1371 妮诺(夏日)**：`database-v2` 模型仅补 `userScore 61.4 / userRatingCount 1`，其他字段不动。
  - 16 个不在 TW master/catalog 的角色（1000、1072、1073、1102、1234、1702、1907、1909、1910、1911、1913、1914、1916、1917、1919、9000）保持空白。
- **测试**：
  - `LabyrinthMasterCatalogDataTest` 第二用例更新为 `shared=347 / blank=16`，并锁定 1399–1402 的 master/catalog 一致性、1701 吉塔、1403 媞雅、4031 无评分且非 strict-ready、1371 只补分、1379 MAGIC，以及 35 个派生档案（34 个 + 1701）全部 `skill-text-fallback` 且 strict-ready。
  - 新增 `TwRoleDecisionRuntimeTest`（4 条）：直接解析 `tw-sonet/labyrinth-role-decision.json` 建 runtime，覆盖三选一（1403 100.0 > 1365 86.7 > 1701 45.7 → 媞雅，无「资料不完整」提示）、自由选角（1403 最高分且按钮矩形落在卡片内）、事件固定分支（1107 石板 → 11073）、编队推荐（10 个派生角色 → 5 人队且成员均来自名单）。
  - 定向测试：`LabyrinthMasterCatalogDataTest`、`LabyrinthRoleDecisionDataTest`、`ResourcePacksTest`、`TwEntrySessionFlowTest`、`TwEntryTemplateRegressionTest`、`TwD6RunOfflineTest`、`TwRoleDecisionRuntimeTest` 全部通过（`TwEntryTemplateRegressionTest` 同时重新解析了新档案）。

### 6.13 实机 D7 单局验证 P3 运行时：编队推荐、三选一、事件战斗、断线恢复与退票闭环（2026-12-26）

- **方式**：`tw-sonet` 资源包 + 生产识别/规划器，经临时探针（提交前已删）对实机关键帧逐帧跑 `LabyrinthEntryFrameProcessor` → `LabyrinthBattleTeamSelectionPlanner` / `LabyrinthRoleRewardChoicePlanner`；实机操作由人工按探针计划逐步点击，1920×1080，MuMu 12 `emulator-5554`。本局为已授权难度 7 对局（消耗 1 张通行证，结束时走「撤退（無獎勵）」退票）。证据目录：`docs/captures/2026-12-26/p3_live/`（本地 01–32 编号帧 + `analyze_report.txt`，不入库）。
- **4 人编队选人逐帧（03–07 帧）**：角色池 4 人（1059 可可萝 / 1122 香澄（魔法少女） / 1119 可可萝（新年） / 1118 佩可莉姆（新年））。
  - 03 帧（編組頁刚进入，成员条空）：`battleTeamSelection state=STABLE visible=4 selected=0`；`teamRecommendation READY members=1119,1118,1028,1059,1122 vanguard=1119 score=48.21 damage=混合`（「光3人+16%；物理占比89%」，因 1028 属于未获得名单，推荐表按跳过未获得处理，实选 4 人）；plan `currentlySelected=[] needSelect=[1119,1118,1028,1059,1122]`。
  - 04 帧（点选 1119 后）：`selectedStrip current_member_5 id=1119 conf=0.760`；plan `currentlySelected=[1119] needSelect=[1118,1059,1122]`。
  - 05 帧（+1118）：成员条 `1118(0.788) / 1119(0.747)`；plan `needSelect=[1059,1122]`。
  - 06 帧（+1059）：成员条 `1059(0.802) / 1118(0.783) / 1119(0.760)`；plan `needSelect=[1122]`。
  - 07 帧（+1122）：成员条 `1122(0.701) / 1059(0.802) / 1118(0.783) / 1119(0.760)`；`teamReady=true readyToExecute=true needSelect=[]`，overlay「自动编组：保持4 · 取消0 · 选择0 / 第一队已与推荐一致；下一步开始战斗」。
  - 可见卡 `visible.selected` 金勾识别在 03–07 帧不稳定（误报 true 与漏报 false 并存），但成员条 `selectedCharacters` 权威且 plan 每帧与实际成员集合一致。
- **4 人实战**：按计划顺序实点 1119 → 1118 → 1059 → 1122（槽位逐次前移插入，最末槽5=1119，非按推荐列表顺序），战力 118069 → 245922 → 375867 → 499237；点「戰鬥開始」(1700,905) 进战斗，快进后 WIN（蓝球×999 + 宝箱）。
- **三选一 #1（08 帧，`role_reward`）**：画面为 咲戀(1028, 星6) / 祈梨（新年）(1283, 星3) / 伊緒(1018, 星6)。
  - `state=INITIAL_CHARACTER_SELECTION conf=1.000`，`characterMatches roleRewardPage=true`。
  - 左 1028 咲戀 conf 0.707 rival 0.265 `trusted=true safe=true`；中 1283 祈梨（新年） conf 0.695 rival 0.338 `safe=true`；右被误识为 1014 香澄 conf 0.462 rival 0.048 `trusted=true safe=false`（画面实为 1018 伊緒）。
  - `roleRewardDecision SELECT id=1028 name=咲恋 actionSafe=true buttonRect=(260,810,290,155)`（点 (405,887)），explanation「…第一队保持当前池最优组合, 属性增伤：光3人+16%, 玩家评分覆盖100%，有效权重70%, 综合边际评分47.29，高于祈梨(新年)的28.49」，`safetyNote=role_reward_right头像未达到安全线，已忽略该卡并在剩余2个可靠候选中选择`。
  - 实点左「選擇」→ 弹窗「咲戀成為了你的夥伴。」→ 关闭 → 回地图（角色 4→5、迷宮遺物 2）。
- **断线恢复（实机意外）**：点「戰鬥開始」出现游戏弹窗「發生了網路連線上的錯誤。錯誤代碼：1-2-0」→ 点「前往標題」(960,741) → 重新 `Touch To Start` → 绑定弹窗「稍後」(740,741) → 公告「關閉」(960,956) → 大厅「出發」卡片仍标「挑戰中」、持有通行證 93/99 → 点「出發」(1190,420) 恢复回到「編組隊伍」页且对局进度保留，但**编组选人状态重置**（成员条空、战力 0、勾选清空；角色池仍 4 人）。重新按计划点选 4 人后正常进战斗。
- **斗技场 EVENT 与 5 人编队（09、10 帧）**：
  - 09 帧（斗技场事件页「發現了魔物們聚集的競技場！」两分支 NORMAL/EXTREME）：`state=EVENT_CHOICE conf=0.998`；探针未装配事件 OCR resolver，`eventChoiceSelection=null`，按 `LabyrinthEventChoicePlanner` 对 `arena`（`LabyrinthArenaEvent.ID`）未配置分支时的回退规则选 slot 最小（左 NORMAL，点 (675,892)）→ 战斗预览「戰鬥格子（NORMAL）」3 只 Lv.420 →「進行挑戰」(1680,910)。
  - 10 帧（加入咲戀后再进編組，5 人池）：`battleTeamSelection visible=5 selected=4`；5 卡全部 trusted：1059 0.583 / 1028 咲戀 0.774 / 1122 0.475 / 1119 0.446 / 1118 0.508；成员条保留上一场 4 人 `1122(0.624)/1059(0.745)/1118(0.742)/1119(0.688)`（槽2..5，战力 499237）。
  - `teamRecommendation READY members=1119,1118,1028,1059,1122 vanguard=1119 score=48.21`；plan `teamReady=false readyToExecute=true currentlySelected=[1122,1059,1118,1119] needSelect=[1028]`，`selectTarget 1028:咲恋 rect=(334,244,195,195) conf=0.774`（点 (432,341)），overlay「自动编组：保持4 · 取消0 · 选择1 / 计划点击：选咲恋」。
  - 实点咲戀 (432,341) → 5 人满（槽1=1122、槽2=1059、槽3=1028、槽4=1118、槽5=1119，總戰力 629800；新选角色插入中间，集合与推荐一致）→ 5 人战斗 WIN → 蓝球×918。
- **三选一 #2（11 帧）**：画面为 雪（大江戸）(1176) / 美空（夏日）(1312) / 克莉絲提娜（始源）(1339)。
  - 三卡全部 `safe=true`：1176 conf 0.655 rival 0.253；1312 conf 0.682 rival 0.309；1339（roster 名 克莉丝提娜（阿尔法）） conf 0.601 rival 0.248。
  - `roleRewardDecision SELECT id=1339 name=克莉丝提娜(始源) actionSafe=true buttonRect=(1370,810,290,155)`（点 (1515,887)），explanation「…玩家评分覆盖100%，有效权重70%, 综合边际评分84.34，高于美空(夏日)的59.17」，`safetyNote=null`。
  - 实点右「選擇」→「克莉絲提娜（始源）成為了你的夥伴」→「取得道具：始源虛幣×200」→ 地图角色 5→6。
- **退票闭环**：地图点「撤退（無獎勵）」(1370,990) →「結束確認」弹窗显示「迷宮通行證 93 ▶ 94 / 將會退還迷宮通行證」→ OK (1182,742) → 大厅 94/99、累計 10,919,690 未变、「挑戰中」消失。
- **发现/观察项（均未改生产代码）**：
  - 开局即持有 4 名角色（额外 1122 香澄（魔法少女），地图 HUD「角色 4」），来源未确认（开局三选一之外的赠送位/本次会话规则待后续核对）。
  - 6 星头像 1018 伊緒在三选一被误识为 1014 香澄（同暗属魔法；roster 1014=霞/香澄、1018=伊绪；`icons.json` 与 `labyrinth-role-decision.json` 中 1014/1018 模板均存在，1018 有 variant 11/31/61，根因待查）；安全线按设计将 conf 0.462 / rival 0.048 的卡片拦下并落到次优可靠候选，行为正确。
  - 名称差异：识别 roster 名（佩可莉姆（新年）/香澄（魔法少女）/克莉丝提娜（阿尔法））与 profile `displayName`（贪吃佩可(新年)/霞(魔法少女)/克莉丝提娜(始源)）不同，按 id 对齐即可。
  - 选人界面新选角色从左侧插入已有成员串（非追加末尾），推荐列表顺序与成员条槽序不必逐位一致，集合一致即可。
  - `visibleCharacters.selected` 金勾检测不稳定（04–07、10 帧误报与漏报并存），当前决定仅用成员条 `selectedCharacters`；潜在影响依赖 `!selected` 过滤的自由选角路径（`decideFreeVisibleRole`），后续需复核。
  - 断线（`1-2-0`）后对局可恢复（挑战中、票数不变）但编组选人状态重置；恢复后需重新按成员条执行编队计划。

### 6.14 实机 D7 问题修复：斗技场默认分支与三选一 6★ 头像几何回收（2026-12-27）

- **背景**：修复 §6.13 实机验证中暴露的两个行为问题（斗技场默认选 NORMAL、08 帧右卡 1018 伊緒被误识为 1014 香澄）。
- **斗技场事件默认策略**：`eventCustomizationEnabled=false` 时 `LabyrinthEventChoicePlanner` 对 `LabyrinthArenaEvent.ID` 不再按最小 slot 选左 NORMAL，而是与其他事件未配置分支时一致地默认选 `arena.extreme`（右 EXTREME；右按钮不可用时回退 `arena.normal`），explanation 写明「未开启事件自定义，默认选择极难分支（四区域统一）」。`LabyrinthEventChoicePlannerTest` 更新默认 disabled 断言并补右按钮不可用回退用例。
- **三选一 6★ 头像 1018 伊緒 → 1014 香澄根因**：08 帧右卡头像并非固定槽位对齐，而是被缩小并下移（OpenCV 实测约 208px@(1410,411)，槽位 240px@(1395,365)；全模板峰值 1018 在 (1399,393,232) 得 conf 0.788 / margin 0.203）。原 `refineMemberGeometry` 只尝试 ±1/±3px 内缩与平移，吸收不了约 4–12px 右移、28–36px 下移、3–13% 缩小；固定 crop 上 1018 排名靠后被 1014 压住（0.462/0.048）。
- **修复（`LabyrinthCharacterIconMatcher.refineRoleRewardGeometry` + `LabyrinthCharacterRecognizer`）**：
  - 新增仅三选一槽位启用的宽几何回收：在槽位附近做两级有界粗搜（4 档 scale × 5×7 位移 = 140 粗网格 → coarse top3 种子各 3×3×3 细邻域 → coarse top3 完整 `match()`），取完整评分最高者，且仅当其 confidence 严格高于初始匹配时替换；每个 crop 自带单 crop rival margin。
  - 未采用「跨 crop 按角色取最大再 reconcile」：实测错误对齐 crop 会让 1014 拿到 0.634、正确 1018 0.673 → 跨 crop margin 0.039 < 0.045 反被否决；单 crop 策略在峰值 (1399,393,232) 得 1018 0.788/0.203。
  - 不改安全线（全局 0.35/0.045、三选一强线 0.50/0.10）；`calibrateWholePortraitGeometry=true` 仅对 `ROLE_REWARD_ICON_SLOTS` 三个槽位生效，且只在 `refineMemberGeometry` 后仍低于 0.60 置信度或 0.12 margin 时触发，joined 槽位不付费。
- **实帧复测**：08 帧右卡恢复 `1018 伊緒 conf=0.7882 margin=0.2026 trusted=true variant=61`（左 1028 咲恋、中 1283 祈梨（新年）不变），整帧约 181ms（仅右槽触发扫描）；11 帧三卡已达 0.60/0.12 不触发扫描，结果不变（约 28ms）。
- **测试**：新增 `LabyrinthRoleRewardGeometryTest`（位移缩小回收至强线 / 对齐卡走未精炼快路径 / 空槽不臆造）；定向运行 `LabyrinthRoleRewardGeometryTest`、`LabyrinthCharacterIconGoldenTest`、`LabyrinthCharacterRecognitionTest`、`LabyrinthMemberGeometryTest`、`LabyrinthRoleRewardTextIdentityTest`、`VisionRedundancyHardeningTest`、`LabyrinthEventChoicePlannerTest`、`TwEntryTemplateRegressionTest`、`TwRoleDecisionRuntimeTest`、`LabyrinthRoleDecisionDataTest`、`LabyrinthCharacterIconMatcherLifetimeTest`、`LabyrinthRosterRestrictedIconMatchTest` 全部通过（golden 逐位哈希未受影响）。

### 6.15 实机 D6 问题修复：编队页 `visible.selected` 金勾检测（2026-12-27）

- **背景**：§6.13 实机中编队页 `visible.selected` 与成员条真值频繁不符（`decideFreeVisibleRole` 依赖该标记）。
- **实帧复现**（`.cache/live_p3/analyze` 03–07、10 共 6 帧、24 张 195×195 卡，truth 取成员条）：
  - 03（truth 无选中）旧检测器 4 张全报 true；04（仅 c3）全 true；05（c3/c4）c1/c2/c3 true、c4 false；06（c1/c3/c4）c1/c2/c3 true、c4 false；07（全 4 张）c1/c2 true、c3/c4 false；10（c1/c3/c4/c5）c1/c2/c3 true、c4/c5 false。
  - 真实金勾外观：粗大的橙黄对勾（填充 RGB≈(255,207–213,70–107)，hue 42–44°，sat 0.58–0.73，val 1.0；深棕描边 RGB≈(110,57,48)，少量白高光），位于卡片右上角，右臂被卡右边界截断；选中卡整体被压暗。
- **根因**：旧 `battleSelectedCheckmarkCoverage` 在右上区域（0.64w..1.04w × 0.02h..0.48h，步长 3）统计宽松 yellow（r>175,g>125,b<165,r-b>55）与 neutralWhite（r,g,b>215 且 spread<28），取 `min` 归一化（阈值 0.018/0.070、0.025/0.120，门槛 0.45）。未选卡因花色/浅色/金发拿到 yellow 0.12–0.42、white 0.10–0.26 → score 0.84–1.0 的 FP；真实金勾 yellow≈0.20 但 white 仅 0.053–0.081 → score 0.29–0.59 的 FN。
- **修复（`LabyrinthBattleTeamRecognition.battleSelectedCheckmarkCoverage` + `isBattleCheckmarkGold`）**：
  - 扫描区改为卡片右上 40%×52%（x≥0.60w、y<0.52h）逐像素；紧金色规则 `r≥235, g∈185..230, b≤135, g−b≥75, 15≤r−g≤75`（排除金发 (245,178,141) 与浅色高光）。
  - 4-连通域取最大块；质心约束 x∈[0.66,0.98]、y∈[0.16,0.48]（实帧质心 (0.838w,0.320h)）；按最大块面积占卡面积比例在 0.008..0.020 间线性归一化，仍以 `SELECTED_CHECKMARK_MIN_SCORE=0.45` 判定（约 510px@195 卡）。
  - 实帧选中块面积 1032–1050 px（卡面积 2.7%）、bbox≈133..194 × 46..82；未选卡最大连通域 ≤14 px（多为 0）。opening 页仍走 `isOpeningCardSelected`（白色序数圆徽），不受影响。
- **实帧复测**：6 帧 24 张卡 `isBattleCardSelected` 与成员条 truth 24/24 一致；选中卡 score=1.000（面积比饱和），未选卡 score=0.000。
- **测试**：`LabyrinthBattleTeamRecognitionTest` 既有金勾刷新用例改为真实版式金勾（粗对勾线、填色 0xffffd155、右上角被右边缘裁剪）；新增 `battle checkmark gold component distinguishes the marker from blonde artwork and pale flares`（真实金勾正例 / 金发+浅色负例 / 金色碎片负例 / 低位大金块质心门控负例）。定向运行 `LabyrinthBattleTeamRecognitionTest`、`TwD6RunOfflineTest`、`LabyrinthFreeRolePickerRegressionTest`、`LabyrinthRoleRewardGeometryTest`、`LabyrinthEventChoicePlannerTest`、`TwRoleDecisionRuntimeTest`、`TwEntryTemplateRegressionTest` 全部通过。

---


## 7. 参考资料（日服/台服/国服）

- 台服官方公告：
  - [【更新】新內容「黎明界迷宮」β版登場預告！](https://www.princessconnect.so-net.tw/news/newsDetail/3573)（2025-10-09）
  - [【更新】「黎明界迷宮」更新預告！（追加難度6–10）](https://www.facebook.com/SonetPCR/posts/1510375384449547/)（2026-09-15）
- 日服官方/攻略：
  - [「黎明界ラビリンス」アップデート決定！](https://priconne-redive.jp/news/36245/)（2026-04-30）
  - [GameWith【プリコネR】黎明界ラビリンスの攻略と報酬](https://gamewith.jp/pricone-re/article/show/485186)
  - [GameWith 難易度5攻略まとめ](https://gamewith.jp/pricone-re/article/show/503203)
  - [帝国華撃団 Wiki*：黎明界ラビリンス](https://wikiwiki.jp/yabaidesune/%E9%BB%8E%E6%98%8E%E7%95%8C%E3%83%A9%E3%83%93%E3%83%AA%E3%83%B3%E3%82%B9)（手動踏 EX 以上格子 vs 跳過收益、難度6以上スキップ）
  - [note: 黎明界ラビリンスβ攻略メモ(難易度5編)](https://note.com/amm_m_mma/n/nf4c644535e44)
- 国服/社区：
  - [NGA: 如何在黎明界获得更高的分数（ルピ = 剩余秒数）](https://bbs.nga.cn/read.php?tid=45849158)
  - [B站：新玩法「黎明界迷宫」内容分析](https://www.bilibili.com/read/cv42023727/)
  - [B站：黎明界迷宫难5低配首通](https://www.bilibili.com/video/BV1voTX68ESi/)
  - [B站：國服 Maa-PCR 黎明界](https://www.bilibili.com/video/BV1vbet6dE4H/)
  - [YouTube: 黎明界迷宮打法攻略（含 Google 試算表）](https://www.youtube.com/watch?v=DaLDd-V36kw)
- 自动化项目：
  - [Flysky701/LimingjieDesktop](https://github.com/Flysky701/LimingjieDesktop)（基线，commit b62699d）
  - [Flysky701/LimingjieNN](https://github.com/Flysky701/LimingjieNN)（双塔 ONNX 选队模型）
  - [wbero/limingjie-assistant](https://github.com/wbero/limingjie-assistant)
  - [SonderXiaoming/priconne-database](https://github.com/SonderXiaoming/priconne-database)
  - [LandosolRoster](https://github.com/Ice9Coffee/LandosolRoster)（角色 ID/名称/别名）
  - [cc004/autopcr](https://github.com/cc004/autopcr)

---

## 8. 环境与校验记录（2026-12-25）

| 组件 | 版本/路径 | 校验 |
| --- | --- | --- |
| Git | 2.56.1.windows.2 | winget 安装，哈希校验通过 |
| JDK (Temurin) | 21.0.13.1+2 | sha256 `bbebea14…4fbf2` 与 GitHub Releases API `digest` 一致；官方 zip 经本地代理下载 |
| Python | 3.12.10 → `%LOCALAPPDATA%\Programs\Python\Python312`（pip 25.0.1） | 华为云镜像 exe（26964224 B）与 python.org 官方文件 sha256 同为 `67b5635e…b95fb`；Authenticode 签名 Valid，CN=Python Software Foundation |
| rapidocr / onnxruntime | 3.10.1 / 1.32.0 | 经代理从 PyPI 安装（默认 tuna 源被阻断） |
| Gradle | 8.12.1（wrapper） | 华为云镜像 zip（136556486 B）sha256 `8d97a97984f6cbd2b85fe4c60a743440a347544bf18818048e611f5288d46c94` 与 `gradle-wrapper.properties` 固定值一致；`check` 通过 |

> 网络备忘：本机直连 GitHub 网页可通但 `objects.githubusercontent.com` 超时；PyPI 默认 tuna 源 403；使用本地代理 `http://127.0.0.1:8080` 可通。
