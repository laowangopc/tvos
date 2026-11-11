#!/usr/bin/env python3
"""简桌面 · 家长远程管理服务。

一个文件、零框架：Python 3.10+ 标准库 + SQLite。会员校验需要 cryptography（只在配置了公钥时）。

  电视（答题应用）每 15 秒同步一次：上报今日答题状态，取回家长发的指令。
  家长用微信扫电视上的二维码绑定，之后在手机网页上：加时、立即答题、暂停、恢复。

环境变量：
  PORT                监听端口，默认 8080（放在 Caddy/Nginx 后面，由它们负责 HTTPS）
  PUBLIC_URL          对外地址，如 https://tv.example.com（生成绑定二维码用）
  TVOS_DB             数据库文件，默认 server/data/tvos.db
  LICENSE_PUBLIC_KEY  会员公钥（和 gradle.properties 的 licensePublicKey 相同）。留空 = 不限制，所有人都能远程操作

接口约定见 server/README.md。
"""
import base64
import hashlib
import json
import os
import re
import secrets
import sqlite3
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlparse

HERE = Path(__file__).resolve().parent
STATIC = HERE / "static"

POLL_SEC = 15            # 电视同步间隔（由服务器下发，以后可按负载调整）
OFFLINE_SEC = 75         # 超过这么久没同步，认为电视关了
PAIR_TTL = 600           # 绑定二维码 10 分钟有效
CMD_TTL = 1800           # 指令 30 分钟内没送达就作废（电视一直关着，开机后不应该突然加时）
MAX_BODY = 16 * 1024
MAX_PARENTS = 8

ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
DEVICE_RE = re.compile(r"^[A-HJ-NP-Z2-9]{10}$")
PAIR_RE = re.compile(r"^[A-HJ-NP-Z2-9]{8}$")
TOKEN_RE = re.compile(r"^[A-Za-z0-9_-]{20,64}$")
SECRET_RE = re.compile(r"^[0-9a-f]{64}$")

# 指令白名单：类型 → 分钟数范围（None 表示不带参数）
COMMANDS = {
    "add_time": (5, 240),
    "pause": (10, 1440),
    "pause_today": None,
    "lock_now": None,
    "resume": None,
}
REMOTE_FEATURE = "remote"


def now() -> int:
    return int(time.time())


def sha(s: str) -> str:
    return hashlib.sha256(s.encode()).hexdigest()


# ---------------------------------------------------------------- 会员证书校验

class Licenses:
    """校验电视上报的会员证书（格式与 tools/license.py、core/License.kt 一致）"""

    def __init__(self, public_key_b64: str):
        self.key = None
        if public_key_b64:
            from cryptography.hazmat.primitives import serialization
            self.key = serialization.load_der_public_key(base64.b64decode(public_key_b64))

    @property
    def enforced(self) -> bool:
        return self.key is not None

    def verify(self, token: str, device: str):
        """返回 (features, exp_ms)；无效返回 None"""
        if not self.key or not token:
            return None
        from cryptography.exceptions import InvalidSignature
        from cryptography.hazmat.primitives import hashes
        from cryptography.hazmat.primitives.asymmetric import ec
        try:
            head, body, sig = token.strip().split(".")
            if head != "TVOS1":
                return None
            pad = lambda s: s + "=" * (-len(s) % 4)
            self.key.verify(base64.urlsafe_b64decode(pad(sig)), f"{head}.{body}".encode(), ec.ECDSA(hashes.SHA256()))
            p = json.loads(base64.urlsafe_b64decode(pad(body)))
            if p.get("v") != 1 or p.get("device") != device:
                return None
            return [str(f) for f in p.get("features", [])], int(p["exp"])
        except (ValueError, KeyError, TypeError, InvalidSignature):
            return None


# ---------------------------------------------------------------- 存储

