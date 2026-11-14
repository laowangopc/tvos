"""汇付（斗拱）统一收银台支付 与 会员证书签发。

流程：服务器调"H5/PC 预下单"拿到收银台链接 jump_url，电视把它显示成二维码；
家长用微信、支付宝或云闪付扫码，在汇付的收银台页面付款；
汇付把结果异步通知到 /api/pay/huifu/notify，验签、核对金额后签发会员证书。

接口依据（汇付开放平台文档，2026-10 版）：
  预下单  POST /v2/trade/hosting/payment/preorder
  查询    POST /v2/trade/hosting/payment/queryorderinfo
  签名    对 data 按参数名排序后的 JSON 串做 SHA256WithRSA，Base64
  通知    表单 POST，字段 resp_data（JSON 串）和 sign；对 resp_data 原文验签；应答 RECV_ORD_ID_<req_seq_id>

需要 cryptography。环境变量见 .env.example。
"""
import base64
import json
import os
import secrets
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, padding

HUIFU_API = "https://api.huifu.com"
OK = "00000000"
DAY_MS = 86400_000


def read_secret(value: str, kind: str = "") -> bytes:
    """密钥可以是：PEM 全文、文件路径，或汇付控台给的那种不带头尾的 Base64 串（kind 指明是 PRIVATE 还是 PUBLIC）"""
    v = (value or "").strip()
    if not v:
        return b""
    if not v.startswith("-----BEGIN") and len(v) < 300 and Path(v).exists():
        v = Path(v).read_text().strip()
    if v.startswith("-----BEGIN"):
        return v.replace("\\n", "\n").encode()
    body = "".join(v.split())
    lines = "\n".join(body[i:i + 64] for i in range(0, len(body), 64))
    return f"-----BEGIN {kind} KEY-----\n{lines}\n-----END {kind} KEY-----\n".encode()


class PayError(Exception):
    pass


def canonical(data: dict) -> str:
    """汇付的待签名串：第一层按参数名排序，紧凑格式，中文和斜杠不转义"""
    return json.dumps({k: data[k] for k in sorted(data) if data[k] is not None}, separators=(",", ":"), ensure_ascii=False)


def yuan(fen: int) -> str:
    return f"{fen // 100}.{fen % 100:02d}"


def to_fen(amount) -> int:
    """'12.30' → 1230；格式不对返回 -1"""
    try:
        whole, _, frac = str(amount).strip().partition(".")
        if not whole.isdigit() or (frac and not frac.isdigit()) or len(frac) > 2:
            return -1
        return int(whole) * 100 + int((frac + "00")[:2])
    except Exception:
        return -1


def beijing(fmt: str, t: float | None = None) -> str:
    return time.strftime(fmt, time.gmtime((time.time() if t is None else t) + 8 * 3600))


