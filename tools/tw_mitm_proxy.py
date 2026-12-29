"""Local MITM HTTP proxy for the TW game client (local only).

Forwards CONNECT tunnels upstream (a local HTTP proxy, e.g. the system
accelerator's local port) and decrypts the
`api-pc.so-net.tw` HTTP API bodies. Labyrinth responses (`/labyrinth/top`,
`/labyrinth/enter`, `/labyrinth/resume`) are saved as full decrypted envelopes
to `<out>/labyrinth_<action>.json`, which the app's "导入台服抓包" button can
read directly (the importer scans the directory and merges later files first).

All outputs (logs, raw bodies, captures, certs) stay under `.cache/tw_mitm`
by default and are git-ignored.

Usage:
  python tools/tw_capture.py start                      # certs + CA inject + proxy + device proxy
  python tools/tw_mitm_certs.py
  python tools/tw_mitm_proxy.py --upstream http://127.0.0.1:8080 --iv <TW_IV>
"""

import argparse
import base64
import json
import os
import socket
import socketserver
import ssl
import threading
import time
from pathlib import Path
from urllib.parse import urlsplit

import msgpack
import requests
import urllib3
from cryptography.hazmat.primitives import padding as sp
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

urllib3.disable_warnings()

ROOT = Path(__file__).resolve().parent.parent
MITM_HOSTS = {"api-pc.so-net.tw"}
IV_ZERO = b"\x00" * 16
# TW AES IV = first 16 hex chars of your device udid (without '-'), ASCII.
# It is account-specific and intentionally not committed: provide it via the
# TW_IV environment variable or --iv. When empty the "tw" candidate is skipped.
IV_TW = b""
IV_FIXED = b"7Fk9Lm3Np8Qr4Sv2"
CAPTURE_ACTIONS = {"top", "enter", "resume"}

log_lock = threading.Lock()
seq = [0]


class Config:
    workdir = ROOT / ".cache" / "tw_mitm"
    out = ROOT / ".cache" / "tw_mitm"
    cert_dir = ROOT / ".cache" / "tw_mitm"
    upstream = "http://127.0.0.1:8080"
    save_raw = False


def next_seq():
    with log_lock:
        seq[0] += 1
        return seq[0]


def write_log(entry):
    logs = Config.workdir / "logs"
    logs.mkdir(parents=True, exist_ok=True)
    with log_lock:
        with (logs / "traffic.jsonl").open("a", encoding="utf-8") as f:
            f.write(json.dumps(entry, ensure_ascii=False, default=str) + "\n")


def _decrypt_blob(blob: bytes):
    if len(blob) <= 32:
        return None
    key = blob[-32:]
    ct = blob[:-32]
    for ivname, iv in (("tw", IV_TW), ("zero", IV_ZERO), ("fixed", IV_FIXED)):
        if len(iv) != 16:
            continue
        try:
            cipher = Cipher(algorithms.AES(key), modes.CBC(iv))
            dec = cipher.decryptor()
            padded = dec.update(ct) + dec.finalize()
            unpad = sp.PKCS7(128).unpadder()
            pt = unpad.update(padded) + unpad.finalize()
            obj = msgpack.unpackb(pt, raw=False, strict_map_key=False)
            return {"iv": ivname, "obj": obj}
        except Exception:
            continue
    return None


def cygames_decrypt(raw: bytes):
    """raw = ciphertext + key(32), or ascii base64 of that. Returns dict or None."""
    if not raw:
        return None
    candidates = [raw]
    stripped = raw.strip()
    if stripped and all(32 < b < 127 for b in stripped[:32]):
        padded = stripped + b"=" * (-len(stripped) % 4)
        try:
            decoded = base64.b64decode(padded, validate=True)
            if decoded and decoded != raw:
                candidates.append(decoded)
        except Exception:
            pass
    for blob in candidates:
        res = _decrypt_blob(blob)
        if res is not None:
            return res
    return None


def read_http_request(sock_file):
    header_bytes = b""
    while b"\r\n\r\n" not in header_bytes:
        chunk = sock_file.read(1)
        if not chunk:
            return None
        header_bytes += chunk
        if len(header_bytes) > 65536:
            return None
    head, _, rest = header_bytes.partition(b"\r\n\r\n")
    lines = head.decode("iso-8859-1").split("\r\n")
    request_line = lines[0]
    headers = {}
    for line in lines[1:]:
        if ":" in line:
            k, v = line.split(":", 1)
            headers[k.strip()] = v.strip()
    cl = int(headers.get("Content-Length", "0") or 0)
    body = rest
    while len(body) < cl:
        chunk = sock_file.read(cl - len(body))
        if not chunk:
            break
        body += chunk
    return request_line, headers, body


