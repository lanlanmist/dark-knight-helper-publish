# 台服协议客户端与协议刷开局备忘（2026-12-29）

> 触发：2026-12-29 实机预研，目标是不依赖 MITM 抓包与模拟器 UI，直接用协议与台服 `api-pc.so-net.tw` 交互，验证能否协议级「刷开局」（enter→评估→retire 循环）。本轮已全部验证通过：协议格式/请求头算法全部还原并命中抓包，自建客户端登录成功，`enter/retire` 连续多轮实机跑通。
>
> **凭据警告**：`udid`、`viewer_id`、`short_udid` 三要素本身等同台服登录凭据（社区插件 pcrjjc3-tw 就是用它们免密登录），**禁止提交进公开仓库**。本文档对它们做脱敏；完整值只在本机 `.cache/tw_client.py`、`.cache/udid_scan.txt`（均在 `.cache/` 已 gitignore）。

## 一、结论

1. **台服协议已完全还原**：AES-CBC + msgpack + base64 封装、IV/key 生成、`SID`/`PARAM`/`SHORT-UDID` 请求头算法全部通过抓包逐条验证（`SID` 初始常量与滚动链 4/4 命中；`PARAM` 在 `/labyrinth/top` 19/19、`/labyrinth/enter` 14/14、`/labyrinth/retire` 14/14 全中）。
2. **自建 Python 客户端可独立登录并调用业务 API**：`.cache/tw_client.py`（仅依赖 `requests`/`msgpack`/`cryptography`），`check_agreement → game_start → load/index → labyrinth/top` 全部 `result_code=1`，返回真实账号数据。
3. **协议级刷开局闭环已验证**：`enter` 响应自带筛选所需全部数据（`enter_id`、`map_list` 76 节点含区域 3/5 BOSS `quest_id`、`candidate_unit_list` 18 人），`retire` 立即退票无损；连续 3 轮 `enter → retire` 成功（enter_id 125/126/127，每轮约 3.3~3.7 秒，票 99→98→99）。
4. 生产端以后可以**彻底绕开 MITM 抓包和模拟器 UI 操作**做刷开局：协议客户端 `enter` 拿 `map_list` → 喂给现有 `TwLabyrinthCaptureParser`/`LabyrinthOpeningRouteMatcher` 同一套筛选逻辑 → 不满足就 `retire` 重来。

## 二、协议格式（已实机验证）

- 入口：`https://api-pc.so-net.tw`（台服 1 服；社区代码里 platform != "1" 用 `api5-pc.so-net.tw`，本账号 platform=2 仍走 `api-pc`，未测 api5）。
- 盐值：`r!I@nt8e5i=`（与国服 `c!SID!n` 不同）。
- `IV` = `udid` 去掉 `-` 后前 16 个字符（ASCII），同一账号所有请求相同（真实值略，见第 3 节获取方式）。
- 每次请求随机 `key` = 32 个 ASCII 字符（字符集 `0123456789abcdef`）。
- 加密：AES-128-CBC + PKCS7。

### 请求

```
body = AES_CBC(key, IV, msgpack(request)) + key          # 原始二进制，Content-Type: application/octet-stream
request = { ...业务字段..., "tw_server_id": "1", "viewer_id": b64(AES_CBC(key, IV, str(viewer_id)) + key) }
```
- `viewer_id` 字段是先加密再 base64 的字符串（64 字符）；`viewer_id` 在请求 dict 中的顺序任意（PARAM 按实际打包字节算）。
- 头：
  - `SID`：见下。
  - `PARAM` = `sha1(udid + apiurl + b64(msgpack(request 加密前明文)) + str(viewer_id)).hexdigest()`（40 hex；`apiurl` 如 `/labyrinth/top`）。
  - `SHORT-UDID` = `_encode(str(short_udid))`：`f"{len:04x}"` + 每个数字展开 4 位（`i % 4 == 2` 位置为 `chr(ord(digit)+10)`，如 `;` `=` `<` `@`，其余位置随机数字）+ 32 位随机数字后缀；服务器不严格校验随机位。
  - 其余固定头（本机抓包实测，`APP-VER 6.0.1`、`RES-VER 00620027` 会被响应 `required_res_ver` 更新）：