SCHEMA = """
CREATE TABLE IF NOT EXISTS devices (
  code TEXT PRIMARY KEY,
  secret_hash TEXT NOT NULL,
  created INTEGER NOT NULL,
  last_seen INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT '{}',
  features TEXT NOT NULL DEFAULT '[]',
  member_exp INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS pairings (
  code TEXT PRIMARY KEY,
  device TEXT NOT NULL,
  expires INTEGER NOT NULL,
  used INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS parents (
  token_hash TEXT PRIMARY KEY,
  device TEXT NOT NULL,
  created INTEGER NOT NULL,
  last_used INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS parents_device ON parents(device);
CREATE TABLE IF NOT EXISTS commands (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  device TEXT NOT NULL,
  type TEXT NOT NULL,
  minutes INTEGER NOT NULL DEFAULT 0,
  created INTEGER NOT NULL,
  acked INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS commands_device ON commands(device, acked);
"""


class Store:
    def __init__(self, path: str):
        if path != ":memory:":
            Path(path).parent.mkdir(parents=True, exist_ok=True)
        self.db = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self.db.row_factory = sqlite3.Row
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.executescript(SCHEMA)
        self.lock = threading.Lock()

    def q(self, sql, *args):
        with self.lock:
            return self.db.execute(sql, args).fetchall()

    def one(self, sql, *args):
        r = self.q(sql, *args)
        return r[0] if r else None

    def cleanup(self):
        t = now()
        self.q("DELETE FROM pairings WHERE expires < ?", t - 86400)
        self.q("DELETE FROM commands WHERE created < ?", t - 7 * 86400)


# ---------------------------------------------------------------- 业务

class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str):
        super().__init__(message)
        self.status, self.code, self.message = status, code, message


def clean_status(s) -> dict:
    """只保留约定的字段，并检查类型：电视上报什么就存什么是不安全的"""
    if not isinstance(s, dict):
        return {}
    out = {}
    for k in ("enabled", "locked", "paused", "parent_mode"):
        if isinstance(s.get(k), bool):
            out[k] = s[k]
    for k, lo, hi in (("free_left", -1, 7 * 86400), ("pause_left", 0, 7 * 86400), ("need", 0, 50),
                      ("interval", 0, 1440), ("today_correct", 0, 100000), ("today_wrong", 0, 100000)):
        v = s.get(k)
        if isinstance(v, int) and not isinstance(v, bool):
            out[k] = max(lo, min(hi, v))
    return out


