"""One-stop TW capture tool: certs, emulator CA injection, MITM proxy, proxy setting, export.

Replaces the scattered manual steps kept under `.cache`:
  - call `tw_mitm_certs.py` to generate CA/server certs when missing (or --renew-certs)
  - inject the local CA into the emulator system store: copy the existing system CA store
    into /data/local/tmp/cacerts, push the CA as <hash>.0, bind-mount that directory over
    /system/etc/security/cacerts and /apex/com.android.conscrypt/cacerts, and repeat the
    mount inside each zygote mount namespace (Android 15 Conscrypt reads the APEX path)
  - start `tw_mitm_proxy.py` in the background and set device `http_proxy` to host:8888
  - `export`: pull one `/labyrinth/enter` + its preceding `/labyrinth/top` out of
    logs/traffic.jsonl into a GUI-importable directory (replaces .cache/make_capture.py)
  - `stop`: stop the background proxy and clear device proxy keys without touching the
    bind-mount source (deleting it while mounted breaks the CA store until reboot)
  - `cleanup`: stop proxy and run tools/tw_cleanup_network.bat (reboots the emulator)

Every artifact stays under .cache/tw_mitm* (git-ignored).

Usage:
  python tools/tw_capture.py start [--renew-certs] [--out-dir DIR]
  python tools/tw_capture.py status
  python tools/tw_capture.py export [--enter-seq N] [--out-dir DIR]
  python tools/tw_capture.py stop
  python tools/tw_capture.py cleanup
"""

import argparse
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import time
from pathlib import Path
from urllib.parse import urlsplit

TOOLS = Path(__file__).resolve().parent
ROOT = TOOLS.parent
sys.path.insert(0, str(TOOLS))

import tw_mitm_certs  # noqa: E402  (sibling tool module)

DEFAULT_WORKDIR = ROOT / ".cache" / "tw_mitm"
DEFAULT_ADB = Path(r"E:\Games\MuMu Player 12\nx_main\adb.exe")
TW_PACKAGE = "tw.sonet.princessconnect"
CA_SOURCE = "/data/local/tmp/cacerts"
CA_TARGETS = ("/system/etc/security/cacerts", "/apex/com.android.conscrypt/cacerts")
PROXY_KEYS = (
    "http_proxy",
    "global_http_proxy_host",
    "global_http_proxy_port",
    "global_http_proxy_exclusion_list",
    "global_proxy_pac_url",
)


def configure_stdout():
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(errors="replace")
        except Exception:
            pass


def resolve_adb(explicit, required=True):
    candidates = []
    if explicit:
        candidates.append(Path(explicit))
    env_adb = os.environ.get("ADB_EXE")
    if env_adb:
        candidates.append(Path(env_adb))
    candidates.append(DEFAULT_ADB)
    for candidate in candidates:
        if candidate.is_file():
            return str(candidate)
    found = shutil.which("adb")
    if found:
        return found
    if required:
        raise SystemExit("[ERROR] 找不到 adb.exe：设置环境变量 ADB_EXE，或用 --adb 指定")
    return None


def run_adb(adb, serial, *args, timeout=60):
    command = [str(adb)]
    if serial:
        command += ["-s", serial]
    command += [str(arg) for arg in args]
    return subprocess.run(
        command, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout
    )


def shell(adb, serial, command, check=False, timeout=60):
    result = run_adb(adb, serial, "shell", command, timeout=timeout)
    if check and result.returncode != 0:
        detail = (result.stderr or result.stdout or "").strip()
        raise SystemExit(f"[ERROR] adb shell 失败: {command}\n{detail}")
    return (result.stdout or "").strip()


def list_devices(adb):
    result = run_adb(adb, None, "devices", timeout=20)
    serials = []
    for line in (result.stdout or "").splitlines()[1:]:
        parts = line.split()
        if len(parts) >= 2 and parts[1] == "device":
            serials.append(parts[0])
    return serials