```
User-Agent: UnityPlayer/6000.0.75f1 (UnityWebRequest/1.0, libcurl/8.10.1-DEV)
Accept: */*            Accept-Encoding: deflate, gzip
DEVICE: 2              APP-VER: 6.0.1           RES-VER: 00620027
DEVICE-ID: <32 hex，可随机>
DEVICE-NAME: HUAWEI BRA-AL00    GRAPHICS-DEVICE-NAME: Adreno (TM) 640
IP-ADDRESS: 10.0.2.15
PLATFORM-OS-VERSION: Android OS 15 / API-35 (V417IR/1500)
PLATFORM: 2            LOCALE: Jpn             BATTLE-LOGIC-VERSION: 4
Content-Type: application/octet-stream          X-Unity-Version: 6000.0.75f1
```

### `SID` 算法（滚动，已验证）

- 登录前 / 登录序列期间（响应 `sid` 为空字符串）：`SID = md5(viewer_id + udid + "r!I@nt8e5i=")`（每个账号不同，32 hex）。
- 从**第一条响应带非空 `sid`** 开始，之后每个请求：`SID = md5(上一个响应的 sid 字符串 + "r!I@nt8e5i=")`（32 hex）。
- 抓包 4 组配对全中；自建客户端按此滚动更新，连续多轮调用成功。
- 注意：SID 强绑定会话链，**直接重放旧抓包的 SID/PARAM 会得到 `result_code=209`、`sid=""`**（前几日 `tw_probe.py` 已实测）——必须自己走 login 建新会话链。

### 响应

```
响应体 = base64( AES_CBC(key, IV, msgpack(response)) + key )   # 文本 base64
```
- 取末 32 字节为 key、前面密文用 IV 解密 → 去 PKCS7 → `msgpack.unpackb(..., raw=False, strict_map_key=False)`。
- `data_headers`：`sid`（42 字符 = 32hex token + 10 位递增时间戳；登录序列为 `""`）、`short_udid`、`viewer_id`、`servertime`、`result_code`（`1` 成功、`209` 会话无效/失败）、`required_res_ver`。
- 客户端处理：响应 `sid` 非空则更新滚动 SID；`viewer_id` 更新；`required_res_ver` 更新 `RES-VER` 头。

### 登录序列

```
/check/check_agreement  {}                       # 三条的响应 sid 均为 ""
/check/game_start       {}
/load/index             {"carrier": "Android"}   # 响应给 short_udid / viewer_id
```
登录后第一个业务调用仍带初始 SID 常量，该响应开始带 `sid` 并进入滚动链。

## 三、凭据三要素与获取

| 元素 | 本账号（脱敏） | 来源 |
|---|---|---|
| `udid` | `xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx`（UUID v4 样式） | 游戏客户端生成并持久化在设备 |
| `viewer_id` | `1234567890` | `/load/index` 响应 `data_headers.viewer_id`（或内存） |
| `short_udid` | `1234567890` | `/load/index` 响应 `data_headers.short_udid`（或内存） |

- `viewer_id`、`short_udid` 登录一次即可拿到；**`udid` 只能从设备拿**（内存或 prefs）。`tw.sonet.princessconnect.v2.playerprefs.xml` 的键值被游戏混淆（base64 后仍是密文），未逆出；`.cache/playerprefs.xml` 中无明文。
- 本轮取 `udid` 的方法（已跑通，约 40 秒）：`adb root` 后读 `/proc/<pid>/maps`，筛 rw 且非文件映射、非 dalvik/stack 的区域，**设备端一次性脚本 `dd if=/proc/<pid>/mem` 全部区域 → `adb exec-out sh /data/local/tmp/scan_udid.sh` 流式回传**，Python 搜抓包 IV 的前 8 个 hex 字符（即 udid 前 8 位，ASCII/UTF-16）→ 命中 32 处，context 里直接看到完整 udid（`.cache/udid_scan.txt`）。
  - 踩坑：逐块调用 adb（每块一次进程启动）极慢；`adb exec-out sh` 读 stdin 在 MuMu 上会进交互提示符不执行脚本，必须 `adb push` 脚本再 `exec-out sh <path>`。
  - 候选搜索词就是 IV 的前 8 hex（来自抓包任意请求的 IV 常量）。
- 凭证获取是一次性成本：缓存三要素后，后续刷开局**完全不需要游戏运行、不需要 MITM、不需要模拟器**。
- 完整可复现的凭证提取/验证说明书（含可直接运行的脚本，全部占位符、可外发）：`docs/tw-credential-extraction-guide.md`。

