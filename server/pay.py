"""微信支付（API v3，Native 扫码支付）与会员证书签发。

Native 支付：服务器下单拿到 code_url，电视把它显示成二维码，家长用微信扫码付款；
微信把结果通知到 /api/pay/wechat/notify，验签、解密、核对金额后签发会员证书。

需要 cryptography。环境变量见 .env.example。
"""
import base64
import json
import os
import secrets
import time
import urllib.error
import urllib.request
from pathlib import Path

from cryptography.exceptions import InvalidSignature, InvalidTag
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, padding
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.x509 import load_pem_x509_certificate

WECHAT_API = "https://api.mch.weixin.qq.com"
NOTIFY_MAX_AGE = 300  # 回调时间戳超过 5 分钟的不接受（防重放）
DAY_MS = 86400_000


def read_secret(value: str) -> bytes:
    """环境变量里可以直接放 PEM 全文，也可以放文件路径"""
    v = (value or "").strip()
    if not v:
        return b""
    if v.startswith("-----BEGIN"):
        return v.replace("\\n", "\n").encode()
    return Path(v).read_bytes()


class PayError(Exception):
    pass


class WechatPay:
    def __init__(self, mchid: str, appid: str, serial: str, private_key_pem: bytes, apiv3_key: str,
                 platform_key_pem: bytes, platform_key_id: str = "", notify_url: str = "", api_base: str = WECHAT_API):
        if len(apiv3_key.encode()) != 32:
            raise ValueError("WXPAY_APIV3_KEY 必须是 32 个字符")
        self.mchid, self.appid, self.serial = mchid, appid, serial
        self.key = serialization.load_pem_private_key(private_key_pem, password=None)
        self.apiv3 = apiv3_key.encode()
        # 验证微信回调用：新商户是"微信支付公钥"，老商户是平台证书，两种都支持
        try:
            self.platform = serialization.load_pem_public_key(platform_key_pem)
        except ValueError:
            self.platform = load_pem_x509_certificate(platform_key_pem).public_key()
        self.platform_id = platform_key_id
        self.notify_url = notify_url
        self.api_base = api_base.rstrip("/")

    @classmethod
    def from_env(cls, public_url: str):
        e = os.environ
        if not e.get("WXPAY_MCHID"):
            return None
        return cls(
            mchid=e["WXPAY_MCHID"].strip(), appid=e["WXPAY_APPID"].strip(), serial=e["WXPAY_SERIAL"].strip(),
            private_key_pem=read_secret(e["WXPAY_PRIVATE_KEY"]), apiv3_key=e["WXPAY_APIV3_KEY"].strip(),
            platform_key_pem=read_secret(e["WXPAY_PUBLIC_KEY"]), platform_key_id=e.get("WXPAY_PUBLIC_KEY_ID", "").strip(),
            notify_url=public_url.rstrip("/") + "/api/pay/wechat/notify",
            api_base=e.get("WXPAY_API_BASE", WECHAT_API),
        )

    # ---- 请求微信

    def _auth(self, method: str, path: str, body: str) -> str:
        ts, nonce = str(int(time.time())), secrets.token_hex(16)
        msg = f"{method}\n{path}\n{ts}\n{nonce}\n{body}\n".encode()
        sig = base64.b64encode(self.key.sign(msg, padding.PKCS1v15(), hashes.SHA256())).decode()
        return (f'WECHATPAY2-SHA256-RSA2048 mchid="{self.mchid}",nonce_str="{nonce}",signature="{sig}",'
                f'timestamp="{ts}",serial_no="{self.serial}"')

    def _call(self, method: str, path: str, body: dict | None = None) -> dict:
        data = json.dumps(body, ensure_ascii=False) if body is not None else ""
        headers = {"Authorization": self._auth(method, path, data), "Accept": "application/json",
                   "Content-Type": "application/json", "User-Agent": "tvos-server"}
        if self.platform_id:
            headers["Wechatpay-Serial"] = self.platform_id
        req = urllib.request.Request(self.api_base + path, data=data.encode() if data else None, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                raw = r.read()
        except urllib.error.HTTPError as e:
            detail = e.read().decode(errors="replace")[:300]
            raise PayError(f"微信支付返回 {e.code}: {detail}")
        except OSError as e:
            raise PayError(f"连不上微信支付: {e}")
        return json.loads(raw) if raw else {}

    def create_native(self, out_trade_no: str, description: str, amount_fen: int, expire_sec: int) -> str:
        """下单，返回 code_url（给电视显示成二维码）"""
        expire = time.strftime("%Y-%m-%dT%H:%M:%S+08:00", time.gmtime(time.time() + expire_sec + 8 * 3600))
        r = self._call("POST", "/v3/pay/transactions/native", {
            "appid": self.appid, "mchid": self.mchid, "description": description, "out_trade_no": out_trade_no,
            "time_expire": expire, "notify_url": self.notify_url, "amount": {"total": amount_fen, "currency": "CNY"},
        })
        url = r.get("code_url")
        if not url:
            raise PayError("微信支付没有返回收款码")
        return url

    def query(self, out_trade_no: str) -> dict:
        """主动查单（回调丢失时的兜底）"""
        return self._call("GET", f"/v3/pay/transactions/out-trade-no/{out_trade_no}?mchid={self.mchid}")

    # ---- 处理微信回调

    def parse_notify(self, headers, body: bytes) -> dict:
        """验签 + 解密回调，返回交易内容；任何一步不对都抛 PayError"""
        ts = headers.get("Wechatpay-Timestamp", "")
        nonce = headers.get("Wechatpay-Nonce", "")
        sig = headers.get("Wechatpay-Signature", "")
        if not ts.isdigit() or abs(time.time() - int(ts)) > NOTIFY_MAX_AGE:
            raise PayError("回调时间不对")
        if self.platform_id and headers.get("Wechatpay-Serial", "") != self.platform_id:
            raise PayError("回调的公钥编号不对")
        try:
            self.platform.verify(base64.b64decode(sig), f"{ts}\n{nonce}\n".encode() + body + b"\n",
                                 padding.PKCS1v15(), hashes.SHA256())
        except (InvalidSignature, ValueError):
            raise PayError("回调签名无效")
        try:
            res = json.loads(body)["resource"]
            plain = AESGCM(self.apiv3).decrypt(res["nonce"].encode(), base64.b64decode(res["ciphertext"]),
                                               res.get("associated_data", "").encode())
            return json.loads(plain)
        except (KeyError, ValueError, TypeError, InvalidTag):
            raise PayError("回调内容解不开")


class Issuer:
    """签发会员证书（格式与 tools/license.py 完全一致）"""

    def __init__(self, private_key_pem: bytes):
        self.key = serialization.load_pem_private_key(private_key_pem, password=None)

    def public_b64(self) -> str:
        der = self.key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
        return base64.b64encode(der).decode()

    def issue(self, device: str, plan: str, features: list, start_ms: int, days: int) -> tuple[str, int]:
        b = lambda x: base64.urlsafe_b64encode(x).rstrip(b"=").decode()
        now = int(time.time() * 1000)
        exp = max(start_ms, now) + days * DAY_MS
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
