"""付款链路测试（用 fake_huifu 模拟汇付收银台）：python3 -m unittest server/test_pay.py"""
import hashlib
import http.client
import json
import sys
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import app  # noqa: E402
import fake_huifu  # noqa: E402
import pay  # noqa: E402
from cryptography.hazmat.primitives.asymmetric import rsa  # noqa: E402

DEVICE = "ABCDEFGHJK"
SECRET = hashlib.sha256(b"tv-1").hexdigest()


class PayTest(unittest.TestCase):
    def setUp(self):
        self.fake, self.srv, self.issuer = fake_huifu.start_demo()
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
        self.assertTrue(o["code_url"].startswith("https://api.huifu.com/hostingh5/"))
        self.assertEqual(1000, o["amount"])
        # 我们发给汇付的请求签名正确，金额（元，两位小数）、通知地址、收银台参数正确
        self.assertEqual([], self.fake.bad_requests)
        sent = self.fake.orders[o["order"]]
        self.assertEqual("10.00", sent["trans_amt"])
        self.assertTrue(sent["notify_url"].endswith("/api/pay/huifu/notify"))
        self.assertEqual("M", json.loads(sent["hosting_data"])["request_type"])
        self.assertRegex(sent["time_expire"], r"^\d{14}$")

        self.assertFalse(self.tv("order_status", order=o["order"])[1]["paid"])
        self.assertTrue(self.fake.pay(o["order"]))  # 家长扫码付款 → 汇付通知我们（并检查了我们的应答）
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

    def notify(self, body: bytes):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        c.request("POST", "/api/pay/huifu/notify", body=body, headers={"Content-Type": "application/x-www-form-urlencoded"})
        r = c.getresponse()
        out = r.read().decode()
        c.close()
        return r.status, out

    def test_duplicate_notifications_activate_once(self):
        o = self.order(); self.fake.pay(o["order"])
        first = self.tv("order_status", order=o["order"])[1]["license"]
        for _ in range(3):  # 汇付可能重发通知
            self.assertEqual((200, "RECV_ORD_ID_" + o["order"]), self.notify(self.fake.build_notify(o["order"])))
        self.assertEqual(first, self.tv("order_status", order=o["order"])[1]["license"])

    def test_forged_notifications_are_rejected(self):
        o = self.order()
        oid = o["order"]
        attacker = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        good = self.fake.build_notify(oid)
        cases = {
            "别人的私钥签名": self.fake.build_notify(oid, key=attacker),
            "改了内容": good.replace(b"10.00", b"10.01"),
            "没有签名": good.split(b"&sign=")[0] if b"&sign=" in good else b"resp_data=%7B%7D",
            "不是表单": b'{"resp_data":"{}","sign":"x"}',
        }
        for name, body in cases.items():
            self.assertEqual(400, self.notify(body)[0], name)
        self.assertFalse(self.tv("order_status", order=oid)[1]["paid"])

    def test_notifications_that_must_not_activate(self):
        o = self.order()
        oid = o["order"]
        for name, body in {
            "只付了 1 分钱": self.fake.build_notify(oid, amount="0.01"),
            "交易失败": self.fake.build_notify(oid, stat="F"),
            "别的商户的交易": self.fake.build_notify(oid, huifu_id="6666000199999999"),
        }.items():
            status, reply = self.notify(body)  # 签名是真的，所以照常应答，但不开通
            self.assertEqual((200, "RECV_ORD_ID_" + oid), (status, reply), name)
            self.assertIsNone(self.svc.s.one("SELECT 1 FROM licenses WHERE device=?", DEVICE), name)

    def test_signing_matches_huifu_rules(self):
        # 第一层按参数名排序、紧凑、中文和斜杠不转义；嵌套的 JSON 串原样保留
        data = {"devs_id": "TYXJL0623715525894234", "auth_code": "134558771750600000",
                "terminal_device_info": "{\"devs_id\":\"TYXJL0623715525894234\"}", "goods_desc": "年卡/会员", "skip": None}
        self.assertEqual('{"auth_code":"134558771750600000","devs_id":"TYXJL0623715525894234","goods_desc":"年卡/会员",'
                         '"terminal_device_info":"{\\"devs_id\\":\\"TYXJL0623715525894234\\"}"}', pay.canonical(data))
        self.assertEqual(["0.01", "10.00", "99.90", "1234.05"], [pay.yuan(x) for x in (1, 1000, 9990, 123405)])
        self.assertEqual([1, 1000, 9990, 990, -1, -1, -1], [pay.to_fen(x) for x in ("0.01", "10.00", "99.9", "9.90", "1e3", "-1.00", None)])
        # 汇付控台给的密钥是不带头尾的 Base64 串：也要能读
        from cryptography.hazmat.primitives import serialization
        k = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        bare = "".join(k.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                       serialization.NoEncryption()).decode().strip().split("\n")[1:-1])
        serialization.load_pem_private_key(pay.read_secret(bare, "PRIVATE"), password=None)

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

    # ---- 试用、激活码、管理后台

    def admin(self, path, body=None, token=None):
        h = {"Authorization": "Bearer " + (fake_huifu.DEMO_ADMIN_TOKEN if token is None else token), "Content-Type": "application/json"}
        return self.req("POST" if body is not None else "GET", f"/api/admin/{path}", body, headers=h,
                        raw=json.dumps(body).encode() if body is not None else None)

    def test_trial_once_per_device(self):
        self.assertEqual(7, self.tv("plans")[1]["trial_days"])
        s, r = self.tv("trial")
        self.assertEqual(200, s)
        self.assertAlmostEqual(time.time() * 1000 + 7 * 86400_000, self.exp_of(r["license"]), delta=60_000)
        self.assertEqual(409, self.tv("trial")[0])          # 只能试一次
        self.assertEqual(0, self.tv("plans")[1]["trial_days"])
        # 试用期内付款：在试用到期日后面累加，不浪费剩下的试用天数
        o = self.order("month"); self.fake.pay(o["order"])
        t = self.tv("order_status", order=o["order"])[1]["license"]
        self.assertAlmostEqual(self.exp_of(r["license"]) + 31 * 86400_000, self.exp_of(t), delta=60_000)

    def test_no_trial_for_existing_members(self):
        manual, _ = self.issuer.issue(DEVICE, "family", ["remote"], 0, 100)
        self.tv("sync", license=manual)
        self.assertEqual(0, self.tv("plans")[1]["trial_days"])
        self.assertEqual(409, self.tv("trial")[0])

    def test_activation_codes(self):
        s, r = self.admin("codes", {"count": 3, "days": 365, "batch": "测试"})
        self.assertEqual(200, s)
        codes = r["codes"]
        self.assertEqual(3, len(set(codes)))
        self.assertRegex(codes[0], r"^[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}$")

        s, r = self.tv("redeem", code=codes[0].lower().replace("-", " "))  # 大小写、空格、横线都容错
        self.assertEqual(200, s, r)
        self.assertAlmostEqual(time.time() * 1000 + 365 * 86400_000, self.exp_of(r["license"]), delta=60_000)
        self.assertEqual(404, self.tv("redeem", code=codes[0])[0])     # 用过的不能再用
        # 别的电视也用不了已用过的码；没用过的可以
        other = hashlib.sha256(b"tv-2").hexdigest()
        self.assertEqual(404, self.tv("redeem", device="ZZZZZZZZZZ", secret=other, code=codes[0])[0])
        self.assertEqual(200, self.tv("redeem", device="ZZZZZZZZZZ", secret=other, code=codes[1])[0])
        self.assertEqual(400, self.tv("redeem", code="123")[0])
        # 猜码：每小时最多 10 次
        statuses = [self.tv("redeem", code="AAAAAAAAAAAA")[0] for _ in range(12)]
        self.assertIn(404, statuses)
        self.assertEqual(429, statuses[-1])
        self.assertEqual(429, self.tv("redeem", code=codes[2])[0])     # 被限制期间，对的码也要等

    def test_admin_requires_token(self):
        self.assertEqual(401, self.admin("summary", token="wrong-token-wrong-token")[0])
        self.assertEqual(401, self.admin("summary", token="")[0])
        self.assertEqual(401, self.admin("codes", {"count": 1, "days": 1}, token="x")[0])
        self.assertEqual(200, self.admin("summary")[0])
        for _ in range(20):
            self.admin("summary", token="guess")
        self.assertEqual(429, self.admin("summary")[0])   # 连续猜错：连正确口令也暂时锁定
        # 没配置口令的服务器：后台不存在
        srv = app.build_server(0, ":memory:", "http://x", "")
        with self.assertRaises(app.ApiError) as cm:
            srv.service.admin_check("Bearer anything")
        self.assertEqual(404, cm.exception.status)
        srv.server_close(); srv.service.s.db.close()

    def test_admin_summary_grant_and_lookup(self):
        self.tv("sync", status={"guard_on": False, "home_default": True, "today_correct": 5})
        o = self.order("year"); self.fake.pay(o["order"])
        self.order("month")
        s, sm = self.admin("summary")
        self.assertEqual((1, 1, 1, 2, 1, 1000, 1), (sm["devices"], sm["active_1d"], sm["members"], sm["orders_30d"],
                                                     sm["paid_30d"], sm["revenue_30d"], sm["guard_off"]))
        self.assertEqual(2, len(self.admin("orders")[1]["orders"]))
        s, d = self.admin("device", {"device": "abcd-efgh-jk"})
        self.assertTrue(d["member"]); self.assertFalse(d["status"]["guard_on"])
        before = d["member_exp"]
        s, d = self.admin("grant", {"device": DEVICE, "days": 30})
        self.assertEqual(200, s)
        self.assertAlmostEqual(before + 30 * 86400, d["member_exp"], delta=5)
        self.assertEqual(404, self.admin("grant", {"device": "ZZZZZZZZZZ", "days": 30})[0])
        self.assertEqual(400, self.admin("grant", {"device": DEVICE, "days": 99999})[0])
        self.assertEqual(400, self.admin("codes", {"count": 100000, "days": 1})[0])

    def test_refund_and_revoke(self):
        def member():
            return self.admin("device", {"device": DEVICE})[1]
        o1 = self.order("year"); self.fake.pay(o1["order"])
        o2 = self.order("month"); self.fake.pay(o2["order"])
        old = self.tv("order_status", order=o2["order"])[1]["license"]
        exp_before = member()["member_exp"]
        # 退掉月卡：扣掉 31 天，订单标为已退款，电视下次同步收到更短的新证书
        s, d = self.admin("refund", {"order": o2["order"]})
        self.assertEqual(200, s, d)
        self.assertAlmostEqual(exp_before - 31 * 86400, d["member_exp"], delta=5)
        self.assertTrue(d["member"])
        self.assertEqual("refunded", self.svc.s.one("SELECT state FROM orders WHERE id=?", o2["order"])["state"])
        newer = self.tv("sync", license=old)[1]["license"]
        self.assertAlmostEqual(d["member_exp"] * 1000, self.exp_of(newer), delta=5000)
        # 电视还拿着旧的长证书同步：不能把扣掉的天数"带回来"
        self.tv("sync", license=old)
        self.assertAlmostEqual(d["member_exp"], member()["member_exp"], delta=5)
        # 同一笔不能退两次，没付款的不能退
        self.assertEqual(409, self.admin("refund", {"order": o2["order"]})[0])
        self.assertEqual(409, self.admin("refund", {"order": self.order("month")["order"]})[0])

        # 全部撤销：服务器立即失效（手机远程管理停止），电视收到没有任何权益的证书
        s, d = self.admin("reduce", {"device": DEVICE, "days": "all"})
        self.assertEqual(200, s)
        self.assertFalse(d["member"])
        self.assertEqual([], d["features"])
        rev = self.tv("sync", license=newer)[1]["license"]
        feats, _ = self.svc.lic.verify(rev, DEVICE)
        self.assertEqual([], feats)
        self.tv("sync", license=newer)   # 拿旧证书来也不恢复
        self.assertFalse(member()["member"])
        # 之后重新购买：从现在开始算，正常生效
        o3 = self.order("month"); self.fake.pay(o3["order"])
        t3 = self.tv("order_status", order=o3["order"])[1]["license"]
        self.assertAlmostEqual(time.time() * 1000 + 31 * 86400_000, self.exp_of(t3), delta=60_000)
        self.tv("sync", license=t3)
        self.assertTrue(member()["member"])
        # 扣减超过剩余天数 = 全部撤销
        self.assertFalse(self.admin("reduce", {"device": DEVICE, "days": 365})[1]["member"])
        self.assertEqual(400, self.admin("reduce", {"device": DEVICE, "days": 0})[0])
        self.assertEqual(404, self.admin("reduce", {"device": "ZZZZZZZZZZ", "days": "all"})[0])

    def test_pay_errors_shown_in_admin(self):
        def boom(*a, **k):
            raise RuntimeError("预下单失败：10000001 产品未开通")
        self.svc.pay.create = boom
        s, r = self.tv("order", plan="month")
        self.assertEqual(502, s)
        self.assertEqual("获取收款码失败，请稍后再试", r["message"])  # 电视上不显示汇付的内部原因
        errs = self.admin("summary")[1]["pay_errors"]
        self.assertEqual(1, len(errs))
        self.assertIn("产品未开通", errs[0]["error"])

    def test_pay_disabled_without_merchant(self):
        srv = app.build_server(0, ":memory:", "http://x", "")
        self.assertEqual({"pay": False, "plans": [], "trial_days": 0, "codes": False},
                         srv.service.tv_plans({"device": DEVICE, "secret": SECRET}))
        with self.assertRaises(app.ApiError):
            srv.service.tv_order({"device": DEVICE, "secret": SECRET, "plan": "year"})
        srv.server_close(); srv.service.s.db.close()


if __name__ == "__main__":
    unittest.main()
