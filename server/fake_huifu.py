#!/usr/bin/env python3
"""模拟汇付（斗拱）统一收银台，只用于测试和本地演示，绝不要部署到线上。

它按汇付文档的规则工作：校验商户请求的签名（对排序后的 data 做 SHA256WithRSA）；
"付款"后向我们的服务发送表单格式、带签名的异步通知。
这样不需要真实商户，也能把"下单 → 付款 → 通知 → 签发证书 → 电视生效"整条链路跑通。

本地演示：python3 server/fake_huifu.py
  会启动 模拟汇付 + 我们的服务，打印地址。模拟付款：curl -X POST http://127.0.0.1:<汇付端口>/_pay/<订单号>
"""
import base64
import json
import os
import secrets
import sys
import threading
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec, padding, rsa

sys.path.insert(0, str(Path(__file__).resolve().parent))
import app  # noqa: E402
import pay  # noqa: E402

PEM = serialization.Encoding.PEM


def _sign(key, text: str) -> str:
    return base64.b64encode(key.sign(text.encode(), padding.PKCS1v15(), hashes.SHA256())).decode()


class FakeHuifu:
    def __init__(self):
        self.merchant_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        self.huifu_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        self.sys_id, self.product_id, self.project_id = "6666000100000001", "TESTPROD", "PROJECTID20260101"
        self.orders = {}
        self.bad_requests = []
        fake = self

        class H(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def _send(self, status, obj):
                b = json.dumps(obj, ensure_ascii=False).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(b)))
                self.end_headers()
                self.wfile.write(b)

            def _reply(self, data: dict):
                self._send(200, {"data": data, "sign": _sign(fake.huifu_key, pay.canonical(data))})

            def do_POST(self):
                raw = self.rfile.read(int(self.headers.get("Content-Length") or 0))
                if self.path.startswith("/_pay/"):  # 测试专用：模拟家长扫码付款
                    ok = fake.pay(self.path.split("/")[2])
                    return self._send(200 if ok else 404, {"ok": ok})
                try:
                    body = json.loads(raw)
                    d = body["data"]
                    fake.merchant_key.public_key().verify(base64.b64decode(body["sign"]), pay.canonical(d).encode(),
                                                          padding.PKCS1v15(), hashes.SHA256())
                    assert body["sys_id"] == fake.sys_id and body["product_id"] == fake.product_id
                except Exception:
                    fake.bad_requests.append(self.path)
                    return self._reply({"resp_code": "10000001", "resp_desc": "验签失败"})
                if self.path == "/v2/trade/hosting/payment/preorder":
                    hosting = json.loads(d["hosting_data"])
                    if hosting.get("project_id") != fake.project_id or d.get("pre_order_type") != "1":
                        return self._reply({"resp_code": "10000000", "resp_desc": "参数错误"})
                    fake.orders[d["req_seq_id"]] = {**d, "state": "P"}
                    return self._reply({"resp_code": "00000000", "resp_desc": "交易成功", "req_date": d["req_date"],
                                        "req_seq_id": d["req_seq_id"], "huifu_id": d["huifu_id"],
                                        "pre_order_id": "H" + secrets.token_hex(8),
                                        "jump_url": f"https://api.huifu.com/hostingh5/?jump_id=FAKE{d['req_seq_id']}&huifu_id={d['huifu_id']}"})
                if self.path == "/v2/trade/hosting/payment/queryorderinfo":
                    o = fake.orders.get(d.get("org_req_seq_id"))
                    if not o or o["req_date"] != d.get("org_req_date"):
                        return self._reply({"resp_code": "23000001", "resp_desc": "交易不存在"})
                    return self._reply({"resp_code": "00000000", "resp_desc": "操作成功", "huifu_id": o["huifu_id"],
                                        "org_req_seq_id": d["org_req_seq_id"], "org_req_date": o["req_date"],
                                        "trans_stat": o["state"], "order_stat": "1" if o["state"] == "S" else "2",
                                        "trans_amt": o["trans_amt"], "org_hf_seq_id": o.get("hf_seq_id", "")})
                self._send(404, {})

        self.srv = ThreadingHTTPServer(("127.0.0.1", 0), H)
        self.srv.daemon_threads = True
        self.base = f"http://127.0.0.1:{self.srv.server_address[1]}"
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()

    def gateway(self, public_url: str) -> pay.HuifuPay:
        """我们的服务用来连这个"汇付"的配置"""
        return pay.HuifuPay(
            sys_id=self.sys_id, product_id=self.product_id, huifu_id="",
            private_key_pem=self.merchant_key.private_bytes(PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()),
            huifu_public_key_pem=self.huifu_key.public_key().public_bytes(PEM, serialization.PublicFormat.SubjectPublicKeyInfo),
            project_id=self.project_id, project_title="简桌面",
            notify_url=public_url.rstrip("/") + "/api/pay/huifu/notify", api_base=self.base)

    def build_notify(self, oid: str, amount: str | None = None, key=None, stat: str = "S", huifu_id: str | None = None) -> bytes:
        """生成一条汇付风格的异步通知：表单，resp_data 是 JSON 串，sign 是对 resp_data 原文的签名"""
        o = self.orders[oid]
        data = json.dumps({
            "resp_code": "00000000", "resp_desc": "交易成功", "req_seq_id": oid, "req_date": o["req_date"],
            "hf_seq_id": o.get("hf_seq_id", ""), "huifu_id": huifu_id or o["huifu_id"], "trans_type": "T_JSAPI",
            "trans_amt": amount or o["trans_amt"], "trans_stat": stat, "is_div": "0", "is_delay_acct": "0",
        }, separators=(",", ":"), ensure_ascii=False)
        return urllib.parse.urlencode({"resp_code": "10000", "resp_desc": "成功调用",
                                       "sign": _sign(key or self.huifu_key, data), "resp_data": data}).encode()

    def pay(self, oid: str, notify: bool = True) -> bool:
        o = self.orders.get(oid)
        if not o:
            return False
        o["state"], o["hf_seq_id"] = "S", "0029" + secrets.token_hex(12)
        if notify:
            req = urllib.request.Request(o["notify_url"], data=self.build_notify(oid), method="POST",
                                         headers={"Content-Type": "application/x-www-form-urlencoded"})
            reply = urllib.request.urlopen(req, timeout=5).read().decode()
            assert reply == "RECV_ORD_ID_" + oid, reply  # 汇付要求的应答
        return True

    def close(self):
        self.srv.shutdown()
        self.srv.server_close()