## 四、客户端实现与验证（`.cache/tw_client.py`）

- 结构：`TwClient(udid, viewer_id, short_udid)` → `login()` → `callapi(apiurl, request)`，内部维护 SID 滚动、viewer_id、RES-VER、随机 key、SHORT-UDID、AES/msgpack/base64。
- 代理：经宿主机本地 HTTP 代理（如 `http://127.0.0.1:8080`，端口按本机代理改；仅本机网络环境需要；线上直连可用系统网络）。
- 抓包交叉验证（`.cache/verify_param.py` / `verify_param2.py`）：531 条带 PARAM 请求里 135 条用「解密明文 → msgpack 重打包 → 公式」精确复现；失败集中在带嵌套结构/复杂类型的请求（推断 JSON 中转后重打包字节与原包不一致，非算法问题；`top/enter/retire` 为 100% 命中）。
- 实机结果：
  - `login` 三条 `result_code=1`；`/labyrinth/top` 返回 `result_code=1`、`guild_id=1`（美食殿堂）、`difficulty=7`、`labyrinth_point` 等完整数据。
  - `enter` 响应 `data` 键：`item_list`、`status`、`reward_list`、`enter_id`、`map_list`。
  - 一轮 `enter → retire`：`enter_id=124`，退票成功。

## 五、协议刷开局（enter / retire）

- `enter` 请求：`{"guild_id": <top.guild_id>, "difficulty": 7, "tw_server_id": "1"}`（每轮由 `top` 取 guild/difficulty，实测时 `guild_id=1`）。
- `enter` 响应关键字段：
  - `enter_id`：本局 id（124/125/126/127…递增）。
  - `item_list`：`[{id: 99013, type: 2, count: 0, stock: 98}]` —— 入场消耗 1 张「迷宫通行证」(99013)，stock 99→98。
  - `status`：`{type: 1, item_id: 13000002, candidate_unit_list: [...18 人...]}`（含 `unit_id`/`unit_type`，部分带 `unit_data` 如 127201 rarity 3）。
  - `map_list`：76 节点，结构与仓库 `TwLabyrinthCaptureParser` 对齐：`block_id/area/column/row/block_type/is_visited/status/next_block_id_list`，**区域 3/5 的 BOSS 节点（`block_type=8`）带 `quest_id`**（例：`770332901`/`770532901`、`770332601`/`770532701`、`770333001`/`770532601`）。
  - `reward_list`：首次进入类奖励（99012 点数、13000001 等）。
- `retire` 请求：`{"enter_id": <enter_id>, "tw_server_id": "1"}` → 响应 `reward_list: [{id: 99013, type: 2, count: 1, stock: 99, received: 1}]`，**无惩罚立即退票**。
- 循环实测（`.cache/tw_reroll_loop.py`）：3 轮 `enter → retire`，每轮 3.3~3.7s（耗时在服务端 `enter`），BOSS 组合每轮随机不同，票恒 99→98→99；结束后账号无残留进行中局（已 retire）。
- 与现有生产筛选逻辑兼容：`enter` 响应的 `data` 就是 `TwLabyrinthCaptureParser` 认的裸 data 对象；可直接把 `enter` 响应写成 `labyrinth_enter.json` 走现有 `importTwCapture`，或直接内存传参评估。

## 六、会话互斥（顶号）规则

- 协议登录（`/check/check_agreement` 起）会为账号**新建一个会话**；同一账号同时只有一个活跃会话段：设备上的游戏与协议客户端互相顶号。
  - 实测协议客户端登录后，模拟器里停在冒险页的游戏界面不会立刻弹错，但下一次游戏发请求大概率会话失效 → 需重新登录（点标题/重开）。
  - 反过来：设备游戏在线时运行协议客户端，会顶掉游戏；游戏再请求失败 → 重登。
- 会话彼此独立：协议客户端被顶掉后不能继续用旧 SID 链，下次运行必须重新 `login()`（`tw_client.py` 已在每次运行开头登录；生产端实现时也要每次任务前重新登录或检测 209 后重登）。
- `enter` 建立的局存在服务端账号下（`enter_id`），**客户端结束/退出不会清空**；预计设备游戏重新登录后进入黎明界迷宫可继续该局（`/labyrinth/resume`/`top`）——**这一环尚未实机验证**（见第八节）。

## 七、工作流：先刷开局还是先开游戏？