def find_serial(adb, explicit, required=True):
    if explicit:
        state = (run_adb(adb, explicit, "get-state", timeout=20).stdout or "").strip()
        if state != "device":
            if required:
                raise SystemExit(f"[ERROR] 设备 {explicit} 不可用（get-state={state or 'offline'}）")
            return None
        return explicit
    serials = list_devices(adb)
    if not serials:
        for address in ("127.0.0.1:16480", "127.0.0.1:7555"):
            run_adb(adb, None, "connect", address, timeout=20)
        serials = list_devices(adb)
    chosen = None
    for candidate in serials:
        packages = shell(adb, candidate, f"pm list packages {TW_PACKAGE}", timeout=30)
        if f"package:{TW_PACKAGE}" in packages:
            chosen = candidate
            break
    if chosen is None and serials:
        chosen = serials[0]
    if chosen is None and required:
        raise SystemExit("[ERROR] 未找到在线模拟器设备：请先启动 MuMu 并开启 ADB，或用 --serial 指定")
    return chosen


def ensure_certs(workdir, renew=False):
    workdir.mkdir(parents=True, exist_ok=True)
    required = ("ca.pem", "ca.key", "server.pem", "server.key", "ca_hash.txt")
    if renew or any(not (workdir / name).is_file() for name in required):
        hash_old = tw_mitm_certs.build(workdir)
        print(f"[certs] 已生成证书: {workdir} (ca_hash={hash_old})")
        return hash_old
    hash_old = (workdir / "ca_hash.txt").read_text(encoding="utf-8").strip()
    if not hash_old:
        raise SystemExit(f"[ERROR] {workdir / 'ca_hash.txt'} 为空；用 --renew-certs 重新生成")
    print(f"[certs] 复用已有证书: {workdir} (ca_hash={hash_old})")
    return hash_old


def ensure_root(adb, serial):
    run_adb(adb, serial, "root", timeout=30)
    run_adb(adb, serial, "wait-for-device", timeout=60)
    ident = shell(adb, serial, "id", timeout=30)
    if "uid=0" not in ident:
        raise SystemExit(f"[ERROR] adb root 未生效（id: {ident}）；CA 注入需要 root")
    print(f"[device] adb root ok: {ident}")


def mounted_targets(mountinfo):
    mounted = set()
    for line in mountinfo.splitlines():
        fields = line.split()
        if len(fields) > 4:
            mounted.add(fields[4])
    return mounted


def ca_count(adb, serial, path):
    output = shell(adb, serial, f"ls {path} 2>/dev/null | wc -l", check=False)
    match = re.search(r"\d+", output)
    return int(match.group(0)) if match else 0


