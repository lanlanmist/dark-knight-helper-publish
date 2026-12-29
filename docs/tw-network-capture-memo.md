# 台服网络抓包链路备忘（2026-12-29）

> 触发：确认当前台服抓包是否走「模拟器 → 宿主机抓包 → 宿主机本地代理」，以及是否还需要模拟器内加速器。以下内容按本机实际进程、脚本与历史抓包日志核对确认。

## 一、结论

1. **抓包链路确实在宿主机完成**：游戏客户端 → 模拟器系统全局 HTTP 代理 `10.0.2.2:8888`（宿主机）→ 宿主机 MITM 代理 `tools/tw_mitm_proxy.py`（监听 `0.0.0.0:8888`）→ 上游 `http://127.0.0.1:<本地代理端口>`（宿主机本地 HTTP 代理，系统 VPN 类加速器）→ 代理节点 → `api-pc.so-net.tw`。
2. MITM 只对 `api-pc.so-net.tw` 做 TLS 解密并保存 `/labyrinth/top`、`/labyrinth/enter`、`/labyrinth/resume` 等响应，其它 CONNECT 隧道透传给上游；**模拟器内不需要再单独开抓包工具**。
3. **对抓包覆盖的流量（遵守 Android 全局 HTTP 代理的游戏 API 请求），不需要模拟器内加速器**；非 HTTP / 不遵守系统代理的连接不会走这条路，若游戏登录/联网异常仍需模拟器内系统 VPN 类加速器兜底（历史出现过 VPN 断线导致「網路連線錯誤 1-2-0」，重连后难度被重置）。
4. 2026-12-29 实测核对：宿主机本地代理端口 `127.0.0.1:<本地代理端口>` 正在 LISTENING（系统 VPN 类加速器进程运行中）；`8888` 当时未监听（代理为空闲手动启动，非常驻）。

## 二、链路图

```
[MuMu 模拟器：tw.sonet.princessconnect]
        │  settings put global http_proxy 10.0.2.2:8888
        │  （10.0.2.2 = 模拟器访问宿主机的地址）
        ▼
[宿主机 tools/tw_mitm_proxy.py  监听 0.0.0.0:8888]
        │  仅对 api-pc.so-net.tw 做 TLS MITM 解密并落盘
        │  其余 CONNECT 隧道原样转发
        ▼
[宿主机 127.0.0.1:<本地代理端口>  本地代理]
        ▼
[代理节点] → api-pc.so-net.tw
```

## 三、组件与当前状态（2026-12-29 核对）

| 组件 | 位置 / 值 | 说明 |
|---|---|---|
| 模拟器 | MuMu，adb `E:\Games\MuMu Player 12\nx_main\adb.exe`，serial `127.0.0.1:16480` | `adb root` 可用；SDK 35 / Android 15 |
| 模拟器代理 | `settings put global http_proxy 10.0.2.2:8888` | 只走 HTTP(S) 且遵守系统代理的客户端 |
| 抓包入口脚本 | `python tools/tw_capture.py start\|status\|export\|stop\|cleanup` | 一站式：证书 → CA 注入（bind mount + zygote `nsenter`）→ 后台 MITM 代理 → 设备代理 → 抓包导出；本备忘第四节的散命令都已收拢到这里 |
| 宿主机 MITM 代理 | `tools/tw_mitm_proxy.py` | 默认 `--listen 0.0.0.0:8888`、`--upstream http://127.0.0.1:8080`（按本机代理端口改）、`--workdir/--out` 默认 `.cache/tw_mitm`；`.cache/tw_mitm/proxy.py` 是旧副本，以 `tools/` 下版本为准 |
| MITM 证书 | `python tools/tw_mitm_certs.py`（或 `tw_capture.py start` 自动调用）→ `.cache/tw_mitm/{ca.pem,ca_hash.txt,server.pem,server.key}` | 当前 `ca_hash` 为 `0e4d3d39`；证书全部在 `.cache`（已 gitignore） |
| 模拟器 CA 信任 | bind mount 覆盖 `/system/etc/security/cacerts` 与 `/apex/com.android.conscrypt/cacerts`，并用 `nsenter` 进 zygote mount namespace 补挂载 | 重启游戏生效；删 `cacerts` 后必须重启模拟器恢复（系统 CA 恢复后 145 个）；`tw_capture.py` 在挂载期间不会删除 `/data/local/tmp/cacerts`，`cleanup` 重启恢复 |
| 宿主机上游 | 本地 HTTP 代理（系统 VPN 类加速器）监听 `127.0.0.1:<本地代理端口>` | 加速器已配置好节点；Gradle 也曾把同一端口当 HTTP 代理 |
| 保存产物 | `<out>/labyrinth_enter.json`、`<out>/labyrinth_top.json`（及 `resume` 等）；日志 `.cache/tw_mitm/logs/traffic.jsonl` | `--out` 也可指向 `.cache/tw_mitm_<n>`；应用内「导入台服抓包」/`run_probe.ps1 -CaptureDir` 直接读目录 |

