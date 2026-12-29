# 台服「黎明界迷宫」凭证提取说明书（udid / viewer_id / short_udid）

> 适用场景：在已 root 的 Android 模拟器/真机上，从台服《超異域公主連結☆Re:Dive》（包名 `tw.sonet.princessconnect`）提取并验证协议登录所需的三要素。
> 本文档所有示例值均为占位符，不含任何真实账号信息；嵌入的两个脚本也不含硬编码凭据，可直接复制使用。
>
> **安全警告**：`udid`、`viewer_id`、`short_udid` 三者组合起来等同台服账号的**免密登录凭据**（社区插件 pcrjjc3-tw 即用这三者登录）。拿到真实值后不要外发、不要提交到公开仓库、不要发群或截图。具体见第 7 节。

## 0. 总览

```
Step 1 内存扫描                      Step 2 协议验证                       Step 3 保存
collect_cred.py  ──▶  tw_cred_scan.json  ──▶  verify_cred.py  ──▶  credentials.json
（设备内存 → 候选）                    （真实登录 /load/index 校验）          （三要素终稿）
```

实测耗时：Step 1 约 1~2 分钟（扫约 1.1 GB 内存）；Step 2 一次命中约 5~15 秒（真实 udid 在候选里越靠前越快）。

一键流程（把路径/序列号换成自己的）：

```powershell
python collect_cred.py --adb "C:/path/to/adb.exe" --serial 127.0.0.1:16480 --out tw_cred_scan.json
python verify_cred.py --scan tw_cred_scan.json --proxy http://127.0.0.1:8080 --save credentials.json --check-labyrinth-top
```

说明：`--proxy` 只在本机网络无法直连 `api-pc.so-net.tw` 时需要，能直连就去掉；`--save` 与 `--check-labyrinth-top` 可选。

## 1. 三要素是什么

| 字段 | 形态 | 作用 | 来源 |
|---|---|---|---|
| `udid` | UUID v4，形如 `xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx` | 设备标识；协议 AES 加密的 `IV` 由它决定（去掉 `-` 后前 16 个字符的 ASCII） | 只能从设备内存取（游戏生成并持久化，prefs 里是密文） |
| `viewer_id` | 10 位数字，如 `1234567890` | 账号 ID；参与请求头 `SID`/`PARAM` 计算，并作为请求体里的加密字段 | `/load/index` 响应 `data_headers.viewer_id`；内存里也有（游戏标题画面右下角的 “ID” 显示的就是它） |
| `short_udid` | 10 位数字，如 `1234567890` | 短设备号；用于请求头 `SHORT-UDID`（编码后服务端会校验该值是否正确） | `/load/index` 响应 `data_headers.short_udid`；内存里也有 |

- 三者缺一不可：`udid` / `short_udid` 不对时响应解不开；`viewer_id` 不对时 `/load/index` 返回 `result_code=501`（见 4.4）。
- 卸载重装、清除应用数据或换模拟器/设备后，`udid` 会重新生成，需要重新采集（账号的 `viewer_id` 不变）。
- 想人工核对自己账号的 `viewer_id`：游戏标题画面右下角显示 `ID: 1 581 379 063` 这类（去掉空格就是 10 位数字），仅作核对，脚本不依赖它。

## 2. 前置条件

| 项目 | 要求 |
|---|---|
| 设备 | Android 模拟器或真机，`adb root` 可用（MuMu 等模拟器默认可 root；非 root 真机读不了 `/proc/<pid>/mem`） |
| 游戏 | `tw.sonet.princessconnect` 已安装、已启动并完成一次登录（进入标题/首页；实测是在已进入首页时扫描的） |
| 宿主 Python | 3.10+，并安装依赖：`pip install msgpack cryptography requests` |
| 网络 | 能访问 `https://api-pc.so-net.tw`（Step 2 用）；需要代理时用 `--proxy` 指定 HTTP 代理 |
| ADB | `adb devices` 能看到设备且状态为 `device`（模拟器先 `adb connect <ip>:<port>`，端口见各模拟器说明） |

注意：

- Step 1 扫描是只读操作，不改游戏数据、不改设备设置。
- Step 2 的**每次登录尝试都是一次真实登录**，会顶掉设备上游戏的当前会话（游戏侧重新登录即可恢复）；不要在游戏正在做重要操作时跑 Step 2。

## 3. Step 1：内存扫描出候选

### 3.1 原理

1. `adb root` 拿到 root shell，找到游戏进程 pid（`pidof tw.sonet.princessconnect`）。
2. 读 `/proc/<pid>/maps`，只保留匿名（无 `/` 开头文件路径）、可读写（`rw`）、非 `dalvik`/`stack`、单区域 ≤ 256 MB 的内存区域 —— 实测约 880 个区域、合计约 1.1 GB。
3. 设备端把“对每个区域 `dd if=/proc/<pid>/mem`”拼成一个 sh 脚本，`adb push` 到 `/data/local/tmp/`，再 `adb exec-out sh <脚本路径>` 一次性流式回传到宿主 Python。
4. 宿主逐块扫描，收集：
   - `udid` 候选：UUID 形态字符串（ASCII 与 UTF-16LE 两种编码都扫；UTF-16LE 按奇/偶两种字节对齐各解一次）。
   - `viewer_id` / `short_udid` 候选：内存里存在 `/load/index` 响应的 msgpack 二进制（`viewer_id` 键后紧跟 msgpack 整数 `0xce` + 4 字节大端，或 msgpack 字符串）或 JSON 文本，脚本同时兼容这两种形态。

### 3.2 脚本 `collect_cred.py`