def inject_ca(adb, serial, workdir, renew=False):
    hash_old = ensure_certs(workdir, renew)
    ensure_root(adb, serial)
    system_path, apex_path = CA_TARGETS
    mountinfo = shell(adb, serial, "cat /proc/self/mountinfo", check=True)
    mounted = mounted_targets(mountinfo)
    live = any(target in mounted for target in CA_TARGETS)
    system_count = ca_count(adb, serial, system_path)
    if system_count == 0:
        raise SystemExit(
            "[ERROR] 设备 /system/etc/security/cacerts 为空：通常是删除 /data/local/tmp/cacerts 后挂载指向了 "
            "deleted。请先重启模拟器（adb reboot 或 tools\\tw_cleanup_network.bat）恢复系统 CA 再注入。"
        )
    if live:
        shell(adb, serial, f"mkdir -p {CA_SOURCE}", check=True)
        print(f"[inject] 复用已挂载的证书源目录 {CA_SOURCE}（挂载期间绝不删除，避免 //deleted）")
    else:
        shell(
            adb, serial,
            f"rm -rf {CA_SOURCE} && mkdir -p {CA_SOURCE} && cp /system/etc/security/cacerts/* {CA_SOURCE}/",
            check=True,
        )
        print(f"[inject] 已复制系统 CA 存储（{system_count} 个）到 {CA_SOURCE}")
    push = run_adb(adb, serial, "push", str(workdir / "ca.pem"), f"{CA_SOURCE}/{hash_old}.0")
    if push.returncode != 0:
        raise SystemExit(f"[ERROR] adb push ca.pem 失败: {(push.stderr or push.stdout).strip()}")
    shell(
        adb, serial,
        f"chmod 755 {CA_SOURCE}; chmod 644 {CA_SOURCE}/*; chown 0:0 {CA_SOURCE}/* 2>/dev/null; "
        f"chcon -R u:object_r:system_file:s0 {CA_SOURCE} 2>/dev/null; true",
    )
    for target in CA_TARGETS:
        exists = shell(adb, serial, f"[ -d {target} ] && echo yes || echo no")
        if exists != "yes":
            print(f"[inject] 跳过不存在的目录 {target}")
            continue
        if target in mounted:
            print(f"[inject] {target} 已挂载，跳过")
            continue
        result = run_adb(adb, serial, "shell", f"mount --bind {CA_SOURCE} {target}")
        if result.returncode != 0:
            print(f"[WARN] bind mount {target} 失败: {(result.stderr or result.stdout).strip()}")
        else:
            print(f"[inject] bind mount {CA_SOURCE} -> {target}")
    pids = set()
    for name in ("zygote64", "zygote"):
        output = shell(adb, serial, f"pidof {name}", check=False)
        pids.update(pid for pid in output.split() if pid.isdigit())
    for pid in sorted(pids):
        for target in CA_TARGETS:
            command = (
                f"nsenter -t {pid} -m -- sh -c 'grep -q \" {target} \" /proc/self/mountinfo "
                f"|| mount --bind {CA_SOURCE} {target}'"
            )
            result = run_adb(adb, serial, "shell", command)
            if result.returncode != 0:
                print(f"[WARN] zygote pid {pid} 补挂载 {target} 失败: {(result.stderr or result.stdout).strip()}")
            else:
                print(f"[inject] zygote pid {pid} 已确认挂载 {target}")
    after_count = ca_count(adb, serial, system_path)
    has_system = shell(adb, serial, f"test -f {system_path}/{hash_old}.0 && echo yes || echo no")
    has_apex = shell(adb, serial, f"test -f {apex_path}/{hash_old}.0 && echo yes || echo no")
    print(f"[inject] CA hash={hash_old} 系统 CA 数量 {system_count} -> {after_count}；可见性 system={has_system} apex={has_apex}")
    if has_system != "yes":
        raise SystemExit(f"[ERROR] 注入后 /system CA 存储里看不到 {hash_old}.0；检查 adb root 与 mount 输出")
    if has_apex != "yes":
        print("[WARN] /apex/com.android.conscrypt/cacerts 里看不到本地 CA（Conscrypt 可能仍不信任）")
    if not pids:
        print("[WARN] 没找到 zygote/zygote64 pid，未补 zygote 命名空间挂载")
    print("[inject] 重启台服游戏后生效")
    return hash_old


def port_open(host, port):
    try:
        with socket.create_connection((host, port), timeout=0.5):
            return True
    except OSError:
        return False


def upstream_reachable(upstream):
    parts = urlsplit(upstream)
    host = parts.hostname or "127.0.0.1"
    port = parts.port or (443 if parts.scheme == "https" else 80)
    return port_open(host, port)


def read_pid(workdir):
    pidfile = workdir / "proxy.pid"
    if not pidfile.is_file():
        return None
    try:
        return int(pidfile.read_text(encoding="utf-8").strip())
    except (OSError, ValueError):
        return None


