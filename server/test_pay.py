"""付款链路测试（用 fake_wechat 模拟微信支付）：python3 -m unittest server/test_pay.py"""
import hashlib
import http.client
import json
import sys
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import app  # noqa: E402
import fake_wechat  # noqa: E402
from cryptography.hazmat.primitives.asymmetric import rsa  # noqa: E402

DEVICE = "ABCDEFGHJK"
SECRET = hashlib.sha256(b"tv-1").hexdigest()


class PayTest(unittest.TestCase):
    def setUp(self):
        self.fake, self.srv, self.issuer = fake_wechat.start_demo()
        self.port = self.srv.server_address[1]
        self.svc = self.srv.service

    def tearDown(self):
        self.srv.shutdown(); self.srv.server_close(); self.svc.s.db.close(); self.fake.close()

    def req(self, method, path, body=None, headers=None, raw=None):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        c.request(method, path, body=data, headers=headers or {"Content-Type": "application/json"})
        r = c.getresponse()
        out = r.read()
        c.close()
        return r.status, (json.loads(out) if out else {})

    def tv(self, action, device=DEVICE, secret=SECRET, **kw):
        return self.req("POST", f"/api/tv/{action}", {"device": device, "secret": secret, **kw})

    def order(self, plan="year", **kw):
        s, o = self.tv("order", plan=plan, **kw)
        self.assertEqual(200, s, o)
        return o

    def exp_of(self, token):
        return self.svc.lic.verify(token, DEVICE)[1]

    def test_pay_and_activate(self):
        s, p = self.tv("plans")
        self.assertTrue(p["pay"])
        self.assertEqual(["month", "year"], [x["id"] for x in p["plans"]])

        o = self.order()
        self.assertTrue(o["code_url"].startswith("weixin://wxpay/"))
        self.assertEqual(1000, o["amount"])
        # 我们发给微信的请求签名正确、金额和通知地址正确
        self.assertEqual([], self.fake.bad_requests)
        sent = self.fake.orders[o["order"]]
        self.assertEqual(1000, sent["amount"]["total"])
        self.assertTrue(sent["notify_url"].endswith("/api/pay/wechat/notify"))

        self.assertFalse(self.tv("order_status", order=o["order"])[1]["paid"])
        self.assertTrue(self.fake.pay(o["order"]))  # 家长扫码付款 → 微信通知我们
        s, st = self.tv("order_status", order=o["order"])
        self.assertTrue(st["paid"])
        feats, exp = self.svc.lic.verify(st["license"], DEVICE)  # 证书能被公钥验证，绑定这台电视
        self.assertIn("remote", feats)
        self.assertAlmostEqual(time.time() * 1000 + 365 * 86400_000, exp, delta=60_000)
        # 电视下次同步时也会顺路收到证书（会员页没开着也能生效）
        self.assertEqual(st["license"], self.tv("sync")[1]["license"])
        self.assertNotIn("license", self.tv("sync", license=st["license"])[1])

    def test_renewal_stacks(self):
        o1 = self.order("month"); self.fake.pay(o1["order"])
        t1 = self.tv("order_status", order=o1["order"])[1]["license"]
        o2 = self.order("year"); self.fake.pay(o2["order"])
        t2 = self.tv("order_status", order=o2["order"])[1]["license"]
        self.assertAlmostEqual(self.exp_of(t1) + 365 * 86400_000, self.exp_of(t2), delta=60_000)

    def test_renewal_stacks_on_manually_issued_license(self):
        # 之前人工签发过 100 天：电视下单时带上现有证书，在线续费在它后面累加
        manual, exp = self.issuer.issue(DEVICE, "family", ["remote"], 0, 100)
        o = self.order("month", license=manual); self.fake.pay(o["order"])
        t = self.tv("order_status", order=o["order"])[1]["license"]
        self.assertAlmostEqual(exp + 31 * 86400_000, self.exp_of(t), delta=60_000)

    def test_duplicate_notifications_activate_once(self):
        o = self.order(); self.fake.pay(o["order"])
        first = self.tv("order_status", order=o["order"])[1]["license"]
        for _ in range(3):  # 微信会重发通知
            h, b = self.fake.build_notify(self.fake.tx(o["order"]))
            self.assertEqual(200, self.req("POST", "/api/pay/wechat/notify", headers=h, raw=b)[0])
        self.assertEqual(first, self.tv("order_status", order=o["order"])[1]["license"])

    def test_forged_notifications_are_rejected(self):
        o = self.order()
        self.fake.orders[o["order"]]["transaction_id"] = "x"
        tx = self.fake.tx(o["order"])
        attacker = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        cases = {
            "别人的私钥签名": self.fake.build_notify(tx, key=attacker),
            "过期的时间戳（重放）": self.fake.build_notify(tx, ts=int(time.time()) - 3600),
        }
        h, b = self.fake.build_notify(tx)
        cases["改了内容"] = (h, b.replace(b"TRANSACTION.SUCCESS", b"TRANSACTION.SUCCESX"))
        h2, b2 = self.fake.build_notify(tx)
        cases["没有签名"] = ({"Content-Type": "application/json"}, b2)
        for name, (headers, body) in cases.items():
            self.assertEqual(400, self.req("POST", "/api/pay/wechat/notify", headers=headers, raw=body)[0], name)
        self.assertFalse(self.tv("order_status", order=o["order"])[1]["paid"])

    def test_wrong_amount_does_not_activate(self):
        o = self.order()
        self.fake.orders[o["order"]]["transaction_id"] = "x"
        h, b = self.fake.build_notify(self.fake.tx(o["order"], amount=1))  # 只付了 1 分钱
        self.assertEqual(400, self.req("POST", "/api/pay/wechat/notify", headers=h, raw=b)[0])
        self.assertFalse(self.tv("order_status", order=o["order"])[1]["paid"])
        self.assertIsNone(self.svc.s.one("SELECT 1 FROM licenses WHERE device=?", DEVICE))

    def test_lost_notification_recovered_by_query(self):
        o = self.order()
        self.fake.pay(o["order"], notify=False)  # 付了款，但通知丢了
        self.svc.s.q("UPDATE orders SET created = created - 10")
        self.assertTrue(self.tv("order_status", order=o["order"])[1]["paid"])
        self.assertEqual([], self.fake.bad_requests)  # 查单请求的签名也正确

    def test_order_reuse_and_limits(self):
        a, b = self.order("year"), self.order("year")
        self.assertEqual(a["order"], b["order"])  # 同一套餐不重复下单
        self.assertNotEqual(a["order"], self.order("month")["order"])
        self.assertEqual(400, self.tv("order", plan="free-forever")[0])
        # 别的电视查不到、也用不了这个订单
        other = hashlib.sha256(b"tv-2").hexdigest()
        self.tv("sync", device="ZZZZZZZZZZ", secret=other)
        self.assertEqual(404, self.tv("order_status", device="ZZZZZZZZZZ", secret=other, order=a["order"])[0])
        codes = []
        for _ in range(12):  # 每次都作废上一单，逼它真的去下新单：10 分钟内最多 10 单
            self.svc.s.q("UPDATE orders SET state='x'")
            codes.append(self.tv("order", plan="year")[0])
        self.assertEqual(200, codes[0])
        self.assertEqual(429, codes[-1])

    def test_pay_disabled_without_merchant(self):
        srv = app.build_server(0, ":memory:", "http://x", "")
        self.assertEqual({"pay": False, "plans": []}, srv.service.tv_plans({"device": DEVICE, "secret": SECRET}))
        with self.assertRaises(app.ApiError):
            srv.service.tv_order({"device": DEVICE, "secret": SECRET, "plan": "year"})
        srv.server_close(); srv.service.s.db.close()


if __name__ == "__main__":
    unittest.main()