def save_labyrinth_capture(path: str, obj):
    """Persist decrypted labyrinth envelopes; returns a short summary or None."""
    action = urlsplit(path).path.rstrip("/").rsplit("/", 1)[-1].lower()
    if action not in CAPTURE_ACTIONS:
        return None
    if not isinstance(obj, dict):
        return None
    out = Config.out
    out.mkdir(parents=True, exist_ok=True)
    target = out / ("labyrinth_%s.json" % action)
    tmp = out / (target.name + ".tmp")
    tmp.write_text(json.dumps(obj, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(tmp, target)
    data = obj.get("data") if isinstance(obj.get("data"), dict) else obj
    summary = {"file": str(target)}
    if "enter_id" in data:
        summary["enter_id"] = data.get("enter_id")
    if isinstance(data.get("map_list"), list):
        summary["map_nodes"] = len(data["map_list"])
    status = data.get("status")
    if isinstance(status, dict) and "type" in status:
        summary["status_type"] = status.get("type")
    if "guild_id" in data:
        summary["guild_id"] = data.get("guild_id")
    if "difficulty" in data:
        summary["difficulty"] = data.get("difficulty")
    return summary


class Handler(socketserver.BaseRequestHandler):
    def handle(self):
        client = self.request
        client.settimeout(60)
        try:
            self._handle(client)
        except Exception as e:
            print("[proxy] error:", repr(e), flush=True)

    def _handle(self, client):
        f = client.makefile("rwb", buffering=0)
        req = read_http_request(f)
        if req is None:
            return
        request_line, headers, _body = req
        if request_line.startswith("CONNECT"):
            target = request_line.split()[1]
            host, _, port = target.partition(":")
            port = int(port or 443)
            client.sendall(b"HTTP/1.1 200 Connection established\r\n\r\n")
            if host in MITM_HOSTS:
                self._mitm_tls(client, host)
            else:
                self._blind_tunnel(client, host, port)
        else:
            print("[proxy] plain request:", request_line, flush=True)
            write_log({"ts": time.time(), "kind": "plain", "line": request_line, "headers": headers})
            client.sendall(b"HTTP/1.1 501 Not Implemented\r\nContent-Length: 0\r\n\r\n")

    def _blind_tunnel(self, client, host, port):
        up_url = urlsplit(Config.upstream)
        up = socket.create_connection((up_url.hostname, up_url.port or 80), timeout=20)
        up.sendall(f"CONNECT {host}:{port} HTTP/1.1\r\nHost: {host}:{port}\r\n\r\n".encode())
        resp = b""
        while b"\r\n\r\n" not in resp:
            c = up.recv(1)
            if not c:
                break
            resp += c
        if b" 200" not in resp.split(b"\r\n")[0]:
            print("[proxy] upstream connect failed", host, resp[:100], flush=True)
            up.close()
            client.close()
            return
        write_log({"ts": time.time(), "kind": "blind", "host": host, "port": port})

        def pipe(a, b):
            try:
                while True:
                    d = a.recv(65536)
                    if not d:
                        break
                    b.sendall(d)
            except Exception:
                pass
            try:
                b.shutdown(socket.SHUT_WR)
            except Exception:
                pass

        t = threading.Thread(target=pipe, args=(client, up), daemon=True)
        t.start()
        pipe(up, client)
        t.join(timeout=5)
        try:
            up.close()
        except Exception:
            pass

    def _mitm_tls(self, client, host):
        cert_dir = Config.cert_dir
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(str(cert_dir / "server.pem"), str(cert_dir / "server.key"))
        try:
            ctx.set_alpn_protocols(["http/1.1"])
        except Exception:
            pass
        tls = ctx.wrap_socket(client, server_side=True)
        tls.settimeout(120)
        f = tls.makefile("rb", buffering=0)
        while True:
            try:
                req = read_http_request(f)
            except Exception:
                break
            if req is None:
                break
            request_line, headers, body = req
            try:
                method, path, _proto = request_line.split(" ", 2)
            except ValueError:
                break
            n = next_seq()
            dec_req = cygames_decrypt(body) if body else None
            if body and Config.save_raw:
                raw_dir = Config.workdir / "raw"
                raw_dir.mkdir(parents=True, exist_ok=True)
                (raw_dir / f"{n}_req.bin").write_bytes(body)
            write_log({
                "ts": time.time(), "kind": "api", "seq": n, "host": host,
                "method": method, "path": path, "req_len": len(body),
                "req_headers": headers, "req_decoded": dec_req,
            })
            print(f"[api {n}] {method} {path} req={len(body)}B", flush=True)
            if dec_req and "obj" in dec_req:
                print("   req:", json.dumps(dec_req["obj"], ensure_ascii=False, default=str)[:300], flush=True)
            fwd_headers = {
                k: v for k, v in headers.items()
                if k.lower() not in ("proxy-connection", "connection", "host")
            }
            fwd_headers["Host"] = host
            try:
                r = requests.request(
                    method, f"https://{host}{path}", data=body if body else None,
                    headers=fwd_headers,
                    proxies={"http": Config.upstream, "https": Config.upstream},
                    verify=False, timeout=60,
                )
            except Exception as e:
                print("   upstream error:", repr(e), flush=True)
                write_log({"ts": time.time(), "kind": "api_error", "seq": n, "error": repr(e)})
                break
            resp_body = r.content
            dec_res = cygames_decrypt(resp_body) if resp_body else None
            if Config.save_raw:
                raw_dir = Config.workdir / "raw"
                raw_dir.mkdir(parents=True, exist_ok=True)
                (raw_dir / f"{n}_resp.bin").write_bytes(resp_body)
            write_log({
                "ts": time.time(), "kind": "api_resp", "seq": n, "status": r.status_code,
                "resp_len": len(resp_body), "resp_headers": dict(r.headers),
                "resp_decoded": dec_res,
            })
            if dec_res and "obj" in dec_res:
                obj = dec_res["obj"]
                hdr = obj.get("data_headers") if isinstance(obj, dict) else None
                print(f"   resp {r.status_code}: headers={json.dumps(hdr, ensure_ascii=False, default=str)[:300]}", flush=True)
                print("   data:", json.dumps(obj.get("data") if isinstance(obj, dict) else obj, ensure_ascii=False, default=str)[:4000], flush=True)
                summary = save_labyrinth_capture(path, obj)
                if summary:
                    print("   capture saved:", json.dumps(summary, ensure_ascii=False), flush=True)
            out = [f"HTTP/1.1 {r.status_code} {r.reason}"]
            for k, v in r.headers.items():
                if k.lower() in ("transfer-encoding", "content-length", "connection", "keep-alive"):
                    continue
                out.append(f"{k}: {v}")
            out.append(f"Content-Length: {len(resp_body)}")
            out.append("Connection: keep-alive")
            head_bytes = ("\r\n".join(out) + "\r\n\r\n").encode("iso-8859-1")
            tls.sendall(head_bytes + resp_body)
            if headers.get("Connection", "").lower() == "close":
                break
        try:
            tls.close()
        except Exception:
            pass


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


def parse_listen(value: str):
    host, _, port = value.rpartition(":")
    return (host or "0.0.0.0", int(port or 8888))


def main():
    parser = argparse.ArgumentParser(description="Local MITM proxy for the TW client")
    parser.add_argument("--workdir", default=str(ROOT / ".cache" / "tw_mitm"),
                        help="workdir for logs/raw (default: .cache/tw_mitm)")
    parser.add_argument("--out", default=None,
                        help="directory for labyrinth_<action>.json captures (default: workdir)")
    parser.add_argument("--cert-dir", default=None,
                        help="directory containing server.pem/server.key (default: workdir)")
    parser.add_argument("--listen", default="0.0.0.0:8888", help="listen address (default: 0.0.0.0:8888)")
    parser.add_argument("--upstream", default="http://127.0.0.1:8080",
                        help="upstream local HTTP proxy (default: http://127.0.0.1:8080)")
    parser.add_argument("--iv", default=os.environ.get("TW_IV", ""),
                        help="account-specific TW AES IV (16 ASCII chars, default: env TW_IV)")
    parser.add_argument("--save-raw", action="store_true", help="also dump raw request/response bodies")
    args = parser.parse_args()

    global IV_TW
    if len(args.iv) == 16:
        IV_TW = args.iv.encode("ascii", "ignore")[:16]

    Config.workdir = Path(args.workdir).resolve()
    Config.out = Path(args.out).resolve() if args.out else Config.workdir
    Config.cert_dir = Path(args.cert_dir).resolve() if args.cert_dir else Config.workdir
    Config.upstream = args.upstream
    Config.save_raw = args.save_raw

    if not (Config.cert_dir / "server.pem").exists() or not (Config.cert_dir / "server.key").exists():
        print("[proxy] missing server.pem/server.key in %s" % Config.cert_dir, flush=True)
        print("[proxy] run: python tools/tw_mitm_certs.py", flush=True)
        raise SystemExit(1)

    listen = parse_listen(args.listen)
    with Server(listen, Handler) as srv:
        print("[proxy] listening on %s:%d, upstream=%s, out=%s" % (listen[0], listen[1], Config.upstream, Config.out), flush=True)
        srv.serve_forever()


if __name__ == "__main__":
    main()