def process_alive(pid):
    if not pid or pid <= 0:
        return False
    if os.name == "nt":
        result = subprocess.run(
            ["tasklist", "/FI", f"PID eq {pid}", "/NH"], capture_output=True, text=True, errors="replace"
        )
        return str(pid) in (result.stdout or "")
    try:
        os.kill(pid, 0)
        return True
    except OSError:
        return False


def kill_pid(pid):
    if os.name == "nt":
        subprocess.run(
            ["taskkill", "/PID", str(pid), "/T", "/F"], capture_output=True, text=True, errors="replace"
        )
    else:
        os.kill(pid, signal.SIGTERM)


def tail_file(path, count=20):
    try:
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    except OSError:
        return ""
    return "\n".join(lines[-count:])


def start_proxy(workdir, outdir, port, upstream, skip_upstream_check=False):
    workdir.mkdir(parents=True, exist_ok=True)
    outdir.mkdir(parents=True, exist_ok=True)
    pid = read_pid(workdir)
    if port_open("127.0.0.1", port):
        if pid and process_alive(pid):
            print(f"[proxy] 已在运行 pid={pid} port={port}（沿用其输出目录）")
            return pid
        raise SystemExit(
            f"[ERROR] 本地端口 {port} 已被占用，但 {workdir / 'proxy.pid'} 没有存活进程；"
            "请先释放端口（或手动停止旧代理）再运行 start"
        )
    if not skip_upstream_check and not upstream_reachable(upstream):
        raise SystemExit(
            f"[ERROR] 上游代理 {upstream} 未监听：请先启动本地 HTTP 代理（系统 VPN 类加速器）并连接节点，或用 --upstream 指定端口（也可用 --skip-upstream-check 跳过）"
        )
    logs = workdir / "logs"
    logs.mkdir(parents=True, exist_ok=True)
    log_path = logs / "proxy.log"
    command = [
        sys.executable,
        str(TOOLS / "tw_mitm_proxy.py"),
        "--workdir", str(workdir),
        "--out", str(outdir),
        "--cert-dir", str(workdir),
        "--listen", f"0.0.0.0:{port}",
        "--upstream", upstream,
    ]
    flags = 0
    if os.name == "nt":
        flags = subprocess.DETACHED_PROCESS | subprocess.CREATE_NEW_PROCESS_GROUP
    with log_path.open("ab") as log:
        log.write(f"\n=== {time.strftime('%Y-%m-%d %H:%M:%S')} start {' '.join(command)} ===\n".encode("utf-8"))
        log.flush()
        proc = subprocess.Popen(
            command, stdout=log, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
            cwd=str(ROOT), creationflags=flags, close_fds=True,
        )
    (workdir / "proxy.pid").write_text(str(proc.pid), encoding="utf-8")
    deadline = time.time() + 8
    while time.time() < deadline:
        if proc.poll() is not None:
            (workdir / "proxy.pid").unlink(missing_ok=True)
            raise SystemExit(
                f"[ERROR] MITM 代理启动失败（exit {proc.returncode}）。日志 {log_path}:\n{tail_file(log_path)}"
            )
        if port_open("127.0.0.1", port):
            print(f"[proxy] 已启动 pid={proc.pid} listen=0.0.0.0:{port} upstream={upstream} out={outdir}")
            print(f"[proxy] 日志: {log_path}")
            return proc.pid
        time.sleep(0.2)
    raise SystemExit(f"[ERROR] MITM 代理 8 秒内未开始监听端口 {port}；查看日志 {log_path}")


def stop_proxy(workdir, port):
    pidfile = workdir / "proxy.pid"
    pid = read_pid(workdir)
    if pid and process_alive(pid):
        kill_pid(pid)
        for _ in range(20):
            if not port_open("127.0.0.1", port):
                break
            time.sleep(0.1)
        pidfile.unlink(missing_ok=True)
        print(f"[stop] 已停止 MITM 代理 pid={pid}")
    else:
        pidfile.unlink(missing_ok=True)
        if not port_open("127.0.0.1", port):
            print("[stop] MITM 代理未在运行")
    if port_open("127.0.0.1", port):
        print(f"[WARN] 端口 {port} 仍在监听（可能不是本脚本启动的代理），请手动确认")