class Service:
    def __init__(self, store: Store, licenses: Licenses, public_url: str):
        self.s = store
        self.lic = licenses
        self.public_url = public_url.rstrip("/")

    # ---- 电视

    def _device(self, body: dict, register: bool = False):
        code = str(body.get("device", ""))
        secret = str(body.get("secret", ""))
        if not DEVICE_RE.match(code) or not SECRET_RE.match(secret):
            raise ApiError(400, "bad_device", "设备信息格式不对")
        row = self.s.one("SELECT * FROM devices WHERE code=?", code)
        if row is None:
            if not register:
                raise ApiError(404, "unknown_device", "电视还没有连上服务器")
            # 第一次见到这台电视：记下它的密钥（电视端由系统设备标识算出，重装应用也不变）
            self.s.q("INSERT OR IGNORE INTO devices(code, secret_hash, created) VALUES(?,?,?)", code, sha(secret), now())
            row = self.s.one("SELECT * FROM devices WHERE code=?", code)
        if row["secret_hash"] != sha(secret):
            raise ApiError(403, "device_mismatch", "设备校验失败")
        return row

    def tv_sync(self, body: dict) -> dict:
        dev = self._device(body, register=True)
        code = dev["code"]
        t = now()
        acks = [int(a) for a in body.get("acks", []) if isinstance(a, int) and not isinstance(a, bool)][:100]
        for a in acks:
            self.s.q("UPDATE commands SET acked=? WHERE id=? AND device=? AND acked=0", t, a, code)
        features, member_exp = json.loads(dev["features"]), dev["member_exp"]
        lic = body.get("license")
        if isinstance(lic, str) and lic:
            v = self.lic.verify(lic, code)
            if v:
                features, member_exp = v[0], v[1] // 1000
        self.s.q("UPDATE devices SET last_seen=?, status=?, features=?, member_exp=? WHERE code=?",
                 t, json.dumps(clean_status(body.get("status"))), json.dumps(features), member_exp, code)
        cmds = self.s.q("SELECT id, type, minutes FROM commands WHERE device=? AND acked=0 AND created>=? ORDER BY id",
                        code, t - CMD_TTL)
        parents = self.s.one("SELECT COUNT(*) n FROM parents WHERE device=?", code)["n"]
        return {
            "poll": POLL_SEC,
            "parents": parents,
            "commands": [{"id": c["id"], "type": c["type"], "minutes": c["minutes"]} for c in cmds],
        }

    def tv_pair(self, body: dict) -> dict:
        dev = self._device(body, register=True)
        n = self.s.one("SELECT COUNT(*) n FROM parents WHERE device=?", dev["code"])["n"]
        if n >= MAX_PARENTS:
            raise ApiError(409, "too_many_parents", f"最多绑定 {MAX_PARENTS} 部手机，请先在电视上解除绑定")
        code = "".join(secrets.choice(ALPHABET) for _ in range(8))
        self.s.q("INSERT INTO pairings(code, device, expires) VALUES(?,?,?)", code, dev["code"], now() + PAIR_TTL)
        return {"code": code, "url": f"{self.public_url}/b/{code}", "expires_in": PAIR_TTL, "parents": n}

    def tv_pair_status(self, body: dict) -> dict:
        dev = self._device(body)
        code = str(body.get("code", ""))
        p = self.s.one("SELECT used FROM pairings WHERE code=? AND device=?", code, dev["code"])
        n = self.s.one("SELECT COUNT(*) n FROM parents WHERE device=?", dev["code"])["n"]
        return {"bound": bool(p and p["used"]), "parents": n}

    def tv_unbind_all(self, body: dict) -> dict:
        dev = self._device(body)
        self.s.q("DELETE FROM parents WHERE device=?", dev["code"])
        self.s.q("UPDATE pairings SET used=1 WHERE device=?", dev["code"])
        return {"parents": 0}

    # ---- 家长

    def bind(self, pair_code: str):
        """扫码绑定：返回新的家长令牌；二维码无效返回 None"""
        if not PAIR_RE.match(pair_code):
            return None
        t = now()
        with self.s.lock:  # 同一个二维码只能用一次：检查和标记要原子
            r = self.s.db.execute("SELECT device FROM pairings WHERE code=? AND used=0 AND expires>=?",
                                  (pair_code, t)).fetchone()
            if r is None:
                return None
            self.s.db.execute("UPDATE pairings SET used=1 WHERE code=?", (pair_code,))
            token = secrets.token_urlsafe(24)
            self.s.db.execute("INSERT INTO parents(token_hash, device, created, last_used) VALUES(?,?,?,?)",
                              (sha(token), r["device"], t, t))
        return token

    def _parent(self, token: str):
        if not TOKEN_RE.match(token):
            raise ApiError(404, "unknown_link", "链接无效")
        p = self.s.one("SELECT * FROM parents WHERE token_hash=?", sha(token))
        if p is None:
            raise ApiError(404, "unknown_link", "这个链接已经失效（可能在电视上解除了绑定），请重新扫码")
        t = now()
        if t - p["last_used"] > 300:
            self.s.q("UPDATE parents SET last_used=? WHERE token_hash=?", t, p["token_hash"])
        return p

    def _member(self, dev) -> tuple[bool, int]:
        if not self.lic.enforced:
            return True, 0
        ok = REMOTE_FEATURE in json.loads(dev["features"]) and dev["member_exp"] > now()
        return ok, dev["member_exp"]

    def parent_status(self, token: str) -> dict:
        p = self._parent(token)
        dev = self.s.one("SELECT * FROM devices WHERE code=?", p["device"])
        t = now()
        st = json.loads(dev["status"])
        age = t - dev["last_seen"]
        # 剩余时间按"上报以来过了多久"折算，不依赖电视的时钟
        for k in ("free_left", "pause_left"):
            if st.get(k, -1) > 0:
                st[k] = max(0, st[k] - age)
        member, exp = self._member(dev)
        recent = self.s.q("SELECT id, type, minutes, created, acked FROM commands WHERE device=? ORDER BY id DESC LIMIT 5",
                          p["device"])
        return {
            "device": "-".join(p["device"][i:i + 4] for i in range(0, 10, 4)),
            "online": dev["last_seen"] > 0 and age <= OFFLINE_SEC,
            "last_seen_ago": age if dev["last_seen"] else None,
            "status": st,
            "member": member,
            "member_required": self.lic.enforced,
            "member_exp": exp,
            "commands": [{
                "id": c["id"], "type": c["type"], "minutes": c["minutes"], "ago": t - c["created"],
                "state": "done" if c["acked"] else ("expired" if t - c["created"] > CMD_TTL else "pending"),
            } for c in recent],
        }

    def parent_cmd(self, token: str, body: dict) -> dict:
        p = self._parent(token)
        dev = self.s.one("SELECT * FROM devices WHERE code=?", p["device"])
        if not self._member(dev)[0]:
            raise ApiError(402, "member_required", "远程操作需要开通家长会员（在电视「电视管家 → 家长会员」里扫码开通）")
        typ = str(body.get("type", ""))
        if typ not in COMMANDS:
            raise ApiError(400, "bad_command", "不支持的操作")
        minutes = 0
        rng = COMMANDS[typ]
        if rng:
            m = body.get("minutes")
            if not isinstance(m, int) or isinstance(m, bool) or not rng[0] <= m <= rng[1]:
                raise ApiError(400, "bad_minutes", f"时间应在 {rng[0]}～{rng[1]} 分钟之间")
            minutes = m
        t = now()
        recent = self.s.one("SELECT COUNT(*) n FROM commands WHERE device=? AND created>=?", p["device"], t - 60)["n"]
        if recent >= 20:
            raise ApiError(429, "too_fast", "操作太频繁，请稍后再试")
        with self.s.lock:
            cur = self.s.db.execute("INSERT INTO commands(device, type, minutes, created) VALUES(?,?,?,?)",
                                    (p["device"], typ, minutes, t))
            cid = cur.lastrowid
        return {"id": cid}

    def parent_leave(self, token: str) -> dict:
        p = self._parent(token)
        self.s.q("DELETE FROM parents WHERE token_hash=?", p["token_hash"])
        return {}