DEMO_PLANS = [{"id": "month", "name": "月卡", "days": 31, "price": 100, "plan": "family"},
              {"id": "year", "name": "年卡", "days": 365, "price": 1000, "plan": "family"}]


DEMO_ADMIN_TOKEN = "demo-admin-token-not-for-production"


def start_demo(port: int = 0, db: str = ":memory:"):
    """启动 模拟汇付 + 我们的服务（通知地址指向本机）"""
    fake = FakeHuifu()
    issuer = pay.Issuer(ec.generate_private_key(ec.SECP256R1()).private_bytes(
        PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    srv = app.build_server(port, db, "http://placeholder", issuer.public_b64(), None, issuer, pay.load_plans(json.dumps(DEMO_PLANS)),
                           trial_days=7, admin_token=DEMO_ADMIN_TOKEN)
    url = f"http://127.0.0.1:{srv.server_address[1]}"
    srv.service.public_url = url
    srv.service.pay = fake.gateway(url)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return fake, srv, issuer


if __name__ == "__main__":
    fake, srv, issuer = start_demo(int(os.environ.get("PORT", "0")))
    # 这一行给自动化测试解析用
    print(f"demo on :{srv.server_address[1]} gateway :{fake.srv.server_address[1]} key={issuer.public_b64()}", flush=True)
    print(f"这是演示环境（价格是示例，付款是模拟的）。模拟付款：curl -X POST {fake.base}/_pay/<订单号>", flush=True)
    try:
        threading.Event().wait()
    except KeyboardInterrupt:
        pass