def set_device_proxy(adb, serial, host, port):
    value = f"{host}:{port}"
    shell(adb, serial, f"settings put global http_proxy {value}", check=True)
    current = shell(adb, serial, "settings get global http_proxy", check=False)
    print(f"[device] http_proxy = {current}")
    if current != value:
        raise SystemExit(f"[ERROR] 设置 http_proxy 失败（期望 {value}，实际 {current}）")


def clear_device_proxy(adb, serial):
    for key in PROXY_KEYS:
        run_adb(adb, serial, "shell", f"settings delete global {key}")
    current = shell(adb, serial, "settings get global http_proxy", check=False)
    print(f"[device] http_proxy = {current or 'null'}")
    if current and current != "null":
        print("[WARN] http_proxy 仍非空，请手动执行: adb shell settings delete global http_proxy")


def print_next_steps(workdir, outdir, port):
    print("=" * 60)
    print("抓包环境已就绪：")
    print(f"  抓包输出目录: {outdir}")
    print("    （桌面端「刷开局设置 → 导入台服抓包」可直接选择该目录）")
    print(f"  MITM 日志: {workdir / 'logs' / 'proxy.log'}")
    print(f"  流量日志: {workdir / 'logs' / 'traffic.jsonl'}")
    print("下一步：")
    print(f"  1. 重启台服游戏（adb shell am force-stop {TW_PACKAGE} 后重新启动），或在游戏内触发进入/撤退重进；")
    print(f"  2. 触发后应出现 {outdir / 'labyrinth_enter.json'} 与 labyrinth_top.json；")
    print("     若要按 enter_seq 精确导出：python tools\\tw_capture.py export [--enter-seq N]")
    print("  3. 抓包结束后：python tools\\tw_capture.py stop   （停代理 + 清设备代理）")
    print("     彻底恢复系统 CA：python tools\\tw_capture.py cleanup （会重启模拟器）")
    print("=" * 60)


def load_traffic_runs(traffic_path):
    """Group traffic.jsonl into proxy runs; the proxy resets seq to 1 on every start."""
    runs = []
    current = None
    last_seq = 0
    for raw_line in traffic_path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line:
            continue
        try:
            entry = json.loads(line)
        except ValueError:
            continue
        kind = entry.get("kind")
        if kind == "api":
            seq = entry.get("seq")
            if current is None or (isinstance(seq, int) and seq <= last_seq):
                current = {"api": {}, "resp": {}}
                runs.append(current)
                last_seq = 0
            if isinstance(seq, int):
                last_seq = seq
                current["api"][seq] = entry
        elif kind == "api_resp":
            seq = entry.get("seq")
            if current is not None and isinstance(seq, int):
                current["resp"][seq] = entry
    return runs