```python
#!/usr/bin/env python3
"""台服黎明界凭证采集 Step 1：内存扫描候选。

在已 root 的模拟器/设备上，扫描台服游戏进程的匿名可读写内存，收集：
- udid 候选（UUID 形态；ASCII / UTF-16LE 都可能出现）
- viewer_id / short_udid 候选（内存中的 msgpack 二进制响应或 JSON 文本里，紧跟 key 的数值）

只读操作，不改动游戏与设备设置。

用法：
  python collect_cred.py --adb "C:/path/to/adb.exe" --serial 127.0.0.1:16480
  python collect_cred.py --out tw_cred_scan.json
"""
import argparse
import json
import pathlib
import re
import subprocess
import sys
import tempfile
import time

PKG = "tw.sonet.princessconnect"

RE_UUID_A = re.compile(rb"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", re.IGNORECASE)
RE_UUID_T = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", re.IGNORECASE)
RE_TAIL_TEXT = re.compile(r'["\']?\s*[:=]?\s*["\']?(\d{6,12})(?!\d)')


def run_adb(adb, serial, args, timeout=60):
    cmd = [adb] + (["-s", serial] if serial else []) + args
    return subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)


def clean_text(s):
    s = "".join(ch if 32 <= ord(ch) < 127 else " " for ch in s)
    return " ".join(s.split())[:160]


def add_hit(store, value, kind, context):
    e = store.setdefault(value, {"ascii": 0, "utf16": 0, "contexts": []})
    e[kind] += 1
    ctx = clean_text(context)
    if ctx and ctx not in e["contexts"] and len(e["contexts"]) < 3:
        e["contexts"].append(ctx)


def values_after_key_bytes(buf, key):
    """在原始字节里找 key（viewer_id/short_udid），解析紧跟其后的数值。

    兼容两种内存形态：
    - msgpack 二进制响应：key 后是整数（0xcc~0xcf + 大端字节）或字符串（0xa0~0xbf / 0xd9 / 0xda + 长度 + 数字）；
    - JSON/文本：key 后是 `":"1234567890"` 之类。
    返回 [(value_str, pos), ...]。
    """
    kb = key.encode("ascii")
    start = 0
    while True:
        i = buf.find(kb, start)
        if i < 0:
            return
        start = i + len(kb)
        tail = buf[start:start + 24]
        if not tail:
            return
        b0 = tail[0]
        val = None
        if b0 in (0xcc, 0xcd, 0xce, 0xcf):
            n = {0xcc: 1, 0xcd: 2, 0xce: 4, 0xcf: 8}[b0]
            if len(tail) >= 1 + n:
                v = int.from_bytes(tail[1:1 + n], "big")
                if 10 ** 5 <= v < 10 ** 12:
                    val = str(v)
        elif 0xa0 <= b0 <= 0xbf or b0 in (0xd9, 0xda):
            if b0 in (0xd9, 0xda):
                if len(tail) < 2 + (0 if b0 == 0xd9 else 1):
                    continue
                ln, off = (tail[1], 2) if b0 == 0xd9 else (int.from_bytes(tail[1:3], "big"), 3)
            else:
                ln, off = b0 & 0x1f, 1
            if 5 <= ln <= 12 and len(tail) >= off + ln and tail[off:off + ln].isdigit():
                val = tail[off:off + ln].decode("ascii")
        else:
            m = re.match(rb'["\']?\s*[:=]?\s*["\']?(\d{6,12})(?!\d)', tail)
            if m:
                val = m.group(1).decode("ascii")
        if val:
            yield val, i


def values_after_key_text(text, key):
    """UTF-16LE 解码后的文本：key 后跟的 JSON/文本数字。"""
    for m in re.finditer(re.escape(key), text):
        tail = text[m.end():m.end() + 24]
        mm = RE_TAIL_TEXT.match(tail)
        if mm:
            yield mm.group(1), m.start()


def scan_buffer(buf, udids, views, shorts):
    # ---- ASCII/原始字节层 ----
    for m in RE_UUID_A.finditer(buf):
        add_hit(udids, m.group().decode("ascii").lower(), "ascii",
                buf[max(0, m.start() - 60): m.end() + 60].decode("ascii", "replace"))
    for key, store in (("viewer_id", views), ("short_udid", shorts)):
        for val, pos in values_after_key_bytes(buf, key):
            add_hit(store, val, "ascii", buf[max(0, pos - 40): pos + 60].decode("ascii", "replace"))

    # ---- UTF-16LE 层：两种字节对齐各解一次，避免奇偶偏移漏匹配 ----
    for align in (0, 1):
        text = buf[align:].decode("utf-16-le", "ignore")
        for m in RE_UUID_T.finditer(text):
            add_hit(udids, m.group().lower(), "utf16", text[max(0, m.start() - 50): m.end() + 50])
        for key, store in (("viewer_id", views), ("short_udid", shorts)):
            for val, pos in values_after_key_text(text, key):
                add_hit(store, val, "utf16", text[max(0, pos - 40): pos + 60])


def to_list(store):
    rows = []
    for value, e in store.items():
        rows.append({
            "value": value,
            "hits_ascii": e["ascii"],
            "hits_utf16": e["utf16"],
            "hits": e["ascii"] + e["utf16"],
            "context_previews": e["contexts"],
        })
    rows.sort(key=lambda r: (-r["hits"], r["value"]))
    return rows


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--adb", default="adb", help="adb 可执行文件路径（默认 PATH 里的 adb）")
    ap.add_argument("--serial", default=None, help="adb 设备序列号；缺省取 devices 第一个")
    ap.add_argument("--package", default=PKG)
    ap.add_argument("--out", default="tw_cred_scan.json")
    args = ap.parse_args()
    adb, serial = args.adb, args.serial

    if not serial:
        out = run_adb(adb, None, ["devices"]).stdout.decode(errors="replace").splitlines()[1:]
        serials = [l.split()[0] for l in out if l.strip() and "\tdevice" in l]
        if not serials:
            sys.exit("没有可用的 adb 设备，请先启动模拟器并 adb connect")
        serial = serials[0]

    r = run_adb(adb, serial, ["root"])
    print("[adb] root:", (r.stdout + r.stderr).decode(errors="replace").strip())
    time.sleep(1.0)

    r = run_adb(adb, serial, ["shell", f"pidof {args.package}"])
    pids = r.stdout.decode(errors="replace").split()
    if not pids:
        sys.exit(f"游戏进程不存在：确认 {args.package} 已启动并停留在可操作界面")
    pid = pids[0]
    print(f"[adb] serial={serial} pid={pid}")

    maps_raw = run_adb(adb, serial, ["shell", f"cat /proc/{pid}/maps"]).stdout.decode(errors="replace")
    regions = []
    for line in maps_raw.splitlines():
        parts = line.split(maxsplit=5)
        if len(parts) < 2:
            continue
        try:
            a, b = parts[0].split("-")
            start, end = int(a, 16), int(b, 16)
        except ValueError:
            continue
        perm = parts[1]
        name = parts[5].strip() if len(parts) > 5 else ""
        if not perm.startswith("rw"):
            continue
        if name.startswith("/"):            # 跳过文件映射（apk/so/资源）
            continue
        if "dalvik" in name or "stack" in name:
            continue
        size = end - start
        if size == 0 or size > 256 * 1024 * 1024:
            continue
        regions.append((start, size))
    total_mb = sum(s for _, s in regions) / 1048576
    print(f"[scan] regions={len(regions)} {total_mb:.0f}MB（匿名 rw，跳过 dalvik/stack/文件映射）")

    # 设备端一次性 dd 所有区域，经 adb exec-out 流式回传（不要逐块调用 adb，极慢；
    # 也不要 `adb exec-out sh` 读 stdin，模拟器上会进交互 shell 不执行脚本）
    lines = ["set +e"]
    for start, size in regions:
        lines.append(
            f"dd if=/proc/{pid}/mem iflag=skip_bytes,count_bytes bs=1048576 skip={start} count={size} 2>/dev/null"
        )
    lines += ["exit 0", ""]
    tmp = pathlib.Path(tempfile.gettempdir()) / "tw_scan_mem.sh"
    tmp.write_text("\n".join(lines), encoding="utf-8", newline="\n")
    remote = "/data/local/tmp/tw_scan_mem.sh"
    run_adb(adb, serial, ["push", str(tmp), remote])

    proc = subprocess.Popen(
        [adb] + (["-s", serial] if serial else []) + ["exec-out", "sh", remote],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
    )
    udids, views, shorts = {}, {}, {}
    tail = b""
    total = 0
    t0 = time.time()
    while True:
        chunk = proc.stdout.read(4 * 1024 * 1024)
        if not chunk:
            break
        buf = tail + chunk
        scan_buffer(buf, udids, views, shorts)
        total += len(chunk)
        tail = buf[-512:]
        if total % (128 * 1024 * 1024) < 4 * 1024 * 1024:
            print(f"[scan] {total / 1048576:.0f}MB elapsed={time.time() - t0:.0f}s", flush=True)
    proc.wait()
    try:
        run_adb(adb, serial, ["shell", f"rm -f {remote}"])
    except Exception:
        pass

    result = {
        "package": args.package,
        "pid": pid,
        "scanned_mb": round(total / 1048576, 1),
        "udid_candidates": to_list(udids),
        "viewer_id_candidates": to_list(views),
        "short_udid_candidates": to_list(shorts),
    }
    out_path = pathlib.Path(args.out)
    out_path.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")

    print(f"[done] {result['scanned_mb']}MB in {time.time() - t0:.0f}s -> {out_path}")
    print("\n== udid 候选 ==")
    for u in result["udid_candidates"][:20]:
        print(f"  {u['value']}  ascii={u['hits_ascii']} utf16={u['hits_utf16']}")
        for c in u["context_previews"][:1]:
            print(f"      ctx: {c}")
    print("\n== viewer_id 候选 ==")
    for v in result["viewer_id_candidates"][:10]:
        print(f"  {v['value']}  ascii={v['hits_ascii']} utf16={v['hits_utf16']}")
    print("\n== short_udid 候选 ==")
    for s in result["short_udid_candidates"][:10]:
        print(f"  {s['value']}  ascii={s['hits_ascii']} utf16={s['hits_utf16']}")
    print("\n下一步：python verify_cred.py --scan", out_path)


if __name__ == "__main__":
    main()
```

### 3.3 运行

先把游戏启动并登录到首页/公告界面，然后执行：

```powershell
python collect_cred.py --adb "C:/path/to/adb.exe" --serial 127.0.0.1:16480 --out tw_cred_scan.json
```

输出样例（数值为占位符，实际会是你的账号值）：

```text
[adb] root: restarting adbd as root
[adb] serial=127.0.0.1:16480 pid=2146
[scan] regions=880 1090MB（匿名 rw，跳过 dalvik/stack/文件映射）
[scan] 128MB elapsed=12s
[scan] 256MB elapsed=25s
...
[done] 1094.0MB in 95s -> tw_cred_scan.json

== udid 候选 ==
  11111111-2222-4333-8444-555555555555  ascii=2 utf16=3
      ctx: ...
  66666666-7777-4888-9999-aaaaaaaaaaaa  ascii=0 utf16=3
      ctx: ...
  ...

== viewer_id 候选 ==
  1234567890  ascii=0 utf16=2

== short_udid 候选 ==
  1234567890  ascii=0 utf16=2

下一步：python verify_cred.py --scan tw_cred_scan.json
```

### 3.4 判读候选

- `viewer_id` / `short_udid` 通常**唯一**（实测各 1 个候选，均来自内存中的 `/load/index` 响应文本），直接用即可。
- `udid` 会有多个（Unity 资源名、ashmem 名称等也可能是 UUID 形态），**不需要手工挑**：全部交给 Step 2 逐个试即可。Step 2 会优先试 UUID v4 形态、按命中次数降序，默认最多试 8 个。
- 如果 `viewer_id` 或 `short_udid` 候选为空（例如扫描时机太早、相关内存已释放）：等游戏真正进入首页后重新扫描；或者从游戏标题画面读出 10 位玩家 ID，改用 Step 2 的手工参数（`--viewer-id` / `--short-udid`）传入 —— 若不确定该数字对应哪个字段，可以把同一个数字分别传给 `--viewer-id` 和 `--short-udid`，让 Step 2 去判定组合。

### 3.5 排障与踩坑记录

| 现象 | 处理 |
|---|---|
| `没有可用的 adb 设备` | 先启动模拟器并 `adb connect`，`adb devices` 确认状态为 `device` |
| `adb root` 输出权限拒绝 / cannot run as root | 设备未开放 root；换模拟器或使用可 root 的测试环境 |
| `游戏进程不存在` | 先启动游戏并登录到首页 |
| 扫描结束候选为 0 | 游戏刚到标题、内存还没加载完；进入首页后重扫；确认包名是 `tw.sonet.princessconnect` |
| 扫描很慢 | 确认保留脚本里的“设备端一次性 dd 脚本 + `exec-out` 流式回传”，不要改成逐区域调用 adb |

踩坑记录（复现时容易踩）：

1. **逐块 `adb shell dd` 极慢**：每个区域一次 adb 进程启动，30 秒只扫 141 MB。必须把全部区域拼成一个设备端 sh 脚本一次 `exec-out` 流式读回（实测 1.1 GB 约 1~2 分钟）。
2. **`adb exec-out sh` 不带脚本路径会卡住**：它会从 stdin 读命令，在 MuMu 上直接进交互提示符（`/ #`）而不执行脚本；必须先 `adb push` 脚本文件，再 `adb exec-out sh /data/local/tmp/xxx.sh`。
3. **`dd` 参数**：用 `iflag=skip_bytes,count_bytes bs=1048576 skip=<字节偏移> count=<字节长度>`，避免默认 512 字节块的低效与语法差异。
4. **只扫匿名 rw 区**：`rw` 且非 `/` 文件映射、跳过 `dalvik`/`stack`、单区域 ≤ 256 MB，总量从 2 GB+ 降到约 1.1 GB。
5. **UTF-16LE 对齐**：C# 字符串在内存里是 UTF-16LE，扫描时按偶/奇两种起始偏移各解码一次，否则会漏一半命中（实测真实 udid 只出现在 UTF-16 层）。

## 4. Step 2：协议验证候选

### 4.1 原理

脚本用候选 `udid` + `viewer_id` + `short_udid` 走一遍台服登录序列：

```
/check/check_agreement  {"tw_server_id": "1"}
/check/game_start       {"tw_server_id": "1"}
/load/index             {"carrier": "Android", "tw_server_id": "1"}   ← 回包含 viewer_id / short_udid
```

- 三条都 `result_code=1`，且 `/load/index` 回包的 `viewer_id` 与候选一致 → 认定这组三要素正确。
- 协议响应是 `base64( AES-CBC(key, IV, msgpack) + key )`，其中 `IV = udid 去 '-' 后前 16 个字符`。用错误 `udid` 去解密会得到乱码 → 解密/解包直接报错，可据此淘汰错误候选。
- `short_udid` 会编码进请求头 `SHORT-UDID` 由服务端校验，错了同样解不开响应；`viewer_id` 错了服务端在 `/load/index` 返回 `result_code=501`（前两条仍返回 1）。
- 每次尝试都是真实登录，会顶掉设备上游戏的会话，所以脚本按候选逐组尝试、命中即停。

### 4.2 脚本 `verify_cred.py`

```python
#!/usr/bin/env python3
"""台服黎明界凭证验证 Step 2：用协议登录验证候选三要素（udid / viewer_id / short_udid）。

