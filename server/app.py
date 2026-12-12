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
import hmac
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
# 对外发布的文件（题库、适配档案、应用升级包），由部署工作流上传，这里只读地提供下载
DIST_TYPES = {".json": "application/json; charset=utf-8", ".apk": "application/vnd.android.package-archive",
              # 启蒙乐园的课程内容（用到时下载）
              ".webp": "image/webp", ".mp3": "audio/mpeg", ".zip": "application/zip"}

POLL_SEC = 15            # 电视同步间隔（由服务器下发，以后可按负载调整）
OFFLINE_SEC = 75         # 超过这么久没同步，认为电视关了
PAIR_TTL = 600           # 绑定二维码 10 分钟有效
CMD_TTL = 1800           # 指令 30 分钟内没送达就作废（电视一直关着，开机后不应该突然加时）
MAX_BODY = 16 * 1024
MAX_PARENTS = 8
MSG_KEEP = 30 * 86400    # 家人留言保留 30 天
MSG_TTL = 7 * 86400      # 7 天内电视没开机，留言就不再弹出
MSG_PER_DAY = 30         # 每台电视每天最多收 30 条留言
MSG_TEXT = 200           # 留言最多 200 字
MSG_PHOTO = 400 * 1024   # 照片最大 400KB（手机上先压缩成 JPEG）
MSG_BODY = 600 * 1024    # 带照片的留言请求最大 600KB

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
    # 改答题设置：参数借用 minutes 字段
    "set_grade": (0, 12),
    "set_interval": (5, 120),
    "set_count": (1, 10),
    # 作息提醒：一天里的第几分钟（睡觉时间 -1 表示关闭）；今晚晚点睡多少分钟
    "set_bedtime": (-1, 24 * 60 - 1),
    "set_wake": (0, 24 * 60 - 1),
    "bedtime_free": (1, 180),
}
REMOTE_FEATURE = "remote"
REPORT_FEATURE = "report"
PLAN_FEATURES = {"family": ["remote", "report", "textbook", "multi_child"], "basic": ["textbook"]}
ORDER_TTL = 600          # 收款码 10 分钟有效
ORDER_RE = re.compile(r"^TV[0-9A-Za-z]{10,30}$")
CODE_RE = re.compile(r"^[A-HJ-NP-Z2-9]{12}$")
REDEEM_TRIES = 10        # 每台电视每小时最多试 10 次激活码（防止猜码）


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
        v = self.verify_full(token, device)
        return (v[0], v[1]) if v else None

    def verify_full(self, token: str, device: str):
        """返回 (features, exp_ms, iat_ms)；无效返回 None"""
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
            return [str(f) for f in p.get("features", [])], int(p["exp"]), int(p.get("iat", 0))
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
CREATE TABLE IF NOT EXISTS orders (
  id TEXT PRIMARY KEY,
  device TEXT NOT NULL,
  plan TEXT NOT NULL,
  days INTEGER NOT NULL,
  amount INTEGER NOT NULL,
  code_url TEXT NOT NULL,
  created INTEGER NOT NULL,
  state TEXT NOT NULL DEFAULT 'pending',
  paid_at INTEGER NOT NULL DEFAULT 0,
  transaction_id TEXT NOT NULL DEFAULT '',
  queried INTEGER NOT NULL DEFAULT 0,
  req_date TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS orders_device ON orders(device, created);
CREATE TABLE IF NOT EXISTS trials (
  device TEXT PRIMARY KEY,
  at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS codes (
  code TEXT PRIMARY KEY,
  plan TEXT NOT NULL,
  days INTEGER NOT NULL,
  batch TEXT NOT NULL DEFAULT '',
  created INTEGER NOT NULL,
  used_by TEXT NOT NULL DEFAULT '',
  used_at INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS reports (
  device TEXT PRIMARY KEY,
  data TEXT NOT NULL,
  updated INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS messages (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  device TEXT NOT NULL,
  sender TEXT NOT NULL DEFAULT '',
  text TEXT NOT NULL DEFAULT '',
  photo BLOB,
  created INTEGER NOT NULL,
  seen INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS messages_device ON messages(device, seen);
CREATE TABLE IF NOT EXISTS licenses (
  device TEXT PRIMARY KEY,
  token TEXT NOT NULL,
  exp INTEGER NOT NULL
);
"""


class Store:
    def __init__(self, path: str):
        if path != ":memory:":
            Path(path).parent.mkdir(parents=True, exist_ok=True)
        self.db = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self.db.row_factory = sqlite3.Row
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.executescript(SCHEMA)
        # 老数据库升级：加上后来新增的列
        cols = {r[1] for r in self.db.execute("PRAGMA table_info(devices)")}
        if "revoked_at" not in cols:
            # 撤销/扣减会员的时间（毫秒）：这之前签发的证书一律不认（电视还拿着旧证书时，不会把会员"带回来"）
            self.db.execute("ALTER TABLE devices ADD COLUMN revoked_at INTEGER NOT NULL DEFAULT 0")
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
        # 半年没联网的电视：学习报告不再保留
        self.q("DELETE FROM reports WHERE updated < ?", t - 180 * 86400)
        # 家人留言（含照片）只留 30 天
        self.q("DELETE FROM messages WHERE created < ?", t - MSG_KEEP)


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
    for k in ("enabled", "locked", "paused", "parent_mode", "guard_on", "home_default", "overlay_on",
              "bedtime_on", "bedtime_now"):
        if isinstance(s.get(k), bool):
            out[k] = s[k]
    for k, lo, hi in (("free_left", -1, 7 * 86400), ("pause_left", 0, 7 * 86400), ("need", 0, 50), ("grade", 0, 12),
                      ("interval", 0, 1440), ("today_correct", 0, 100000), ("today_wrong", 0, 100000),
                      ("bedtime_sleep", 0, 1439), ("bedtime_wake", 0, 1439)):
        v = s.get(k)
        if isinstance(v, int) and not isinstance(v, bool):
            out[k] = max(lo, min(hi, v))
    return out


DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def _text(v, n: int) -> str:
    return v.strip()[:n] if isinstance(v, str) else ""


def _int(v, lo: int, hi: int) -> int:
    return max(lo, min(hi, v)) if isinstance(v, int) and not isinstance(v, bool) else lo


def clean_report(r) -> dict | None:
    """学习报告：最近 14 天各科对错 + 最近 30 道错题。只保留约定的字段并限制长度"""
    if not isinstance(r, dict):
        return None
    days = []
    for d in (r.get("days") or [])[:14] if isinstance(r.get("days"), list) else []:
        if not isinstance(d, dict) or not DATE_RE.match(str(d.get("d", ""))) or not isinstance(d.get("s"), dict):
            continue
        subj = {}
        for k, v in list(d["s"].items())[:16]:
            if isinstance(k, str) and 0 < len(k) <= 10 and isinstance(v, list) and len(v) == 2:
                subj[k] = [_int(v[0], 0, 10000), _int(v[1], 0, 10000)]
        days.append({"d": d["d"], "s": subj})
    mistakes = []
    for m in (r.get("mistakes") or [])[:30] if isinstance(r.get("mistakes"), list) else []:
        if not isinstance(m, dict) or not _text(m.get("q"), 300):
            continue
        mistakes.append({"s": _text(m.get("s"), 10), "g": _int(m.get("g"), 0, 12), "q": _text(m.get("q"), 300),
                         "a": _text(m.get("a"), 120), "p": _text(m.get("p"), 120), "e": _text(m.get("e"), 300),
                         "t": _int(m.get("t"), 1, 999), "at": _int(m.get("at"), 0, 2**31)})
    out = {"days": days, "mistakes": mistakes, "mistake_total": _int(r.get("mistake_total"), 0, 10000),
           "mastered": _int(r.get("mastered"), 0, 1000000), "grade": _int(r.get("grade"), 0, 12)}
    kid = clean_kid(r.get("kid"))
    if kid is not None:
        out["kid"] = kid
    return out


def clean_kid(k) -> dict | None:
    """启蒙乐园的学习日记：最近 14 天每天学了几课(l)、玩了几次游戏(g)、听了几个故事(s)，最近学的 10 样东西"""
    if not isinstance(k, dict):
        return None
    days = []
    for d in (k.get("days") or [])[:14] if isinstance(k.get("days"), list) else []:
        if isinstance(d, dict) and DATE_RE.match(str(d.get("d", ""))):
            days.append({"d": d["d"], **{x: _int(d.get(x), 0, 1000) for x in ("l", "g", "s")}})
    recent = []
    for x in (k.get("recent") or [])[:10] if isinstance(k.get("recent"), list) else []:
        if isinstance(x, dict) and x.get("k") in ("l", "g", "s") and _text(x.get("t"), 30) and DATE_RE.match(str(x.get("d", ""))):
            recent.append({"k": x["k"], "t": _text(x["t"], 30), "d": x["d"]})
    return {"days": days, "recent": recent, **{x: _int(k.get(x), 0, 1000000) for x in ("stars", "lessons", "streak", "badges")}}


class Service:
    def __init__(self, store: Store, licenses: Licenses, public_url: str, pay=None, issuer=None, plans=None,
                 trial_days: int = 0, admin_token: str = ""):
        self.s = store
        self.lic = licenses
        self.public_url = public_url.rstrip("/")
        self.pay = pay          # pay.HuifuPay；没配置汇付商户时为 None
        self.issuer = issuer    # pay.Issuer；没配置签发私钥时为 None
        self.plans = plans or []
        self.trial_days = trial_days if issuer else 0
        self.admin_token = admin_token if len(admin_token) >= 16 else ""  # 太短的口令不安全，视为没配置
        self._redeem_tries = {}
        self.pay_errors = []  # 最近的支付错误（只在内存里，给管理后台看，方便排查）
        self._admin_fails = []

    @property
    def pay_enabled(self) -> bool:
        return bool(self.pay and self.issuer and self.plans)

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
        seen = [int(a) for a in body.get("msg_seen", []) if isinstance(a, int) and not isinstance(a, bool)][:100]
        for a in seen:
            self.s.q("UPDATE messages SET seen=? WHERE id=? AND device=? AND seen=0", t, a, code)
        lic = body.get("license")
        self._note_license(dev, lic)
        self.s.q("UPDATE devices SET last_seen=?, status=? WHERE code=?",
                 t, json.dumps(clean_status(body.get("status"))), code)
        rep = clean_report(body.get("report"))
        if rep is not None:
            self.s.q("INSERT OR REPLACE INTO reports(device, data, updated) VALUES(?,?,?)", code, json.dumps(rep, ensure_ascii=False), t)
        mine = self.s.one("SELECT token FROM licenses WHERE device=?", code)
        cmds = self.s.q("SELECT id, type, minutes FROM commands WHERE device=? AND acked=0 AND created>=? ORDER BY id",
                        code, t - CMD_TTL)
        parents = self.s.one("SELECT COUNT(*) n FROM parents WHERE device=?", code)["n"]
        msgs = self.s.q("SELECT id, sender, text, photo IS NOT NULL has_photo, created FROM messages "
                        "WHERE device=? AND seen=0 AND created>=? ORDER BY id LIMIT 5", code, t - MSG_TTL)
        out = {
            "poll": POLL_SEC,
            "parents": parents,
            "commands": [{"id": c["id"], "type": c["type"], "minutes": c["minutes"]} for c in cmds],
            "messages": [{"id": m["id"], "from": m["sender"], "text": m["text"], "photo": bool(m["has_photo"]),
                          "at": m["created"]} for m in msgs],
        }
        if mine and mine["token"] != lic:
            out["license"] = mine["token"]  # 服务器上有更新的证书（刚付款/续费）：顺路带给电视
        return out

    def tv_msg_photo(self, body: dict) -> bytes:
        """电视取留言里的照片（只能取发给自己的）"""
        dev = self._device(body)
        mid = body.get("id")
        if not isinstance(mid, int) or isinstance(mid, bool):
            raise ApiError(400, "bad_id", "留言编号不对")
        row = self.s.one("SELECT photo FROM messages WHERE id=? AND device=?", mid, dev["code"])
        if row is None or row["photo"] is None:
            raise ApiError(404, "no_photo", "照片不存在")
        return bytes(row["photo"])

    def _note_license(self, dev, lic):
        """电视带来的证书验证通过，就记下它的权益和到期时间（只会往后延，不会被旧证书覆盖）"""
        if not isinstance(lic, str) or not lic:
            return
        v = self.lic.verify_full(lic, dev["code"])
        if v and v[2] < dev["revoked_at"]:
            return  # 撤销之前签发的证书
        if v and v[1] // 1000 >= dev["member_exp"]:
            self.s.q("UPDATE devices SET features=?, member_exp=? WHERE code=?", json.dumps(v[0]), v[1] // 1000, dev["code"])

    # ---- 付款

    def tv_plans(self, body: dict) -> dict:
        dev = self._device(body, register=True)
        extra = {"trial_days": self.trial_days if self._trial_ok(dev) else 0, "codes": bool(self.issuer)}
        if not self.pay_enabled:
            return {"pay": False, "plans": [], **extra}
        return {"pay": True, "plans": [{k: p[k] for k in ("id", "name", "days", "price")} for p in self.plans], **extra}

    # ---- 试用和激活码

    def _trial_ok(self, dev) -> bool:
        """每台电视只能试用一次，而且只给从没开通过的"""
        if not self.trial_days or dev["member_exp"] > 0:
            return False
        code = dev["code"]
        return (self.s.one("SELECT 1 FROM trials WHERE device=?", code) is None
                and self.s.one("SELECT 1 FROM licenses WHERE device=?", code) is None)

    def tv_trial(self, body: dict) -> dict:
        dev = self._device(body, register=True)
        self._note_license(dev, body.get("license"))
        dev = self.s.one("SELECT * FROM devices WHERE code=?", dev["code"])
        if not self._trial_ok(dev):
            raise ApiError(409, "trial_used", "这台电视已经试用过了")
        with self.s.lock:
            cur = self.s.db.execute("INSERT OR IGNORE INTO trials(device, at) VALUES(?,?)", (dev["code"], now()))
            if cur.rowcount == 0:
                raise ApiError(409, "trial_used", "这台电视已经试用过了")
            token = self._grant(dev["code"], "family", self.trial_days)
        return {"license": token, "days": self.trial_days}

    def tv_redeem(self, body: dict) -> dict:
        dev = self._device(body, register=True)
        if not self.issuer:
            raise ApiError(503, "codes_disabled", "暂时不能使用激活码，请联系客服")
        t = now()
        tries = [x for x in self._redeem_tries.get(dev["code"], []) if x > t - 3600]
        if len(tries) >= REDEEM_TRIES:
            raise ApiError(429, "too_fast", "尝试次数太多，请一小时后再试")
        self._redeem_tries[dev["code"]] = tries + [t]
        code = re.sub(r"[\s-]", "", str(body.get("code", ""))).upper()
        if not CODE_RE.match(code):
            raise ApiError(400, "bad_code", "激活码格式不对，应为 12 位字母和数字")
        self._note_license(dev, body.get("license"))  # 在现有到期日上累加
        with self.s.lock:
            cur = self.s.db.execute("UPDATE codes SET used_by=?, used_at=? WHERE code=? AND used_by=''", (dev["code"], t, code))
            if cur.rowcount == 0:
                raise ApiError(404, "code_invalid", "激活码不对，或者已经被用过了")
            c = self.s.db.execute("SELECT plan, days FROM codes WHERE code=?", (code,)).fetchone()
            token = self._grant(dev["code"], c["plan"], c["days"])
        self._redeem_tries.pop(dev["code"], None)
        return {"license": token, "days": c["days"]}

    def _grant(self, device: str, kind: str, days: int) -> str:
        """给一台电视加 days 天会员，在现有到期日上累加。必须在持有 self.s.lock 时调用"""
        db = self.s.db
        features = PLAN_FEATURES.get(kind, PLAN_FEATURES["family"])
        dev = db.execute("SELECT member_exp FROM devices WHERE code=?", (device,)).fetchone()
        cur = db.execute("SELECT exp FROM licenses WHERE device=?", (device,)).fetchone()
        start = max(cur["exp"] if cur else 0, (dev["member_exp"] if dev else 0) * 1000)
        token, exp = self.issuer.issue(device, kind, features, start, days)
        db.execute("INSERT INTO licenses(device, token, exp) VALUES(?,?,?) "
                   "ON CONFLICT(device) DO UPDATE SET token=excluded.token, exp=excluded.exp", (device, token, exp))
        db.execute("UPDATE devices SET features=?, member_exp=? WHERE code=?", (json.dumps(features), exp // 1000, device))
        return token

    def tv_order(self, body: dict) -> dict:
        dev = self._device(body, register=True)
        if not self.pay_enabled:
            raise ApiError(503, "pay_disabled", "暂时不能在线付款，请联系客服开通")
        plan = next((p for p in self.plans if p["id"] == str(body.get("plan", ""))), None)
        if plan is None:
            raise ApiError(400, "bad_plan", "没有这个套餐")
        self._note_license(dev, body.get("license"))  # 续费要在现有到期日上累加
        code, t = dev["code"], now()
        old = self.s.one("SELECT * FROM orders WHERE device=? AND plan=? AND amount=? AND state='pending' AND created>=? "
                         "ORDER BY created DESC LIMIT 1", code, plan["id"], plan["price"], t - ORDER_TTL + 120)
        if old:  # 同一个套餐刚下过单：用同一个收款码，不重复向汇付下单
            return self._order_json(old, plan)
        if self.s.one("SELECT COUNT(*) n FROM orders WHERE device=? AND created>=?", code, t - 600)["n"] >= 10:
            raise ApiError(429, "too_fast", "操作太频繁，请 10 分钟后再试")
        oid = "TV" + time.strftime("%y%m%d%H%M%S", time.gmtime(t)) + secrets.token_hex(6)
        try:
            url, req_date = self.pay.create(oid, f"简桌面家长会员·{plan['name']}", plan["price"], ORDER_TTL)
        except Exception as e:
            sys.stderr.write(f"pay error: {e}\n")
            self.pay_errors = ([{"at": now(), "device": code, "plan": plan["id"], "error": str(e)[:300]}] + self.pay_errors)[:20]
            raise ApiError(502, "pay_failed", "获取收款码失败，请稍后再试")
        self.s.q("INSERT INTO orders(id, device, plan, days, amount, code_url, created, req_date) VALUES(?,?,?,?,?,?,?,?)",
                 oid, code, plan["id"], plan["days"], plan["price"], url, t, req_date)
        return self._order_json(self.s.one("SELECT * FROM orders WHERE id=?", oid), plan)

    def _order_json(self, o, plan) -> dict:
        return {"order": o["id"], "code_url": o["code_url"], "amount": o["amount"], "name": plan["name"],
                "expires_in": max(0, o["created"] + ORDER_TTL - now())}

    def tv_order_status(self, body: dict) -> dict:
        dev = self._device(body)
        oid = str(body.get("order", ""))
        o = self.s.one("SELECT * FROM orders WHERE id=? AND device=?", oid, dev["code"]) if ORDER_RE.match(oid) else None
        if o is None:
            raise ApiError(404, "unknown_order", "没有这个订单")
        t = now()
        # 支付通知偶尔会晚到或丢失：下单 8 秒后还没结果，就每 5 秒主动去查一次
        if o["state"] == "pending" and self.pay and t - o["created"] >= 8 and t - o["queried"] >= 5:
            self.s.q("UPDATE orders SET queried=? WHERE id=?", t, oid)
            try:
                r = self.pay.query(oid, o["req_date"])
                if r["paid"]:
                    self.fulfill(oid, r["amount"], r["txn"])
            except Exception as e:
                sys.stderr.write(f"pay query error: {e}\n")
            o = self.s.one("SELECT * FROM orders WHERE id=?", oid)
        out = {"paid": o["state"] == "paid", "expired": o["state"] == "pending" and t > o["created"] + ORDER_TTL + 60}
        if out["paid"]:
            out["license"] = self.s.one("SELECT token FROM licenses WHERE device=?", dev["code"])["token"]
        return out

    def fulfill(self, oid: str, amount: int, transaction_id: str):
        """订单付款成功：签发证书。可以重复调用（通知重发、查单和通知同时到），只生效一次"""
        with self.s.lock:
            db = self.s.db
            o = db.execute("SELECT * FROM orders WHERE id=?", (oid,)).fetchone()
            if o is None:
                raise ApiError(404, "unknown_order", "没有这个订单")
            if o["state"] == "paid":
                return
            if amount != o["amount"]:
                db.execute("UPDATE orders SET state='mismatch', transaction_id=? WHERE id=?", (transaction_id, oid))
                raise ApiError(400, "amount_mismatch", "金额不对")
            plan = next((p for p in self.plans if p["id"] == o["plan"]), None)
            self._grant(o["device"], plan["plan"] if plan else "family", o["days"])
            db.execute("UPDATE orders SET state='paid', paid_at=?, transaction_id=? WHERE id=?", (now(), transaction_id, oid))

    def pay_notify(self, raw: bytes) -> str:
        """处理汇付的异步通知，返回要应答的字符串。同一条通知可能来多次"""
        if not self.pay:
            raise ApiError(404, "not_found", "没有这个地址")
        tx = self.pay.parse_notify(raw)  # 验签失败会抛异常
        oid = tx["order"]
        if tx["paid"] and tx["huifu_id"] == self.pay.huifu_id and ORDER_RE.match(oid):
            try:
                self.fulfill(oid, tx["amount"], tx["txn"])
            except ApiError as e:  # 金额不对、订单不存在：记下来，不开通；照常应答，免得汇付一直重发
                sys.stderr.write(f"notify not fulfilled: {oid} {e.code}\n")
        return "RECV_ORD_ID_" + oid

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

    def _member(self, dev, feature: str = REMOTE_FEATURE) -> tuple[bool, int]:
        if not self.lic.enforced:
            return True, 0
        ok = feature in json.loads(dev["features"]) and dev["member_exp"] > now()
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
        # 学习报告和错题本是会员功能：没开通时只告诉家长"记了多少错题"，引导开通
        rep_row = self.s.one("SELECT data, updated FROM reports WHERE device=?", p["device"])
        rep = json.loads(rep_row["data"]) if rep_row else None
        if self._member(dev, REPORT_FEATURE)[0]:
            report = {"locked": False, "data": rep, "ago": t - rep_row["updated"] if rep_row else None}
        else:
            report = {"locked": True}
        return {
            "report": report,
            "device": "-".join(p["device"][i:i + 4] for i in range(0, 10, 4)),
            "online": dev["last_seen"] > 0 and age <= OFFLINE_SEC,
            "last_seen_ago": age if dev["last_seen"] else None,
            "status": st,
            "member": member,
            "member_required": self.lic.enforced,
            "member_exp": exp,
            "messages": self._messages(p["device"], t),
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

    def parent_msg(self, token: str, body: dict) -> dict:
        """家人留言：文字和照片发到电视上。不需要会员"""
        p = self._parent(token)
        text = _text(body.get("text"), MSG_TEXT)
        sender = _text(body.get("from"), 8)
        photo = None
        if body.get("photo"):
            try:
                photo = base64.b64decode(str(body["photo"]), validate=True)
            except ValueError:
                raise ApiError(400, "bad_photo", "照片格式不对")
            if len(photo) > MSG_PHOTO:
                raise ApiError(413, "photo_too_large", "照片太大了")
            if not photo.startswith(b"\xff\xd8\xff"):
                raise ApiError(400, "bad_photo", "照片格式不对（只支持 JPEG）")
        if not text and photo is None:
            raise ApiError(400, "empty", "写点什么再发吧")
        t = now()
        n = self.s.one("SELECT COUNT(*) n FROM messages WHERE device=? AND created>=?", p["device"], t - 86400)["n"]
        if n >= MSG_PER_DAY:
            raise ApiError(429, "too_many", "今天发的留言太多了，明天再发吧")
        with self.s.lock:
            cur = self.s.db.execute("INSERT INTO messages(device, sender, text, photo, created) VALUES(?,?,?,?,?)",
                                    (p["device"], sender, text, photo, t))
            mid = cur.lastrowid
        return {"id": mid}

    def _messages(self, device: str, t: int) -> list:
        rows = self.s.q("SELECT id, sender, text, photo IS NOT NULL has_photo, created, seen FROM messages "
                        "WHERE device=? ORDER BY id DESC LIMIT 10", device)
        return [{"id": m["id"], "from": m["sender"], "text": m["text"], "photo": bool(m["has_photo"]),
                 "ago": t - m["created"],
                 "state": "seen" if m["seen"] else ("expired" if t - m["created"] > MSG_TTL else "pending")} for m in rows]

    def parent_leave(self, token: str) -> dict:
        p = self._parent(token)
        self.s.q("DELETE FROM parents WHERE token_hash=?", p["token_hash"])
        return {}


    # ---- 管理后台（需要 ADMIN_TOKEN）

    def admin_check(self, header: str):
        t = now()
        self._admin_fails = [x for x in self._admin_fails if x > t - 600]
        if not self.admin_token:
            raise ApiError(404, "not_found", "没有这个地址")
        if len(self._admin_fails) >= 20:
            raise ApiError(429, "too_fast", "口令错误次数太多，请 10 分钟后再试")
        given = header[7:] if header.startswith("Bearer ") else ""
        if not hmac.compare_digest(given.encode(), self.admin_token.encode()):
            self._admin_fails.append(t)
            raise ApiError(401, "unauthorized", "口令不对")

    def admin_summary(self) -> dict:
        t = now()
        n = lambda sql, *a: self.s.one(sql, *a)[0] or 0
        t0 = now()
        pay_errors = [{**e, "ago": t0 - e["at"]} for e in self.pay_errors]
        return {
            "pay_errors": pay_errors,
            "devices": n("SELECT COUNT(*) FROM devices"),
            "active_1d": n("SELECT COUNT(*) FROM devices WHERE last_seen>=?", t - 86400),
            "active_7d": n("SELECT COUNT(*) FROM devices WHERE last_seen>=?", t - 7 * 86400),
            "new_7d": n("SELECT COUNT(*) FROM devices WHERE created>=?", t - 7 * 86400),
            "members": n("SELECT COUNT(*) FROM devices WHERE member_exp>?", t),
            "bound": n("SELECT COUNT(DISTINCT device) FROM parents"),
            "guard_off": n("SELECT COUNT(*) FROM devices WHERE last_seen>=? AND status LIKE '%\"guard_on\": false%'", t - 86400),
            "trials": n("SELECT COUNT(*) FROM trials"),
            "orders_30d": n("SELECT COUNT(*) FROM orders WHERE created>=?", t - 30 * 86400),
            "paid_30d": n("SELECT COUNT(*) FROM orders WHERE state='paid' AND paid_at>=?", t - 30 * 86400),
            "revenue_30d": n("SELECT SUM(amount) FROM orders WHERE state='paid' AND paid_at>=?", t - 30 * 86400),
            "revenue_total": n("SELECT SUM(amount) FROM orders WHERE state='paid'"),
            "codes": n("SELECT COUNT(*) FROM codes"),
            "codes_used": n("SELECT COUNT(*) FROM codes WHERE used_by<>''"),
            "pay_enabled": self.pay_enabled,
        }

    def admin_orders(self) -> dict:
        t = now()
        rows = self.s.q("SELECT id, device, plan, amount, state, created, paid_at FROM orders ORDER BY created DESC LIMIT 50")
        return {"orders": [{**dict(r), "ago": t - r["created"]} for r in rows]}

    def admin_device(self, body: dict) -> dict:
        code = re.sub(r"[\s-]", "", str(body.get("device", ""))).upper()
        d = self.s.one("SELECT * FROM devices WHERE code=?", code) if DEVICE_RE.match(code) else None
        if d is None:
            raise ApiError(404, "unknown_device", "没有这台电视（它还没连过服务器）")
        t = now()
        return {
            "device": code, "created_ago": t - d["created"], "last_seen_ago": (t - d["last_seen"]) if d["last_seen"] else None,
            "member_exp": d["member_exp"], "member": d["member_exp"] > t, "features": json.loads(d["features"]),
            "status": json.loads(d["status"]),
            "parents": self.s.one("SELECT COUNT(*) n FROM parents WHERE device=?", code)["n"],
            "trial_used": self.s.one("SELECT 1 FROM trials WHERE device=?", code) is not None,
            "orders": [dict(r) for r in self.s.q("SELECT id, plan, amount, state, created FROM orders WHERE device=? "
                                                 "ORDER BY created DESC LIMIT 10", code)],
        }

    def admin_grant(self, body: dict) -> dict:
        """人工加会员天数：补偿、换电视、线下收款等"""
        if not self.issuer:
            raise ApiError(503, "no_issuer", "服务器没有配置签发私钥")
        code = re.sub(r"[\s-]", "", str(body.get("device", ""))).upper()
        days, kind = body.get("days"), str(body.get("plan", "family"))
        if not DEVICE_RE.match(code) or not isinstance(days, int) or isinstance(days, bool) or not 1 <= days <= 3660 \
                or kind not in PLAN_FEATURES:
            raise ApiError(400, "bad_request", "本机编号、天数（1～3660）或套餐不对")
        with self.s.lock:
            if self.s.db.execute("SELECT 1 FROM devices WHERE code=?", (code,)).fetchone() is None:
                raise ApiError(404, "unknown_device", "没有这台电视（它还没连过服务器）")
            self._grant(code, kind, days)
        return self.admin_device({"device": code})

    REVOKE_GRACE_MS = 3600_000  # 撤销证书的有效期：旧版电视只接受"还没过期"的证书，所以给它留一小时去取

    def _reduce(self, device: str, days: int | None) -> None:
        """扣减会员天数；days 为 None 或扣完不足一小时时，撤销全部会员。必须在持有 self.s.lock 时调用"""
        db = self.s.db
        dev = db.execute("SELECT member_exp, features FROM devices WHERE code=?", (device,)).fetchone()
        cur = db.execute("SELECT exp FROM licenses WHERE device=?", (device,)).fetchone()
        t_ms = int(time.time() * 1000)  # 精确到毫秒：同一秒里早一点签发的旧证书也要认出来
        exp = max(cur["exp"] if cur else 0, dev["member_exp"] * 1000)
        new_exp = None if days is None else exp - days * 86400_000
        if new_exp is None or new_exp <= t_ms + self.REVOKE_GRACE_MS:
            # 全部撤销：签一张"没有任何权益"的新证书，电视取到后马上失效；服务器这边立刻失效
            token, _ = self.issuer.issue_until(device, "revoked", [], t_ms + self.REVOKE_GRACE_MS)
            db.execute("INSERT INTO licenses(device, token, exp) VALUES(?,?,?) "
                       "ON CONFLICT(device) DO UPDATE SET token=excluded.token, exp=excluded.exp", (device, token, t_ms))
            db.execute("UPDATE devices SET features='[]', member_exp=?, revoked_at=? WHERE code=?", (now(), t_ms, device))
            return
        features = json.loads(dev["features"]) or PLAN_FEATURES["family"]
        token, _ = self.issuer.issue_until(device, "family", features, new_exp)
        db.execute("INSERT INTO licenses(device, token, exp) VALUES(?,?,?) "
                   "ON CONFLICT(device) DO UPDATE SET token=excluded.token, exp=excluded.exp", (device, token, new_exp))
        db.execute("UPDATE devices SET member_exp=?, revoked_at=? WHERE code=?", (new_exp // 1000, t_ms, device))

    def admin_reduce(self, body: dict) -> dict:
        """扣减会员天数或撤销全部会员（退款、误开通）"""
        if not self.issuer:
            raise ApiError(503, "no_issuer", "服务器没有配置签发私钥")
        code = re.sub(r"[\s-]", "", str(body.get("device", ""))).upper()
        days = body.get("days")
        if not DEVICE_RE.match(code) or not (days == "all" or (isinstance(days, int) and not isinstance(days, bool) and 1 <= days <= 36600)):
            raise ApiError(400, "bad_request", "本机编号或天数不对")
        with self.s.lock:
            if self.s.db.execute("SELECT 1 FROM devices WHERE code=?", (code,)).fetchone() is None:
                raise ApiError(404, "unknown_device", "没有这台电视（它还没连过服务器）")
            self._reduce(code, None if days == "all" else days)
        return self.admin_device({"device": code})

    def admin_refund(self, body: dict) -> dict:
        """订单退款：把这笔订单买的天数扣掉，订单标为已退款。钱要在汇付后台退"""
        if not self.issuer:
            raise ApiError(503, "no_issuer", "服务器没有配置签发私钥")
        oid = str(body.get("order", ""))
        with self.s.lock:
            o = self.s.db.execute("SELECT * FROM orders WHERE id=?", (oid,)).fetchone()
            if o is None:
                raise ApiError(404, "unknown_order", "没有这个订单")
            if o["state"] != "paid":
                raise ApiError(409, "not_paid", "只有已付款的订单才能退款")
            self._reduce(o["device"], o["days"])
            self.s.db.execute("UPDATE orders SET state='refunded' WHERE id=?", (oid,))
        return self.admin_device({"device": o["device"]})

    def admin_codes(self, body: dict) -> dict:
        """批量生成激活码（给淘宝、社群、送礼等渠道用）"""
        if not self.issuer:
            raise ApiError(503, "no_issuer", "服务器没有配置签发私钥")
        count, days, kind = body.get("count"), body.get("days"), str(body.get("plan", "family"))
        batch = str(body.get("batch", ""))[:40]
        ok = lambda v, lo, hi: isinstance(v, int) and not isinstance(v, bool) and lo <= v <= hi
        if not ok(count, 1, 500) or not ok(days, 1, 3660) or kind not in PLAN_FEATURES:
            raise ApiError(400, "bad_request", "数量（1～500）、天数（1～3660）或套餐不对")
        t, out = now(), []
        with self.s.lock:
            while len(out) < count:
                c = "".join(secrets.choice(ALPHABET) for _ in range(12))
                if self.s.db.execute("INSERT OR IGNORE INTO codes(code, plan, days, batch, created) VALUES(?,?,?,?,?)",
                                     (c, kind, days, batch, t)).rowcount:
                    out.append("-".join(c[i:i + 4] for i in range(0, 12, 4)))
        return {"codes": out, "days": days, "plan": kind, "batch": batch}


# ---------------------------------------------------------------- HTTP

def make_handler(svc: Service):
    parent_html = (STATIC / "parent.html").read_bytes()
    admin_html = (STATIC / "admin.html").read_bytes()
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

        def _dist(self, rel: str):
            """提供 /dist/ 下的文件：只认白名单后缀，不能跳出目录"""
            root = getattr(svc, "dist_dir", None)
            if root is None or not re.fullmatch(r"[A-Za-z0-9._/-]{1,200}", rel) or ".." in rel.split("/"):
                raise ApiError(404, "not_found", "没有这个文件")
            f = (root / rel).resolve()
            ctype = DIST_TYPES.get(f.suffix.lower())
            if ctype is None or not f.is_file() or root.resolve() not in f.parents:
                raise ApiError(404, "not_found", "没有这个文件")
            st = f.stat()
            etag = f'"{st.st_size:x}-{int(st.st_mtime):x}"'
            # 清单类文件每次都要回来问一下有没有更新；其余文件内容不变时直接用缓存
            # 启蒙乐园内容文件名由内容决定（enlighten/f/<指纹>），内容不会变，可以长期缓存
            cache = "no-cache" if f.name in ("index.json", "update.json") else (
                "public, max-age=31536000, immutable" if rel.startswith("enlighten/f/") else "public, max-age=300")
            if self.headers.get("If-None-Match") == etag:
                self.send_response(304)
                self.send_header("ETag", etag)
                self.send_header("Cache-Control", cache)
                self.end_headers()
                return
            self.send_response(200)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(st.st_size))
            self.send_header("ETag", etag)
            self.send_header("Cache-Control", cache)
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers()
            if self.command != "HEAD":
                with f.open("rb") as fh:
                    while chunk := fh.read(64 * 1024):
                        self.wfile.write(chunk)

        def _json(self, status: int, obj: dict):
            self._send(status, json.dumps(obj, ensure_ascii=False).encode(), "application/json; charset=utf-8")

        def _body(self, limit: int = MAX_BODY) -> dict:
            n = int(self.headers.get("Content-Length") or 0)
            if n > limit:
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
                if method == "GET" and path.startswith("/dist/"):
                    return self._dist(path[len("/dist/"):])
                if method == "GET" and len(parts) == 2 and parts[0] == "l":
                    # 本机的会员证书（绑定本机编号、带签名，公开也没关系）；电视会员页和后台定期来取
                    code = parts[1].upper()
                    row = svc.s.one("SELECT token FROM licenses WHERE device=?", code) if DEVICE_RE.match(code) else None
                    if row is None:
                        raise ApiError(404, "no_license", "这台电视还没有证书")
                    return self._send(200, row["token"].encode(), "text/plain; charset=utf-8")
                if method == "GET" and len(parts) == 2 and parts[0] == "b":
                    token = svc.bind(parts[1])
                    if token is None:
                        return self._send(410, error_html, "text/html; charset=utf-8")
                    return self._send(303, b"", "text/plain", {"Location": f"/p/{token}?new=1"})
                if method == "GET" and len(parts) == 2 and parts[0] == "p":
                    return self._send(200, parent_html, "text/html; charset=utf-8",
                                      {"Content-Security-Policy": "default-src 'self'; style-src 'self' 'unsafe-inline'; "
                                                                  "script-src 'self' 'unsafe-inline'; img-src 'self' data:"})
                if method == "POST" and path == "/api/tv/msg_photo":
                    return self._send(200, svc.tv_msg_photo(self._body()), "image/jpeg")
                if len(parts) >= 3 and parts[:2] == ["api", "tv"] and method == "POST":
                    fn = {"sync": svc.tv_sync, "pair": svc.tv_pair, "pair_status": svc.tv_pair_status,
                          "unbind_all": svc.tv_unbind_all, "plans": svc.tv_plans, "order": svc.tv_order,
                          "order_status": svc.tv_order_status, "trial": svc.tv_trial, "redeem": svc.tv_redeem}.get(parts[2])
                    if fn and len(parts) == 3:
                        return self._json(200, fn(self._body()))
                if method == "GET" and path == "/admin" and svc.admin_token:
                    return self._send(200, admin_html, "text/html; charset=utf-8",
                                      {"Content-Security-Policy": "default-src 'self'; style-src 'self' 'unsafe-inline'; "
                                                                  "script-src 'self' 'unsafe-inline'"})
                if len(parts) == 3 and parts[:2] == ["api", "admin"]:
                    svc.admin_check(self.headers.get("Authorization", ""))
                    if method == "GET" and parts[2] == "summary":
                        return self._json(200, svc.admin_summary())
                    if method == "GET" and parts[2] == "orders":
                        return self._json(200, svc.admin_orders())
                    fn = {"device": svc.admin_device, "grant": svc.admin_grant, "codes": svc.admin_codes,
                          "reduce": svc.admin_reduce, "refund": svc.admin_refund}.get(parts[2])
                    if method == "POST" and fn:
                        return self._json(200, fn(self._body()))
                if method == "POST" and path == "/api/pay/huifu/notify":
                    n = int(self.headers.get("Content-Length") or 0)
                    if n > 64 * 1024:
                        raise ApiError(413, "too_large", "请求太大")
                    try:
                        reply = svc.pay_notify(self.rfile.read(n))
                    except ApiError:
                        raise
                    except Exception as e:  # 验签失败：拒绝
                        sys.stderr.write(f"notify rejected: {e}\n")
                        return self._send(400, b"invalid", "text/plain; charset=utf-8")
                    return self._send(200, reply.encode(), "text/plain; charset=utf-8")
                if len(parts) >= 4 and parts[:2] == ["api", "p"]:
                    token, action = parts[2], parts[3]
                    if method == "GET" and action == "status" and len(parts) == 4:
                        return self._json(200, svc.parent_status(token))
                    if method == "POST" and action == "cmd" and len(parts) == 4:
                        return self._json(200, svc.parent_cmd(token, self._body()))
                    if method == "POST" and action == "msg" and len(parts) == 4:
                        return self._json(200, svc.parent_msg(token, self._body(MSG_BODY)))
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


def build_server(port: int, db: str, public_url: str, license_key: str, pay=None, issuer=None, plans=None,
                 trial_days: int = 0, admin_token: str = "", dist_dir: str | None = None) -> ThreadingHTTPServer:
    store = Store(db)
    store.cleanup()
    svc = Service(store, Licenses(license_key), public_url, pay, issuer, plans, trial_days, admin_token)
    svc.dist_dir = Path(dist_dir) if dist_dir and Path(dist_dir).is_dir() else None
    srv = ThreadingHTTPServer((os.environ.get("HOST", "0.0.0.0"), port), make_handler(svc))
    srv.daemon_threads = True
    srv.service = svc
    return srv


def load_env_file(path: str) -> dict:
    """读取 KEY=VALUE 格式的配置文件（# 开头是注释）。值两边成对的单引号或双引号会去掉，里面的内容原样保留。
    不覆盖已经存在的环境变量。返回读到的内容（测试用）"""
    out = {}
    for n, line in enumerate(Path(path).read_text(encoding="utf-8").splitlines(), 1):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        k, sep, v = line.partition("=")
        k, v = k.strip(), v.strip()
        if not sep or not re.fullmatch(r"[A-Z_][A-Z0-9_]*", k):
            sys.exit(f"配置文件 {path} 第 {n} 行看不懂：{line[:40]}")
        if len(v) >= 2 and v[0] == v[-1] and v[0] in "'\"":
            v = v[1:-1]
        out[k] = v
        os.environ.setdefault(k, v)
    return out


def main():
    if os.environ.get("TVOS_ENV_FILE"):
        load_env_file(os.environ["TVOS_ENV_FILE"])
    port = int(os.environ.get("PORT", "8080"))
    public_url = os.environ.get("PUBLIC_URL", f"http://localhost:{port}")
    key = os.environ.get("LICENSE_PUBLIC_KEY", "").strip()
    db = os.environ.get("TVOS_DB", str(HERE / "data" / "tvos.db"))
    pay = issuer = None
    plans = []
    if os.environ.get("LICENSE_PRIVATE_KEY") or os.environ.get("HUIFU_SYS_ID"):
        import pay as paylib
        pem = paylib.read_secret(os.environ.get("LICENSE_PRIVATE_KEY", ""), "PRIVATE")
        if pem:
            issuer = paylib.Issuer(pem)
            if key and key != issuer.public_b64():
                sys.exit("LICENSE_PUBLIC_KEY 和 LICENSE_PRIVATE_KEY 不是一对：这样签发的证书电视不认，请检查配置")
            key = issuer.public_b64()
        try:
            pay = paylib.HuifuPay.from_env(public_url)
        except ValueError as e:
            sys.exit(str(e))
        plans = paylib.load_plans(os.environ.get("PLANS", ""))
        if pay and not (issuer and plans):
            sys.exit("配置了汇付支付，还需要 LICENSE_PRIVATE_KEY（签发证书用）和 PLANS（套餐和价格）")
    admin_token = os.environ.get("ADMIN_TOKEN", "").strip()
    if admin_token and len(admin_token) < 16:
        sys.exit("ADMIN_TOKEN 太短了，至少 16 个字符（建议用 python3 -c 'import secrets;print(secrets.token_urlsafe(24))' 生成）")
    srv = build_server(port, db, public_url, key, pay, issuer, plans,
                       int(os.environ.get("TRIAL_DAYS", "7") or 0), admin_token,
                       os.environ.get("TVOS_DIST", str(HERE.parent / "dist")))
    print(f"tvos server on :{srv.server_address[1]}  public={public_url}  "
          f"会员校验={'开启' if key else '关闭（所有人可远程操作）'}  "
          f"在线付款={'开启' if srv.service.pay_enabled else '关闭'}  "
          f"试用={srv.service.trial_days}天  管理后台={'开启 /admin' if srv.service.admin_token else '关闭'}", flush=True)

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