def pick_capture(runs, enter_seq=None):
    candidates = []
    for run in runs:
        for seq in sorted(run["api"]):
            request = run["api"][seq]
            if request.get("path") != "/labyrinth/enter":
                continue
            response = run["resp"].get(seq)
            obj = ((response or {}).get("resp_decoded") or {}).get("obj")
            if isinstance(obj, dict) and isinstance(obj.get("data"), dict):
                candidates.append((run, seq, request, obj))
    if not candidates:
        raise SystemExit("[ERROR] traffic.jsonl 中没有可用的 /labyrinth/enter 响应（确认已通过 MITM 触发一次进入）")
    if enter_seq is not None:
        matched = [candidate for candidate in candidates if candidate[1] == enter_seq]
        if not matched:
            recent = ", ".join(str(candidate[1]) for candidate in candidates[-12:])
            raise SystemExit(f"[ERROR] 未找到 enter_seq={enter_seq} 的 /labyrinth/enter 响应（最近的 seq: {recent}）")
        chosen = matched[-1]
    else:
        chosen = candidates[-1]
    run, seq, request, enter_obj = chosen
    enter_data = enter_obj["data"]
    enter_id = enter_data.get("enter_id")
    top_obj = None
    top_seq = None
    for candidate_seq in sorted(run["api"]):
        if candidate_seq >= seq:
            break
        if run["api"][candidate_seq].get("path") != "/labyrinth/top":
            continue
        response = run["resp"].get(candidate_seq)
        obj = ((response or {}).get("resp_decoded") or {}).get("obj")
        if isinstance(obj, dict):
            top_obj = obj
            top_seq = candidate_seq
    if top_obj is None:
        raise SystemExit(f"[ERROR] enter_seq={seq} 之前没有 /labyrinth/top 响应")
    summons = []
    for later_seq in sorted(run["api"]):
        if later_seq <= seq:
            continue
        later = run["api"][later_seq]
        if later.get("path") != "/labyrinth/summon_unit":
            continue
        request_obj = ((later.get("req_decoded") or {}).get("obj")) or {}
        if request_obj.get("enter_id") != enter_id:
            continue
        response = run["resp"].get(later_seq)
        response_obj = ((response or {}).get("resp_decoded") or {}).get("obj") or {}
        granted = [
            unit.get("unit_id")
            for unit in (response_obj.get("data") or {}).get("unit_info_list", [])
        ]
        summons.append((later_seq, request_obj.get("item_id"), request_obj.get("unit_id_list"), granted))
    return {
        "enter_seq": seq,
        "enter_req": request,
        "enter_obj": enter_obj,
        "enter_data": enter_data,
        "top_seq": top_seq,
        "top_obj": top_obj,
        "summons": summons,
    }


def cmd_start(args):
    adb = resolve_adb(args.adb)
    workdir = Path(args.workdir).resolve()
    outdir = Path(args.out_dir).resolve() if args.out_dir else workdir / "capture"
    serial = find_serial(adb, args.serial)
    print(f"[device] using {serial}")
    inject_ca(adb, serial, workdir, renew=args.renew_certs)
    start_proxy(workdir, outdir, args.port, args.upstream, skip_upstream_check=args.skip_upstream_check)
    set_device_proxy(adb, serial, args.device_proxy_host, args.port)
    print_next_steps(workdir, outdir, args.port)


def cmd_inject(args):
    adb = resolve_adb(args.adb)
    workdir = Path(args.workdir).resolve()
    serial = find_serial(adb, args.serial)
    inject_ca(adb, serial, workdir, renew=args.renew_certs)


def cmd_stop(args):
    workdir = Path(args.workdir).resolve()
    stop_proxy(workdir, args.port)
    adb = None
    serial = None
    try:
        adb = resolve_adb(args.adb, required=False)
        if adb:
            serial = find_serial(adb, args.serial, required=False)
    except SystemExit:
        serial = None
    if adb and serial:
        clear_device_proxy(adb, serial)
    else:
        print("[stop] 设备不可用（或未找到 adb），跳过清除设备代理键")
    print("[stop] 未删除 /data/local/tmp/cacerts（挂载中删除会让系统 CA 变空）；彻底恢复请运行 cleanup")