class HuifuPay:
    def __init__(self, sys_id: str, product_id: str, huifu_id: str, private_key_pem: bytes, huifu_public_key_pem: bytes,
                 project_id: str, project_title: str, notify_url: str, api_base: str = HUIFU_API):
        self.sys_id, self.product_id, self.huifu_id = sys_id, product_id, huifu_id or sys_id
        self.key = serialization.load_pem_private_key(private_key_pem, password=None)
        self.huifu_key = serialization.load_pem_public_key(huifu_public_key_pem)
        self.project_id, self.project_title = project_id, project_title
        self.notify_url = notify_url
        self.api_base = api_base.rstrip("/")

    @classmethod
    def from_env(cls, public_url: str):
        e = os.environ
        if not e.get("HUIFU_SYS_ID"):
            return None
        need = ["HUIFU_PRODUCT_ID", "HUIFU_PRIVATE_KEY", "HUIFU_PUBLIC_KEY", "HUIFU_PROJECT_ID"]
        missing = [k for k in need if not e.get(k, "").strip()]
        if missing:
            raise ValueError("汇付配置不完整，还缺：" + "、".join(missing))
        return cls(
            sys_id=e["HUIFU_SYS_ID"].strip(), product_id=e["HUIFU_PRODUCT_ID"].strip(),
            huifu_id=e.get("HUIFU_HUIFU_ID", "").strip(),
            private_key_pem=read_secret(e["HUIFU_PRIVATE_KEY"], "PRIVATE"),
            huifu_public_key_pem=read_secret(e["HUIFU_PUBLIC_KEY"], "PUBLIC"),
            project_id=e["HUIFU_PROJECT_ID"].strip(), project_title=e.get("HUIFU_PROJECT_TITLE", "简桌面").strip(),
            notify_url=public_url.rstrip("/") + "/api/pay/huifu/notify",
            api_base=e.get("HUIFU_API_BASE", HUIFU_API),
        )

    # ---- 签名

    def sign(self, text: str) -> str:
        return base64.b64encode(self.key.sign(text.encode(), padding.PKCS1v15(), hashes.SHA256())).decode()

    def verify(self, text: str, sign: str) -> bool:
        try:
            self.huifu_key.verify(base64.b64decode(sign), text.encode(), padding.PKCS1v15(), hashes.SHA256())
            return True
        except (InvalidSignature, ValueError, TypeError):
            return False

    # ---- 请求汇付

    def _call(self, path: str, data: dict) -> dict:
        body = json.dumps({"sys_id": self.sys_id, "product_id": self.product_id, "data": data, "sign": self.sign(canonical(data))},
                          ensure_ascii=False).encode()
        req = urllib.request.Request(self.api_base + path, data=body, method="POST",
                                     headers={"Content-Type": "application/json; charset=utf-8", "User-Agent": "tvos-server"})
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                raw = r.read()
        except urllib.error.HTTPError as e:
            raise PayError(f"汇付返回 {e.code}: {e.read().decode(errors='replace')[:300]}")
        except OSError as e:
            raise PayError(f"连不上汇付: {e}")
        try:
            resp = json.loads(raw)
            out = resp["data"]
        except (ValueError, KeyError, TypeError):
            raise PayError("汇付返回的内容看不懂")
        # 应答也带签名。这里只记录不拦截：连接本身是到 api.huifu.com 的 HTTPS，已经保证了来源；
        # 而重新排序序列化可能和汇付那边有细微差别，为此误拒真实订单得不偿失。（异步通知是另一回事，必须严格验签）
        if resp.get("sign") and not self.verify(canonical(out), resp["sign"]):
            sys.stderr.write(f"warn: 汇付应答验签未通过 {path}\n")
        return out

    def create(self, order_id: str, description: str, amount_fen: int, expire_sec: int) -> tuple[str, str]:
        """预下单。返回 (收银台链接, 请求日期)；请求日期查单时要用"""
        req_date = beijing("%Y%m%d")
        r = self._call("/v2/trade/hosting/payment/preorder", {
            "req_date": req_date, "req_seq_id": order_id, "huifu_id": self.huifu_id,
            "trans_amt": yuan(amount_fen), "goods_desc": description[:40], "pre_order_type": "1",
            "hosting_data": json.dumps({"project_title": self.project_title, "project_id": self.project_id,
                                        "request_type": "M"}, separators=(",", ":"), ensure_ascii=False),
            "time_expire": beijing("%Y%m%d%H%M%S", time.time() + expire_sec),
            "notify_url": self.notify_url,
        })
        if r.get("resp_code") != OK or not r.get("jump_url"):
            raise PayError(f"预下单失败：{r.get('resp_code')} {r.get('resp_desc')}")
        return r["jump_url"], req_date

    def query(self, order_id: str, req_date: str) -> dict:
        """主动查单（通知丢失时的兜底）。返回 {paid, amount, txn}"""
        r = self._call("/v2/trade/hosting/payment/queryorderinfo", {
            "req_date": beijing("%Y%m%d"), "req_seq_id": "Q" + beijing("%y%m%d%H%M%S") + secrets.token_hex(6),
            "huifu_id": self.huifu_id, "org_req_date": req_date, "org_req_seq_id": order_id,
        })
        return {"paid": r.get("resp_code") == OK and r.get("trans_stat") == "S",
                "amount": to_fen(r.get("trans_amt")), "txn": str(r.get("org_hf_seq_id") or "")}

    # ---- 处理汇付的异步通知

    def parse_notify(self, body: bytes) -> dict:
        """验签并解析通知。返回 {order, paid, amount, txn}；验签不过抛 PayError"""
        try:
            form = urllib.parse.parse_qs(body.decode("utf-8"), keep_blank_values=True, strict_parsing=True)
            data, sign = form["resp_data"][0], form["sign"][0]
        except (ValueError, KeyError, IndexError, UnicodeDecodeError):
            raise PayError("通知格式不对")
        if not self.verify(data, sign):  # 对 resp_data 原文验签，不排序
            raise PayError("通知签名无效")
        try:
            d = json.loads(data)
            return {"order": str(d["req_seq_id"]), "huifu_id": str(d.get("huifu_id", "")),
                    "paid": d.get("resp_code") == OK and d.get("trans_stat") == "S",
                    "amount": to_fen(d.get("trans_amt")), "txn": str(d.get("hf_seq_id") or "")}
        except (ValueError, KeyError, TypeError):
            raise PayError("通知内容看不懂")


class Issuer:
    """签发会员证书（格式与 tools/license.py 完全一致）"""

    def __init__(self, private_key_pem: bytes):
        self.key = serialization.load_pem_private_key(private_key_pem, password=None)

    def public_b64(self) -> str:
        der = self.key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
        return base64.b64encode(der).decode()

    def issue(self, device: str, plan: str, features: list, start_ms: int, days: int) -> tuple[str, int]:
        return self.issue_until(device, plan, features, max(start_ms, int(time.time() * 1000)) + days * DAY_MS)

    def issue_until(self, device: str, plan: str, features: list, exp: int) -> tuple[str, int]:
        """签发到指定时间为止的证书（扣减天数、撤销会员时用：签发时间更新，电视会用它替换旧证书）"""
        b = lambda x: base64.urlsafe_b64encode(x).rstrip(b"=").decode()
        now = int(time.time() * 1000)
        payload = {"v": 1, "device": device, "plan": plan, "features": features, "iat": now, "exp": exp}
        head = "TVOS1." + b(json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode())
        return f"{head}.{b(self.key.sign(head.encode(), ec.ECDSA(hashes.SHA256())))}", exp


def load_plans(raw: str) -> list:
    """PLANS 环境变量：[{"id":"year","name":"年卡","days":365,"price":9900,"plan":"family"}]，price 单位是分"""
    plans = json.loads(raw) if raw.strip() else []
    out = []
    for p in plans:
        pid, days, price = str(p["id"]), int(p["days"]), int(p["price"])
        if not pid.isalnum() or len(pid) > 16 or days <= 0 or price <= 0:
            raise ValueError(f"套餐配置不对：{p}")
        out.append({"id": pid, "name": str(p["name"]), "days": days, "price": price, "plan": str(p.get("plan", "family"))})
    return out