# ---------------------------------------------------------------- HTTP

def make_handler(svc: Service):
    parent_html = (STATIC / "parent.html").read_bytes()
    error_html = (STATIC / "expired.html").read_bytes()

    class Handler(BaseHTTPRequestHandler):
        server_version = "tvos"
        sys_version = ""

        def log_message(self, fmt, *args):  # 不记录路径：路径里有家长令牌
            if os.environ.get("TVOS_LOG") == "1":
                sys.stderr.write("%s %s\n" % (self.command, args[1] if len(args) > 1 else ""))

        def _send(self, status: int, body: bytes, ctype: str, extra: dict | None = None):
            self.send_response(status)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            # 链接里带着家长令牌：不能通过 Referer 泄露给任何第三方
            self.send_header("Referrer-Policy", "no-referrer")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("X-Frame-Options", "DENY")
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)

        def _json(self, status: int, obj: dict):
            self._send(status, json.dumps(obj, ensure_ascii=False).encode(), "application/json; charset=utf-8")

        def _body(self) -> dict:
            n = int(self.headers.get("Content-Length") or 0)
            if n > MAX_BODY:
                raise ApiError(413, "too_large", "请求太大")
            try:
                v = json.loads(self.rfile.read(n) or b"{}")
            except ValueError:
                raise ApiError(400, "bad_json", "请求格式不对")
            if not isinstance(v, dict):
                raise ApiError(400, "bad_json", "请求格式不对")
            return v

        def _route(self, method: str):
            path = urlparse(self.path).path
            parts = [p for p in path.split("/") if p]
            try:
                if method == "GET" and path == "/healthz":
                    return self._json(200, {"ok": True})
                if method == "GET" and len(parts) == 2 and parts[0] == "b":
                    token = svc.bind(parts[1])
                    if token is None:
                        return self._send(410, error_html, "text/html; charset=utf-8")
                    return self._send(303, b"", "text/plain", {"Location": f"/p/{token}?new=1"})
                if method == "GET" and len(parts) == 2 and parts[0] == "p":
                    return self._send(200, parent_html, "text/html; charset=utf-8",
                                      {"Content-Security-Policy": "default-src 'self'; style-src 'self' 'unsafe-inline'; "
                                                                  "script-src 'self' 'unsafe-inline'; img-src 'self' data:"})
                if len(parts) >= 3 and parts[:2] == ["api", "tv"] and method == "POST":
                    fn = {"sync": svc.tv_sync, "pair": svc.tv_pair, "pair_status": svc.tv_pair_status,
                          "unbind_all": svc.tv_unbind_all}.get(parts[2])
                    if fn and len(parts) == 3:
                        return self._json(200, fn(self._body()))
                if len(parts) >= 4 and parts[:2] == ["api", "p"]:
                    token, action = parts[2], parts[3]
                    if method == "GET" and action == "status" and len(parts) == 4:
                        return self._json(200, svc.parent_status(token))
                    if method == "POST" and action == "cmd" and len(parts) == 4:
                        return self._json(200, svc.parent_cmd(token, self._body()))
                    if method == "POST" and action == "leave" and len(parts) == 4:
                        return self._json(200, svc.parent_leave(token))
                raise ApiError(404, "not_found", "没有这个地址")
            except ApiError as e:
                return self._json(e.status, {"error": e.code, "message": e.message})
            except Exception as e:  # pragma: no cover
                sys.stderr.write(f"error: {type(e).__name__}: {e}\n")
                return self._json(500, {"error": "server", "message": "服务器出错了，请稍后再试"})

        def do_GET(self):
            self._route("GET")

        def do_HEAD(self):
            self._route("GET")

        def do_POST(self):
            self._route("POST")

    return Handler


def build_server(port: int, db: str, public_url: str, license_key: str) -> ThreadingHTTPServer:
    store = Store(db)
    store.cleanup()
    svc = Service(store, Licenses(license_key), public_url)
    srv = ThreadingHTTPServer(("0.0.0.0", port), make_handler(svc))
    srv.daemon_threads = True
    srv.service = svc
    return srv


def main():
    port = int(os.environ.get("PORT", "8080"))
    public_url = os.environ.get("PUBLIC_URL", f"http://localhost:{port}")
    key = os.environ.get("LICENSE_PUBLIC_KEY", "").strip()
    db = os.environ.get("TVOS_DB", str(HERE / "data" / "tvos.db"))
    srv = build_server(port, db, public_url, key)
    print(f"tvos server on :{srv.server_address[1]}  public={public_url}  "
          f"会员校验={'开启' if key else '关闭（所有人可远程操作）'}", flush=True)

    def janitor():
        while True:
            time.sleep(3600)
            try:
                srv.service.s.cleanup()
            except Exception:
                pass

    threading.Thread(target=janitor, daemon=True).start()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