def cmd_status(args):
    workdir = Path(args.workdir).resolve()
    hash_file = workdir / "ca_hash.txt"
    certs_ok = all(
        (workdir / name).is_file() for name in ("ca.pem", "ca.key", "server.pem", "server.key", "ca_hash.txt")
    )
    hash_old = hash_file.read_text(encoding="utf-8").strip() if hash_file.is_file() else "-"
    print(f"[status] workdir = {workdir}")
    print(f"[status] certs = {'ok' if certs_ok else 'missing'} (ca_hash={hash_old or '-'})")
    pid = read_pid(workdir)
    listening = port_open("127.0.0.1", args.port)
    print(
        f"[status] proxy = {'running' if listening else 'stopped'} "
        f"(pid={pid if pid and process_alive(pid) else '-'}, port={args.port})"
    )
    outdir = workdir / "capture"
    print(
        f"[status] capture dir = {outdir} "
        f"(labyrinth_enter.json={'yes' if (outdir / 'labyrinth_enter.json').is_file() else 'no'})"
    )
    try:
        adb = resolve_adb(args.adb)
    except SystemExit as exc:
        print(f"[status] adb = {exc}")
        return
    serial = find_serial(adb, args.serial, required=False)
    if not serial:
        print("[status] device = offline")
        return
    print(f"[status] device = {serial}")
    current = shell(adb, serial, "settings get global http_proxy", check=False)
    print(f"[status] http_proxy = {current or 'null'}")
    system_path, apex_path = CA_TARGETS
    print(
        f"[status] system CA count = {ca_count(adb, serial, system_path)} / "
        f"apex CA count = {ca_count(adb, serial, apex_path)}"
    )
    mountinfo = shell(adb, serial, "cat /proc/self/mountinfo", check=False)
    mounted = mounted_targets(mountinfo)
    for target in CA_TARGETS:
        print(f"[status] mount {target} = {'yes' if target in mounted else 'no'}")
    if hash_old and hash_old != "-":
        in_system = shell(adb, serial, f"test -f {system_path}/{hash_old}.0 && echo yes || echo no", check=False)
        in_apex = shell(adb, serial, f"test -f {apex_path}/{hash_old}.0 && echo yes || echo no", check=False)
        print(f"[status] local CA {hash_old}.0 visible: system={in_system} apex={in_apex}")