## 四、启动抓包步骤

1. 确认宿主机本地 HTTP 代理（系统 VPN 类加速器）已连接节点，其监听端口（如 `127.0.0.1:<本地代理端口>`）处于 LISTENING。
2. 启动模拟器与台服游戏，确保 adb 可用；一键启动（证书缺失时自动生成）：
   ```powershell
   python tools\tw_capture.py start
   ```
   依次执行：证书生成/复用（`tools/tw_mitm_certs.py`）→ `adb root` → 复制系统 CA 到 `/data/local/tmp/cacerts` 并 push 本地 CA 为 `<ca_hash>.0` → bind mount `/system/etc/security/cacerts` 与 `/apex/com.android.conscrypt/cacerts` → `nsenter` 进 zygote(64) mount namespace 补挂载 → 后台启动 `tools/tw_mitm_proxy.py --listen 0.0.0.0:8888 --upstream http://127.0.0.1:<本地代理端口> --out .cache/tw_mitm/capture`（日志 `.cache/tw_mitm/logs/proxy.log`）→ `settings put global http_proxy 10.0.2.2:8888`。
   可选参数：`--renew-certs`、`--out-dir DIR`、`--port 8888`、`--upstream URL`、`--device-proxy-host 10.0.2.2`、`--skip-upstream-check`、`--adb`、`--serial`、`--workdir`；只注入 CA 用 `python tools\tw_capture.py inject`。
3. 重启台服游戏（或在游戏内触发进入 / 撤退重进），确认输出目录出现新的 `labyrinth_enter.json` / `labyrinth_top.json`。
4. 在桌面端「刷开局设置 → 导入台服抓包」选择输出目录；如需按某次 enter 精确导出：
   ```powershell
   python tools\tw_capture.py export [--enter-seq N] [--out-dir .cache/tw_mitm_capture_<id>]
   ```
   默认取 `logs/traffic.jsonl` 中最新一次 `/labyrinth/enter` 响应及其前一条 `/labyrinth/top` 响应，写入 `labyrinth_enter.json`/`labyrinth_top.json`（默认目录 `.cache/tw_mitm_capture_<enter_id>`），并打印 enter_seq / enter_id / guild / difficulty / nodes 与 summon_unit 记录。
5. 只读核对现场：`python tools\tw_capture.py status`（证书 hash、代理 pid/端口、抓包目录、设备 `http_proxy`、系统/APEX CA 数量与本地 CA 可见性）。
6. 抓取完成后：`python tools\tw_capture.py stop`（停后台代理 + 清设备 5 个代理键，不删 cacerts）；需要彻底恢复系统 CA 时 `python tools\tw_capture.py cleanup`（停代理后调用 `tools/tw_cleanup_network.bat`，按第六节清理并重启模拟器）。

## 五、关于模拟器内加速器

- **抓包流量不需要**：API 的 HTTP(S) 请求经系统代理送到宿主机 MITM → 宿主机本地代理出站，模拟器内系统 VPN 类加速器（VPN `tun0`）对这段链路不参与。
- **其它流量可能需要**：不遵守系统代理的连接不会走上述路径；若游戏登录/联网异常，仍要打开模拟器内系统 VPN 类加速器并手动点连接 VPN（global 模式、非大陆节点）。
- 两者冲突：保留了 `10.0.2.2:8888` 全局代理时，模拟器内浏览器/加速器可能出现 `ERR_PROXY_CONNECTION_FAILED`；抓包结束必须清理代理键。
- 历史备忘：VPN 断线会报「網路連線錯誤 1-2-0」；重连后回到公會選擇页时难度可能被重置为 6。

## 六、抓包后清理（`tools/tw_cleanup_network.bat`）

1. 删除 settings global 的 `http_proxy`、`global_http_proxy_host/port/exclusion_list`、`global_proxy_pac_url`。
2. 清理 `/data/local/tmp`：`cacerts/`、`*.pcap`、`tw_mitm_ca.pem`、`g.log`。
3. `adb reboot` 恢复系统 CA 存储（核对 CA 数量 145），如需加速则拉起模拟器内系统 VPN 类加速器并手动点 Connect VPN。
4. 移除 adb 端口映射 `7912 / 8888 / 8899` 的 `forward`/`reverse`。
5. 清理本工具残留的无障碍绑定（`landosol`）。
6. 只读核对：`/etc/hosts`、`iptables nat/filter`、proxy keys、VPN `tun0` 状态。

## 七、注意事项

- 所有证书、抓包、代理日志都在 `.cache/tw_mitm*`（已 gitignore），**不要提交进仓库**。
- 8888 端口在未启动时默认关闭；抓包前需手动启动 MITM 代理。
- 需区分「抓包期」与「实机跑局期」：抓包期开模拟器代理 + 宿主机 MITM；跑局期应删掉 `http_proxy`，需要模拟器内加速器时再连 VPN。
- 相关文档：`docs/tw-production-adaptation-memo.md` §二（抓包链路与已踩清理坑）、`tools/tw_cleanup_network.bat`。