做三件事：
1. 拿候选 udid + viewer_id + short_udid 走台服登录序列
   （/check/check_agreement → /check/game_start → /load/index）；
2. 三条都 result_code=1、且 /load/index 返回的 viewer_id 与候选一致 → 认定命中；
3. 成功后把真实的三要素写入 credentials.json（可选），并可再调一次 /labyrinth/top 复核。

说明：
- 协议响应用 `IV = udid 去 '-' 前 16 位` 的 AES-CBC 解密；udid 或 short_udid 不对 → 解不开响应（解密/解包报错）。
- 每次尝试都是一次真实登录，会顶掉设备上游戏的会话；不要高频重试，游戏侧稍后重新登录即可。
- 脚本不含任何真实凭据；结果文件含凭据，请勿提交到公开仓库。

用法：
  python verify_cred.py --scan tw_cred_scan.json --save credentials.json
  python verify_cred.py --udid xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx --viewer-id 1234567890
  python verify_cred.py --credentials credentials.json --check-labyrinth-top
  （网络需经代理时加 --proxy http://127.0.0.1:8080）
"""
import argparse
import base64
import hashlib
import json
import pathlib
import random
import re
import sys

import msgpack
import requests
from cryptography.hazmat.primitives import padding as sp
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

SALT = "r!I@nt8e5i="
API_ROOT = "https://api-pc.so-net.tw"
HEX = "0123456789abcdef"
UUID_V4 = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")


class TwCredError(Exception):
    """凭证不匹配 / 协议响应异常。"""


def makemd5(s: str) -> str:
    return hashlib.md5((s + SALT).encode("utf-8")).hexdigest()


def encode_short_udid(dat: str) -> str:
    body = "".join(
        chr(ord(dat[i // 4]) + 10) if i % 4 == 2 else random.choice("0123456789")
        for i in range(len(dat) * 4)
    )
    suffix = "".join(random.choice("0123456789") for _ in range(32))
    return f"{len(dat):04x}" + body + suffix


class TwClient:
    def __init__(self, udid: str, viewer_id: str, short_udid: str, proxy: str = None):
        self.udid = udid
        self.viewer_id = str(viewer_id)
        self.short_udid = str(short_udid)
        self.iv = udid.replace("-", "")[:16].encode("utf-8")
        self.proxy = proxy
        self.session = requests.Session()
        self.headers = {
            "User-Agent": "UnityPlayer/6000.0.75f1 (UnityWebRequest/1.0, libcurl/8.10.1-DEV)",
            "Accept": "*/*",
            "Accept-Encoding": "deflate, gzip",
            "DEVICE": "2",
            "APP-VER": "6.0.1",
            "RES-VER": "00620027",
            "DEVICE-ID": random.getrandbits(128).to_bytes(16, "big").hex(),
            "DEVICE-NAME": "HUAWEI BRA-AL00",
            "GRAPHICS-DEVICE-NAME": "Adreno (TM) 640",
            "IP-ADDRESS": "10.0.2.15",
            "PLATFORM-OS-VERSION": "Android OS 15 / API-35 (V417IR/1500)",
            "PLATFORM": "2",
            "LOCALE": "Jpn",
            "BATTLE-LOGIC-VERSION": "4",
            "Content-Type": "application/octet-stream",
            "X-Unity-Version": "6000.0.75f1",
            "SID": makemd5(self.viewer_id + self.udid),
        }

    def _aes(self, key: bytes, data: bytes, encrypt: bool) -> bytes:
        if encrypt:
            padder = sp.PKCS7(128).padder()
            data = padder.update(data) + padder.finalize()
            enc = Cipher(algorithms.AES(key), modes.CBC(self.iv)).encryptor()
            return enc.update(data) + enc.finalize()
        dec = Cipher(algorithms.AES(key), modes.CBC(self.iv)).decryptor()
        plain = dec.update(data) + dec.finalize()
        unpadder = sp.PKCS7(128).unpadder()
        return unpadder.update(plain) + unpadder.finalize()

    def callapi(self, apiurl: str, request: dict):
        key = bytes(ord(random.choice(HEX)) for _ in range(32))
        req = dict(request)
        enc_vid = self._aes(key, self.viewer_id.encode("utf-8"), True) + key
        req["viewer_id"] = base64.b64encode(enc_vid).decode("ascii")
        packed = msgpack.packb(req, use_bin_type=False)
        crypted = self._aes(key, packed, True) + key
        self.headers["PARAM"] = hashlib.sha1(
            (self.udid + apiurl + base64.b64encode(packed).decode("ascii") + self.viewer_id).encode("utf-8")
        ).hexdigest()
        self.headers["SHORT-UDID"] = encode_short_udid(self.short_udid)
        self.headers["Content-Length"] = str(len(crypted))

        proxies = {"http": self.proxy, "https": self.proxy} if self.proxy else None
        try:
            resp = self.session.post(
                API_ROOT + apiurl, data=crypted, headers=self.headers, proxies=proxies, timeout=30
            )
        except requests.RequestException as e:
            raise TwCredError(f"网络错误：{e}") from e
        if resp.status_code != 200:
            raise TwCredError(f"HTTP {resp.status_code}: {resp.text[:120]}")
        try:
            raw = base64.b64decode(resp.content, validate=False)
            if len(raw) <= 32 or len(raw) % 16 != 0:
                raise ValueError("body 长度异常")
            obj = msgpack.unpackb(self._aes(raw[-32:], raw[:-32], False), raw=False, strict_map_key=False)
            if not isinstance(obj, dict):
                raise ValueError("响应不是 map")
        except Exception as e:  # 解密/解包失败：udid 或 short_udid 与账号不匹配的典型信号
            raise TwCredError(f"响应解密失败（udid/short_udid 不匹配）：{type(e).__name__}: {e}") from e
        headers = obj.get("data_headers") or {}
        if headers.get("sid"):
            self.headers["SID"] = makemd5(headers["sid"])
        if headers.get("viewer_id"):
            self.viewer_id = str(headers["viewer_id"])
        if headers.get("required_res_ver"):
            self.headers["RES-VER"] = headers["required_res_ver"]
        return headers, obj.get("data")

    def login(self):
        steps = [
            ("/check/check_agreement", {"tw_server_id": "1"}),
            ("/check/game_start", {"tw_server_id": "1"}),
            ("/load/index", {"carrier": "Android", "tw_server_id": "1"}),
        ]
        last = None
        for apiurl, body in steps:
            h, d = self.callapi(apiurl, body)
            last = (h, d)
            if h.get("result_code") != 1:
                raise TwCredError(
                    f"{apiurl} result_code={h.get('result_code')}（凭证组合或账号状态异常）"
                )
        return last


def try_credentials(udid, viewer_id, short_udid, proxy):
    """返回 (ok, detail)；ok=True 时 detail 含服务端返回的 viewer_id/short_udid。"""
    cli = TwClient(udid, viewer_id, short_udid, proxy=proxy)
    try:
        h, _ = cli.login()
    except TwCredError as e:
        return False, str(e)
    got_viewer = str(h.get("viewer_id") or "")
    got_short = str(h.get("short_udid") or "")
    if got_viewer and got_viewer != str(viewer_id):
        return False, f"viewer_id 回包不一致（回包 {got_viewer}）"
    return True, {"client": cli, "viewer_id": got_viewer or str(viewer_id), "short_udid": got_short}


def load_candidates(args):
    """产出 (udid_list, viewer_id_list, short_udid_list)。"""
    if args.credentials:
        c = json.loads(pathlib.Path(args.credentials).read_text(encoding="utf-8"))
        if not c.get("udid") or not c.get("viewer_id") or not c.get("short_udid"):
            sys.exit("credentials.json 缺少 udid/viewer_id/short_udid 之一")
        return [c["udid"]], [str(c["viewer_id"])], [str(c["short_udid"])]
    if not args.scan:
        if not (args.udid and args.viewer_id and args.short_udid):
            sys.exit("请给出 --scan <tw_cred_scan.json>，或同时给出 --udid/--viewer-id/--short-udid，或 --credentials")
        return [args.udid], [str(args.viewer_id)], [str(args.short_udid)]
    scan = json.loads(pathlib.Path(args.scan).read_text(encoding="utf-8"))
    udids = [x["value"] for x in scan.get("udid_candidates", [])]
    views = [x["value"] for x in scan.get("viewer_id_candidates", [])]
    shorts = [x["value"] for x in scan.get("short_udid_candidates", [])]
    # 命令行显式给的候选排最前
    if args.viewer_id:
        views = [str(args.viewer_id)] + [v for v in views if v != str(args.viewer_id)]
    if args.short_udid:
        shorts = [str(args.short_udid)] + [s for s in shorts if s != str(args.short_udid)]
    # UUID v4 形态的 udid 优先（游戏生成的 udid 是 UUID v4）
    v4 = [u for u in udids if UUID_V4.match(u)]
    if v4:
        udids = v4
    if not views:
        sys.exit("扫描结果里没有 viewer_id 候选；请加 --viewer-id <10位数字> 重新运行")
    if not shorts:
        sys.exit("扫描结果里没有 short_udid 候选；请加 --short-udid <10位数字> 重新运行")
    return udids, views, shorts


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--scan", help="collect_cred.py 输出的 tw_cred_scan.json")
    ap.add_argument("--udid")
    ap.add_argument("--viewer-id")
    ap.add_argument("--short-udid")
    ap.add_argument("--credentials", help="已有 credentials.json，复验三要素")
    ap.add_argument("--proxy", help="HTTP 代理，如 http://127.0.0.1:8080")
    ap.add_argument("--save", help="验证成功后保存 credentials.json 的路径")
    ap.add_argument("--max-tries", type=int, default=12, help="最多尝试的候选组合数（每次都是一次真实登录）")
    ap.add_argument("--max-udid", type=int, default=8)
    ap.add_argument("--max-viewer", type=int, default=3)
    ap.add_argument("--max-short", type=int, default=2)
    ap.add_argument("--check-labyrinth-top", action="store_true", help="登录后再调 /labyrinth/top 复核 result_code=1")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args()

    udids, views, shorts = load_candidates(args)
    udids = udids[: args.max_udid]
    views = views[: args.max_viewer]
    shorts = shorts[: args.max_short]
    total_combo = len(udids) * len(views) * len(shorts)
    print(f"[verify] udid 候选 {len(udids)}，viewer_id 候选 {len(views)}，short_udid 候选 {len(shorts)}"
          f"（组合 {total_combo}，上限 {args.max_tries}；每次尝试都是一次真实登录）")

    tries = 0
    found = None
    for udid in udids:
        for viewer in views:
            for short in shorts:
                if tries >= args.max_tries:
                    break
                tries += 1
                ok, detail = try_credentials(udid, viewer, short, args.proxy)
                if ok:
                    found = detail
                    break
                if not args.quiet:
                    print(f"  [{tries}] udid={udid[:8]}… viewer={viewer} short={short[:2]}… -> 失败: {detail}")
                if "网络错误" in detail:
                    sys.exit("网络不通，请检查代理（--proxy）或网络环境")
            if found or tries >= args.max_tries:
                break
        if found or tries >= args.max_tries:
            break

    if not found:
        print(f"[verify] 全部 {tries} 次尝试失败；可检查扫描结果或增加 --max-tries/--max-udid/--max-viewer")
        sys.exit(2)

    cli = found["client"]
    result = {
        "udid": cli.udid,
        "viewer_id": str(found["viewer_id"]),
        "short_udid": str(found["short_udid"]),
    }
    print("[verify] 命中：")
    print(f"  udid       = {result['udid'][:8]}…{result['udid'][-4:]}（已脱敏显示）")
    print(f"  viewer_id  = {result['viewer_id']}")
    print(f"  short_udid = {result['short_udid']}")

    if args.check_labyrinth_top:
        h, d = cli.callapi("/labyrinth/top", {"tw_server_id": "1"})
        ok = h.get("result_code") == 1
        extra = ""
        if ok and isinstance(d, dict):
            extra = f" guild_id={d.get('guild_id')} difficulty={d.get('difficulty')}"
        print(f"[verify] /labyrinth/top result_code={h.get('result_code')}{extra}")

    if args.save:
        out = pathlib.Path(args.save)
        out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"[verify] 已写入 {out}（含凭据，请勿提交到公开仓库，建议加入 .gitignore）")
    print("[verify] 注意：本次登录已顶掉设备上游戏的会话，游戏侧重新登录即可。")


if __name__ == "__main__":
    main()
```

### 4.3 运行

**方式 A：直接用 Step 1 的扫描结果（推荐）**

```powershell
python verify_cred.py --scan tw_cred_scan.json --save credentials.json --check-labyrinth-top
# 本机无法直连 api-pc.so-net.tw 时加代理：
python verify_cred.py --scan tw_cred_scan.json --proxy http://127.0.0.1:8080 --save credentials.json --check-labyrinth-top
```

输出样例（脱敏；`udid` 失败行只显示前 8 位）：

```text
[verify] udid 候选 8，viewer_id 候选 1，short_udid 候选 1（组合 8，上限 12；每次尝试都是一次真实登录）
  [1] udid=11111111… viewer=1234567890 short=12… -> 失败: 响应解密失败（udid/short_udid 不匹配）：ExtraData: unpack(b) received extra data.
  [2] udid=66666666… viewer=1234567890 short=12… -> 失败: 响应解密失败（udid/short_udid 不匹配）：UnicodeDecodeError: ...
  [3] udid=aaaaaaaa… viewer=1234567890 short=12… -> 失败: 响应解密失败（udid/short_udid 不匹配）：ExtraData: unpack(b) received extra data.
[verify] 命中：
  udid       = bbbbbbbb…eeee（已脱敏显示）
  viewer_id  = 1234567890
  short_udid = 1234567890
[verify] /labyrinth/top result_code=1 guild_id=1 difficulty=7
[verify] 已写入 credentials.json（含凭据，请勿提交到公开仓库，建议加入 .gitignore）
[verify] 注意：本次登录已顶掉设备上游戏的会话，游戏侧重新登录即可。
```

**方式 B：手工指定三要素（例如扫描没有拿到 viewer_id/short_udid 时）**

```powershell
python verify_cred.py --udid xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx --viewer-id 1234567890 --short-udid 1234567890 --save credentials.json
```

**方式 C：复验已保存的凭证**

```powershell
python verify_cred.py --credentials credentials.json --check-labyrinth-top
```

### 4.4 成功 / 失败判定（均为实测）

| 输出 | 含义 | 处理 |
|---|---|---|
| 三条登录接口都 `result_code=1`，且 `/load/index` 回包的 `viewer_id`/`short_udid` 与候选一致 | **命中** | 继续 Step 3 保存 |
| `响应解密失败（udid/short_udid 不匹配）：ExtraData ...` / `UnicodeDecodeError ...` / `code must be 0~127` 等 | `udid` 或 `short_udid` 不对 | 换下一个候选；确认 `short_udid` 来自同一账号的扫描结果 |
| `/load/index result_code=501`（前两条 `check_agreement`/`game_start` 仍返回 1） | `viewer_id` 与 `udid` 不匹配 | 换 `viewer_id` 或 `udid` 候选 |
| `result_code=209` | 会话无效（如重放旧 SID） | 本脚本每次都会重新登录，正常不会出现；若出现检查请求头/时间 |
| `网络错误` | 代理/网络不通 | 检查 `--proxy` 或网络环境 |

### 4.5 注意点

- **顶号**：每次尝试都会登录并顶掉设备上游戏会话；命中后脚本立即停止，不会继续试其它组合。游戏侧重新登录即可恢复。
- 默认尝试上限：`--max-tries 12`、`--max-udid 8`、`--max-viewer 3`、`--max-short 2`。扫描排序正常时一次命中（实测真实 udid 在 v4 候选中排第 4，即第 4 次尝试命中）。
- 脚本里的固定头（`User-Agent`、`APP-VER 6.0.1`、`RES-VER 00620027`、`DEVICE-NAME HUAWEI BRA-AL00` 等）是抓包得到的客户端指纹字段，与账号无关；其中 `DEVICE-ID` 每次随机生成即可（实测随机值可通过），`RES-VER` 会被响应里的 `required_res_ver` 自动更新。
- 候选较多想少登录几次：只保留 `tw_cred_scan.json` 里命中次数最高的几个（或先人工看 `context_previews`）再调小 `--max-udid`。

## 5. Step 3：保存凭证

验证成功后 `--save credentials.json` 会写出如下文件（示例值为占位符）：

```json
{
  "udid": "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx",
  "viewer_id": "1234567890",
  "short_udid": "1234567890"
}
```

- 放到**不入库**的本机路径（例如项目 `.cache/` 或用户目录），确认该路径已被 `.gitignore` 忽略；不要放进仓库目录里提交。
- 需要再次确认凭证有效时：`python verify_cred.py --credentials credentials.json --check-labyrinth-top`。
- 同一份 `tw_cred_scan.json` 里也含全部候选（等同敏感信息），用完后按第 6 节清理。

## 6. Step 4：清理

1. **设备端临时脚本**：Step 1 结束时会自动执行 `adb shell rm -f /data/local/tmp/tw_scan_mem.sh`。想复核：
   `adb shell ls /data/local/tmp/tw_scan_mem.sh`（应提示 No such file）；残留时手动 `adb shell rm -f /data/local/tmp/tw_scan_mem.sh`。
2. **临时全局代理**：如果为让设备上的游戏或本机网络连通临时设置过代理（如 `adb shell settings put global http_proxy ...`），用完清掉：
   `adb shell settings put global http_proxy :0`。
3. **游戏侧**：被顶号后回到标题重新点“Touch To Start”登录即可；Step 2 不改动账号数据，不需要改密码。
4. **宿主文件**：删除 `tw_cred_scan.json`（含全部候选）；`credentials.json` 如不再使用请销毁或妥善加密保管。
5. **设备 root**：如果后续不需要 root，可 `adb unroot`（可选）。

## 7. 安全与合规

- **三要素 = 免密登录凭据**：`udid` + `viewer_id` + `short_udid` 拿到即可登录该台服账号，等同密码。不要截图、不要发群/聊天、不要写进 issue/文档/公开仓库；`tw_cred_scan.json` 与 `credentials.json` 都加入 `.gitignore`。
- **只对自己的账号操作**：不要用他人的 `udid`/`viewer_id` 做验证；错误组合虽然登录不进去，但每次尝试仍然是对目标账号的一次登录请求。
- **控制频率**：不要高频循环登录或批量枚举（服务端风控策略未知）；正常一次采集 + 少量验证（几组候选）即可。
- **凭证生命周期**：卸载重装 / 清除数据 / 换模拟器或设备 → `udid` 变化需重采；换号 / 账号转移 → `viewer_id`、`short_udid` 变化需重采；怀疑泄露时建议更换登录环境或按游戏官方渠道处理账号安全。
- **传输**：`--proxy` 只填你信任的本地代理；不要把请求发到不受信任的代理上。

## 附录 A：协议速查（核对实现用）

- 入口：`https://api-pc.so-net.tw`；盐：`r!I@nt8e5i=`
- `IV` = `udid` 去掉 `-` 后前 16 个字符（ASCII），同一账号每个请求相同；`key` = 每次请求随机生成的 32 个 ASCII 字符（字符集 `0123456789abcdef`）；加密为 AES-128-CBC + PKCS7。
- 请求体（二进制，`Content-Type: application/octet-stream`）：
  `AES(key, IV, msgpack(request)) + key`；
  `request` 含 `tw_server_id: "1"` 与 `viewer_id = base64(AES(key, IV, str(viewer_id)) + key)`。
- 响应体：`base64( AES(key, IV, msgpack(response)) + key )`；解密时取末尾 32 字节为 key，前面密文用 IV 解密后 msgpack 解包（`raw=False, strict_map_key=False`）。
- 请求头：
  - `SID`：登录序列（及之后第一个业务请求）用初始值 `md5(viewer_id + udid + 盐)`；此后每个请求 `md5(上一个响应 sid + 盐)`（响应 `sid` 为 42 字符 = 32 hex + 10 位时间戳）。
  - `PARAM`：`sha1(udid + apiurl + base64(msgpack(request 明文)) + str(viewer_id)).hexdigest()`（`apiurl` 如 `/labyrinth/top`）。
  - `SHORT-UDID`：`f"{len:04x}"` + 把 `short_udid` 每位数字展开成 4 个字符（`i % 4 == 2` 的位置为 `chr(ord(digit) + 10)`，其余位置随机数字）+ 32 位随机数字后缀。
  - 其它固定头：`User-Agent: UnityPlayer/6000.0.75f1 (UnityWebRequest/1.0, libcurl/8.10.1-DEV)`、`APP-VER: 6.0.1`、`RES-VER: 00620027`、`DEVICE: 2`、`DEVICE-ID`（32 hex，可随机）、`DEVICE-NAME: HUAWEI BRA-AL00`、`GRAPHICS-DEVICE-NAME: Adreno (TM) 640`、`IP-ADDRESS: 10.0.2.15`、`PLATFORM-OS-VERSION: Android OS 15 / API-35 (V417IR/1500)`、`PLATFORM: 2`、`LOCALE: Jpn`、`BATTLE-LOGIC-VERSION: 4`、`X-Unity-Version: 6000.0.75f1`、`Accept: */*`、`Accept-Encoding: deflate, gzip`。
- 登录序列：`/check/check_agreement {tw_server_id:"1"}` → `/check/game_start {tw_server_id:"1"}` → `/load/index {"carrier":"Android","tw_server_id":"1"}`；三条响应 `sid` 均为空串，`/load/index` 的 `data_headers` 返回 `viewer_id` / `short_udid` / `servertime`。
- 响应 `data_headers.result_code`：`1` 成功；`209` 会话无效；`/load/index` 返回 `501` 表示 viewer_id 与 udid 不匹配（实测）。

## 附录 B：本文流程的验证记录（脱敏）

- 环境：Android 15（API 35）模拟器，`adb root` 可用，游戏已登录进入首页。
- Step 1：扫描 1094 MB 匿名 rw 内存，约 1~2 分钟；拿到 16 个 udid 形态串（其中 11 个是 UUID v4，真实 udid 排第 4）；`viewer_id` 与 `short_udid` 各命中唯一候选（均来自内存中的 `/load/index` 响应文本，UTF-16 层）。
- Step 2：按扫描排序尝试 4 个 udid，前 3 个解密失败、第 4 个命中（三条 `result_code=1`、`/load/index` 回包一致），随后 `/labyrinth/top` 返回 `result_code=1`。
- 错误组合实测：错误 `udid` → 响应解密报 `ExtraData`；正确 `udid` + 错误 `viewer_id` → 前两条接口仍返回 1、`/load/index result_code=501`；正确 `udid`/`viewer_id` + 错误 `short_udid` → 响应解密报 `UnicodeDecodeError`。
- 隐私：本文所有示例值均为占位符，未包含任何真实 `udid` / `viewer_id` / `short_udid` / `IV`；两个脚本中的常量仅为协议算法与通用客户端头。