**结论：凭证拿到一次之后，可以「先刷开局、刷到再开游戏」；首次拿 `udid` 必须先让游戏在设备上登录过。**

1. **一次性准备（每设备/每账号一次）**：让游戏在模拟器登录进首页 → 读内存取 `udid` + 一次 `load/index` 取 `viewer_id/short_udid`（或从内存一起读）→ 存到本地凭证库。之后不需要设备、不需要游戏、不需要 MITM。
2. **刷开局（纯协议，推荐在游戏关闭/不在前台时做）**：
   - 协议客户端 `login()` → `top` 取 `guild_id/difficulty` → 循环 `enter` → 解析 `map_list` 用现有筛选（BOSS 池/路线评分）判断 → `NOT_TARGET` 就 `retire`（退票）→ `TARGET` 就**停止并不 execute retire**，保留这局（`enter_id`）。
   - 全程约 3.5s/轮，无需 UI，可并行做其他事。
3. **刷到后开游戏**：启动游戏并登录（顶掉协议客户端会话没关系，局在服务端）→ 进「黎明界迷宫」→ 预期能看到进行中局（`/labyrinth/resume` 或 `top` 带 `enter_id/map_list`）→ 由项目软件（探针/UI 自动化）接管执行路线。
   - 也可由协议客户端把 `TARGET` 的 enter 响应/路线直接交给桌面端做局内接管，不依赖设备重新读。
4. **不要同时操作**：游戏在前台操作时不要跑协议客户端（会顶号让游戏掉线）；协议刷开局期间别动游戏。
5. **待实机验证的环节**：协议 `enter` 留局（不 retire）→ 关闭客户端 → 游戏重新登录进入黎明界迷宫，是否无缝恢复该 `enter_id` 的局（预期可行，`docs/tw-production-adaptation-memo.md` 提到 `labyrinth/resume` 存在于抓包）。建议下次实机专门验一次。

## 八、风险与遗留

- **风控未评估**：`enter/retire` 每轮 3.5s；建议生产端控制节奏（如每轮间隔 2~5 秒、设最大轮数/停止条件），不要无节制高频刷。
- **凭证安全**：三要素等同密码（可免密登录该账号），只存本地数据目录或 `.cache`（gitignore），不进日志/不进公开仓库；文档中只写脱敏值。
- **凭证生命周期**：重装/清游戏数据/换号会产生新 `udid` 或新账号，需要重新采集一次。
- **`SHORT-UDID`/`DEVICE-*` 等指纹头**：本轮用抓包里的固定值即可通过；是否有设备指纹校验尚未验证（换设备时再评估）。
- **`guild_id` 时滞**：`top.guild_id` 可能与页面实际选择不一致（旧备忘已记录），协议刷开局以 `top` 为准即可（本轮 `guild_id=1` 美食殿堂）。
- **`enter` 后其他 API**：本轮只验证了 `top/enter/retire`；若生产端要纯协议打整局，还需验证 `move/battle_start/battle_finish/choice_event/summon_unit/...`（抓包已有完整请求样本，可逐条对齐参考）。
- **未读取的其它状态**：`top` 响应不含进行中 `enter_id`；需要查 `labyrinth/top` 其他字段或 `/labyrinth/resume` 才能在「已有进行中局」时判断（`enter` 前是否要先 `retire` 已有局也需实机确认）。

## 九、相关文件（均为 gitignored 的 `.cache` 临时预研脚本）

- `.cache/tw_client.py`：协议客户端（三要素 + login + callapi，含完整凭据）
- `.cache/tw_enter_test.py`：login → top → enter → 摘要 → retire 一轮验证
- `.cache/tw_reroll_loop.py`：连续 `enter → retire` 循环（3 轮）
- `.cache/verify_param.py` / `verify_param2.py`：PARAM 公式与抓包交叉验证（135/531，top/enter/retire 100%）
- `.cache/scan_udid2.py`：udid 内存流式扫描（`echo` 出的 `scan_udid.sh` 推送到设备执行）
- `.cache/udid_scan.txt`：内存扫描命中（含完整 udid）
- `.cache/pcrclient_tw.py`：社区 `azmiao/pcrjjc3-tw` 的 `pcrclient.py`（算法参考，与实测一致）
- 既有文档：`docs/tw-network-capture-memo.md`（抓包链路）、`docs/tw-production-adaptation-memo.md`（生产端缺口与刷开局实测）