def cmd_export(args):
    workdir = Path(args.workdir).resolve()
    traffic = Path(args.traffic).resolve() if args.traffic else workdir / "logs" / "traffic.jsonl"
    if not traffic.is_file():
        raise SystemExit(f"[ERROR] 找不到流量日志: {traffic}")
    picked = pick_capture(load_traffic_runs(traffic), args.enter_seq)
    enter_obj = picked["enter_obj"]
    top_obj = picked["top_obj"]
    enter_data = picked["enter_data"]
    enter_id = enter_data.get("enter_id")
    if args.out_dir:
        out_dir = Path(args.out_dir).resolve()
    elif enter_id is not None:
        out_dir = ROOT / ".cache" / f"tw_mitm_capture_{enter_id}"
    else:
        out_dir = ROOT / ".cache" / f"tw_mitm_capture_{picked['enter_seq']}"
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "labyrinth_enter.json").write_text(
        json.dumps(enter_obj, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    (out_dir / "labyrinth_top.json").write_text(
        json.dumps(top_obj, ensure_ascii=False, indent=2), encoding="utf-8"
    )
    enter_req = ((picked["enter_req"].get("req_decoded") or {}).get("obj")) or {}
    top_data = top_obj.get("data") or {}
    print(f"out_dir={out_dir}")
    print(
        "enter_seq=%s enter_id=%s guild=%s difficulty=%s nodes=%s top_seq=%s top_guild=%s top_difficulty=%s"
        % (
            picked["enter_seq"], enter_id, enter_req.get("guild_id"), enter_req.get("difficulty"),
            len(enter_data.get("map_list") or []), picked["top_seq"],
            top_data.get("guild_id"), top_data.get("difficulty"),
        )
    )
    for seq, item_id, requested, granted in picked["summons"]:
        print(f"summon seq={seq} item={item_id} requested={requested} granted={granted}")
    print("在桌面端「刷开局设置 → 导入台服抓包」选择上面的 out_dir 即可")


def cmd_cleanup(args):
    workdir = Path(args.workdir).resolve()
    stop_proxy(workdir, args.port)
    bat = TOOLS / "tw_cleanup_network.bat"
    if not bat.is_file():
        raise SystemExit(f"[ERROR] 找不到 {bat}")
    print("[cleanup] 调用 tools/tw_cleanup_network.bat：清代理键与 /data/local/tmp 残留，并重启模拟器恢复系统 CA")
    if os.name == "nt":
        code = subprocess.call(["cmd", "/c", str(bat)])
    else:
        code = subprocess.call(["sh", str(bat)])
    raise SystemExit(code)


def build_parser():
    parser = argparse.ArgumentParser(
        description="台服抓包一站式脚本：证书 / CA 注入 / MITM 代理 / 代理设置 / 抓包导出"
    )
    sub = parser.add_subparsers(dest="command", required=True)

    def add_common(target):
        target.add_argument("--adb", default=None, help="adb.exe 路径（默认 ADB_EXE / MuMu adb / PATH）")
        target.add_argument("--serial", default=None, help="设备序列号（默认自动选择装有台服游戏的在线设备）")
        target.add_argument("--workdir", default=str(DEFAULT_WORKDIR), help="证书与日志目录（默认 .cache/tw_mitm）")

    start = sub.add_parser("start", help="生成证书 + 注入 CA + 启动代理 + 设置设备代理")
    add_common(start)
    start.add_argument("--out-dir", default=None, help="抓包输出目录（默认 <workdir>/capture）")
    start.add_argument("--port", type=int, default=8888, help="MITM 监听端口（默认 8888）")
    start.add_argument("--upstream", default="http://127.0.0.1:8080", help="上游 HTTP 代理（默认 http://127.0.0.1:8080，按本机代理端口改）")
    start.add_argument("--device-proxy-host", default="10.0.2.2", help="模拟器访问宿主机使用的地址（默认 10.0.2.2）")
    start.add_argument("--renew-certs", action="store_true", help="重新生成 CA 与服务器证书")
    start.add_argument("--skip-upstream-check", action="store_true", help="跳过上游端口检查")
    start.set_defaults(func=cmd_start)

    inject = sub.add_parser("inject", help="只注入 CA（证书缺失时自动生成）")
    add_common(inject)
    inject.add_argument("--renew-certs", action="store_true", help="重新生成 CA 与服务器证书")
    inject.set_defaults(func=cmd_inject)

    stop = sub.add_parser("stop", help="停止后台 MITM 代理并清除设备代理键")
    add_common(stop)
    stop.add_argument("--port", type=int, default=8888, help="MITM 监听端口（默认 8888）")
    stop.set_defaults(func=cmd_stop)

    status = sub.add_parser("status", help="只读检查证书 / 代理 / 设备代理 / 系统 CA 状态")
    add_common(status)
    status.add_argument("--port", type=int, default=8888, help="MITM 监听端口（默认 8888）")
    status.set_defaults(func=cmd_status)

    export = sub.add_parser("export", help="从 traffic.jsonl 导出指定/最新 enter + 前置 top 到可导入目录")
    add_common(export)
    export.add_argument("--enter-seq", type=int, default=None, help="目标 /labyrinth/enter 的 seq（默认最新）")
    export.add_argument("--out-dir", default=None, help="导出目录（默认 .cache/tw_mitm_capture_<enter_id>）")
    export.add_argument("--traffic", default=None, help="traffic.jsonl 路径（默认 <workdir>/logs/traffic.jsonl）")
    export.set_defaults(func=cmd_export)

    cleanup = sub.add_parser("cleanup", help="停代理并调用 tools/tw_cleanup_network.bat（会重启模拟器）")
    add_common(cleanup)
    cleanup.add_argument("--port", type=int, default=8888, help="MITM 监听端口（默认 8888）")
    cleanup.set_defaults(func=cmd_cleanup)

    return parser


def main(argv=None):
    configure_stdout()
    args = build_parser().parse_args(argv)
    args.func(args)


if __name__ == "__main__":
    main()
