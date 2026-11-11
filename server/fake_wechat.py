#!/usr/bin/env python3
"""模拟微信支付，只用于测试和本地演示，绝不要部署到线上。

它按微信支付 v3 的规则工作：校验商户请求的签名；"付款"后向我们的服务发送签了名、加了密的通知。
这样不需要真实商户号，也能把"下单 → 付款 → 回调 → 签发证书 → 电视生效"整条链路跑通。

本地演示：python3 server/fake_wechat.py
  会启动 模拟微信 + 我们的服务，打印地址。模拟付款：curl -X POST http://127.0.0.1:<微信端口>/_pay/<订单号>
"""
import base64
import json
import os
import re
import secrets
import sys
import threading
import time
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, padding, rsa
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

sys.path.insert(0, str(Path(__file__).resolve().parent))
import app  # noqa: E402
import pay  # noqa: E402

PEM = serialization.Encoding.PEM


class FakeWechat:
    def __init__(self):
        self.merchant_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        self.platform_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        self.apiv3 = secrets.token_hex(16)
        self.mchid, self.appid, self.serial, self.platform_id = "1900000001", "wx0000000000000000", "MERCHANTSERIAL", "PUB_KEY_ID_TEST"
        self.orders = {}
        self.bad_requests = []
        fake = self

        class H(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _send(self, status, obj):
                b = json.dumps(obj).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(b)))
                self.end_headers()
                self.wfile.write(b)

            def _check_signature(self, body: str) -> bool:
                m = dict(re.findall(r'(\w+)="([^"]*)"', self.headers.get("Authorization", "")))
                try:
                    msg = f"{self.command}\n{self.path}\n{m['timestamp']}\n{m['nonce_str']}\n{body}\n".encode()
                    fake.merchant_key.public_key().verify(base64.b64decode(m["signature"]), msg, padding.PKCS1v15(), hashes.SHA256())
                    return m["mchid"] == fake.mchid and m["serial_no"] == fake.serial
                except Exception:
                    return False

            def do_POST(self):
                body = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode()
                if self.path.startswith("/_pay/"):  # 测试专用：模拟家长扫码付款
                    ok = fake.pay(self.path.split("/")[2])
                    return self._send(200 if ok else 404, {"ok": ok})
                if not self._check_signature(body):
                    fake.bad_requests.append(self.path)
                    return self._send(401, {"code": "SIGN_ERROR"})
                if self.path == "/v3/pay/transactions/native":
                    o = json.loads(body)
                    fake.orders[o["out_trade_no"]] = {**o, "state": "NOTPAY"}
                    return self._send(200, {"code_url": f"weixin://wxpay/bizpayurl?pr=FAKE{o['out_trade_no']}"})
                self._send(404, {})

            def do_GET(self):
                if not self._check_signature(""):
                    fake.bad_requests.append(self.path)
                    return self._send(401, {"code": "SIGN_ERROR"})
                m = re.match(r"^/v3/pay/transactions/out-trade-no/(\w+)\?mchid=(\d+)$", self.path)
                o = fake.orders.get(m.group(1)) if m else None
                if not o:
                    return self._send(404, {"code": "ORDER_NOT_EXIST"})
                self._send(200, {"out_trade_no": m.group(1), "trade_state": o["state"], "amount": {"total": o["amount"]["total"]},
                                 "transaction_id": o.get("transaction_id", ""), "mchid": fake.mchid})

        self.srv = ThreadingHTTPServer(("127.0.0.1", 0), H)
        self.srv.daemon_threads = True
        self.base = f"http://127.0.0.1:{self.srv.server_address[1]}"
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()

    def gateway(self, public_url: str) -> pay.WechatPay:
        """我们的服务用来连这个"微信"的配置"""
        return pay.WechatPay(
            mchid=self.mchid, appid=self.appid, serial=self.serial, apiv3_key=self.apiv3,
            private_key_pem=self.merchant_key.private_bytes(PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()),
            platform_key_pem=self.platform_key.public_key().public_bytes(PEM, serialization.PublicFormat.SubjectPublicKeyInfo),
            platform_key_id=self.platform_id, notify_url=public_url.rstrip("/") + "/api/pay/wechat/notify", api_base=self.base)

    def build_notify(self, tx: dict, key=None, ts: int | None = None) -> tuple[dict, bytes]:
        """生成一条微信风格的支付通知：AES-GCM 加密 + RSA 签名"""
        nonce = secrets.token_hex(6)
        ct = AESGCM(self.apiv3.encode()).encrypt(nonce.encode(), json.dumps(tx).encode(), b"transaction")
        body = json.dumps({"id": secrets.token_hex(8), "event_type": "TRANSACTION.SUCCESS", "resource_type": "encrypt-resource",
                           "resource": {"algorithm": "AEAD_AES_256_GCM", "ciphertext": base64.b64encode(ct).decode(),
                                        "nonce": nonce, "associated_data": "transaction"}}).encode()
        ts = str(ts if ts is not None else int(time.time()))
        n = secrets.token_hex(8)
        sig = (key or self.platform_key).sign(f"{ts}\n{n}\n".encode() + body + b"\n", padding.PKCS1v15(), hashes.SHA256())
        return {"Wechatpay-Timestamp": ts, "Wechatpay-Nonce": n, "Wechatpay-Signature": base64.b64encode(sig).decode(),
                "Wechatpay-Serial": self.platform_id, "Content-Type": "application/json"}, body

    def tx(self, oid: str, amount: int | None = None) -> dict:
        o = self.orders[oid]
        return {"mchid": self.mchid, "appid": self.appid, "out_trade_no": oid, "trade_state": "SUCCESS",
                "transaction_id": o["transaction_id"], "amount": {"total": o["amount"]["total"] if amount is None else amount}}

    def pay(self, oid: str, notify: bool = True) -> bool:
        o = self.orders.get(oid)
        if not o:
            return False
        o["state"], o["transaction_id"] = "SUCCESS", "42000" + secrets.token_hex(8)
        if notify:
            headers, body = self.build_notify(self.tx(oid))
            urllib.request.urlopen(urllib.request.Request(o["notify_url"], data=body, headers=headers, method="POST"), timeout=5).read()
        return True

    def close(self):
        self.srv.shutdown()
        self.srv.server_close()


DEMO_PLANS = [{"id": "month", "name": "月卡", "days": 31, "price": 100, "plan": "family"},
              {"id": "year", "name": "年卡", "days": 365, "price": 1000, "plan": "family"}]


def start_demo(port: int = 0, db: str = ":memory:"):
    """启动 模拟微信 + 我们的服务（通知地址指向本机）"""
    fake = FakeWechat()
    issuer = pay.Issuer(ec.generate_private_key(ec.SECP256R1()).private_bytes(
        PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    srv = app.build_server(port, db, "http://placeholder", issuer.public_b64(), None, issuer, pay.load_plans(json.dumps(DEMO_PLANS)))
    url = f"http://127.0.0.1:{srv.server_address[1]}"
    srv.service.public_url = url
    srv.service.pay = fake.gateway(url)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return fake, srv, issuer


if __name__ == "__main__":
    fake, srv, issuer = start_demo(int(os.environ.get("PORT", "0")))
    # 这一行给自动化测试解析用
    print(f"demo on :{srv.server_address[1]} wechat :{fake.srv.server_address[1]} key={issuer.public_b64()}", flush=True)
    print("这是演示环境（价格是示例，付款是模拟的）。模拟付款：curl -X POST "
          f"{fake.base}/_pay/<订单号>", flush=True)
    try:
        threading.Event().wait()
    except KeyboardInterrupt:
        pass
