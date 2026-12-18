"""服务端测试：python3 -m unittest server/test_app.py（会员相关用例需要 cryptography）"""
import base64
import hashlib
import http.client
import json
import sys
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import app  # noqa: E402

DEVICE = "ABCDEFGHJK"
SECRET = hashlib.sha256(b"tv-1").hexdigest()


class Client:
    def __init__(self, port):
        self.port = port

    def req(self, method, path, body=None):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        data = json.dumps(body).encode() if body is not None else None
        c.request(method, path, body=data, headers={"Content-Type": "application/json"} if data else {})
        r = c.getresponse()
        raw = r.read()
        headers = dict(r.getheaders())
        c.close()
        try:
            payload = json.loads(raw) if raw and "json" in headers.get("Content-Type", "") else raw
        except ValueError:
            payload = raw
        return r.status, payload, headers

    def tv(self, action, **kw):
        body = {"device": DEVICE, "secret": SECRET, **kw}
        return self.req("POST", f"/api/tv/{action}", body)


class ServerCase(unittest.TestCase):
    license_key = ""

    def setUp(self):
        self.srv = app.build_server(0, ":memory:", "https://tv.example.com", self.license_key)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.c = Client(self.srv.server_address[1])

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()
        self.srv.service.s.db.close()

    def bind(self):
        s, p, _ = self.c.tv("pair")
        self.assertEqual(200, s)
        self.assertTrue(p["url"].startswith("https://tv.example.com/b/"))
        s, _, h = self.c.req("GET", f"/b/{p['code']}")
        self.assertEqual(303, s)
        token = h["Location"].split("/p/")[1].split("?")[0]
        return p["code"], token


class FlowTest(ServerCase):
    def test_full_flow(self):
        s, p, _ = self.c.tv("sync", status={"enabled": True, "locked": False, "free_left": 1200, "today_correct": 3})
        self.assertEqual(200, s)
        self.assertEqual([], p["commands"])
        self.assertEqual(0, p["parents"])

        code, token = self.bind()
        # 同一个二维码只能用一次
        self.assertEqual(410, self.c.req("GET", f"/b/{code}")[0])
        self.assertTrue(self.c.tv("pair_status", code=code)[1]["bound"])

        s, st, h = self.c.req("GET", f"/api/p/{token}/status")
        self.assertEqual(200, s)
        self.assertTrue(st["online"])
        self.assertEqual("ABCD-EFGH-JK", st["device"])
        self.assertEqual(3, st["status"]["today_correct"])
        self.assertTrue(st["member"])  # 没配公钥：不限制
        self.assertEqual("no-store", h["Cache-Control"])

        s, r, _ = self.c.req("POST", f"/api/p/{token}/cmd", {"type": "add_time", "minutes": 30})
        self.assertEqual(200, s)
        cid = r["id"]
        cmds = self.c.tv("sync")[1]["commands"]
        self.assertEqual([{"id": cid, "type": "add_time", "minutes": 30}], cmds)
        # 没确认之前会重复下发（电视按 id 去重），确认之后不再下发
        self.assertEqual(1, len(self.c.tv("sync")[1]["commands"]))
        self.assertEqual([], self.c.tv("sync", acks=[cid])[1]["commands"])
        self.assertEqual("done", self.c.req("GET", f"/api/p/{token}/status")[1]["commands"][0]["state"])

    def test_parent_page_headers(self):
        _, token = self.bind()
        s, body, h = self.c.req("GET", f"/p/{token}")
        self.assertEqual(200, s)
        self.assertIn(b"<title>", body)
        self.assertEqual("no-referrer", h["Referrer-Policy"])
        self.assertIn("default-src 'self'", h["Content-Security-Policy"])

    def test_device_secret_is_checked(self):
        self.c.tv("sync")
        other = hashlib.sha256(b"attacker").hexdigest()
        s, p, _ = self.c.req("POST", "/api/tv/sync", {"device": DEVICE, "secret": other})
        self.assertEqual(403, s)
        self.assertEqual(400, self.c.req("POST", "/api/tv/sync", {"device": "bad", "secret": SECRET})[0])
        # 没注册过的设备不能查询绑定状态
        self.assertEqual(404, self.c.req("POST", "/api/tv/pair_status", {"device": "ZZZZZZZZZZ", "secret": SECRET})[0])

    def test_status_is_sanitized(self):
        self.c.tv("sync", status={"locked": "yes", "free_left": 10 ** 9, "today_wrong": True, "evil": "<script>", "need": 2})
        _, token = self.bind()
        st = self.c.req("GET", f"/api/p/{token}/status")[1]["status"]
        self.assertNotIn("locked", st)
        self.assertNotIn("today_wrong", st)
        self.assertNotIn("evil", st)
        self.assertGreaterEqual(st["free_left"], 7 * 86400 - 5)  # 状态页会扣掉上报以来过去的几秒
        self.assertEqual(2, st["need"])

    def test_bad_commands(self):
        self.c.tv("sync")
        _, token = self.bind()
        for body in ({"type": "rm -rf"}, {"type": "add_time"}, {"type": "add_time", "minutes": 9999},
                     {"type": "add_time", "minutes": True}, {"type": "pause", "minutes": "60"}):
            self.assertEqual(400, self.c.req("POST", f"/api/p/{token}/cmd", body)[0], body)
        self.assertEqual(200, self.c.req("POST", f"/api/p/{token}/cmd", {"type": "lock_now"})[0])
        self.assertEqual(404, self.c.req("GET", "/api/p/not-a-real-token-1234567/status")[0])

    def test_report_and_settings(self):
        rep = {"days": [{"d": "2026-11-14", "s": {"语文": [5, 2], "数学": [3, "x"]}}, {"d": "bad", "s": {}}],
               "mistakes": [{"s": "语文", "g": 1, "q": "“上”的反义词？", "a": "下", "p": "左", "t": 2, "at": 1, "evil": 1},
                            {"s": "语文", "q": ""}],
               "mistake_total": 1, "mastered": 4, "grade": 3}
        self.c.tv("sync", report=rep, status={"grade": 3})
        _, token = self.bind()
        st = self.c.req("GET", f"/api/p/{token}/status")[1]
        self.assertEqual(3, st["status"]["grade"])
        r = st["report"]
        self.assertFalse(r["locked"])  # 没配公钥：不限制
        self.assertEqual([{"d": "2026-11-14", "s": {"语文": [5, 2], "数学": [3, 0]}}], r["data"]["days"])
        self.assertEqual(1, len(r["data"]["mistakes"]))
        self.assertNotIn("evil", r["data"]["mistakes"][0])
        self.assertEqual("左", r["data"]["mistakes"][0]["p"])
        # 改答题设置
        for body in ({"type": "set_grade", "minutes": 0}, {"type": "set_interval", "minutes": 45}, {"type": "set_count", "minutes": 5}):
            self.assertEqual(200, self.c.req("POST", f"/api/p/{token}/cmd", body)[0], body)
        for body in ({"type": "set_grade", "minutes": 13}, {"type": "set_count", "minutes": 0}, {"type": "set_interval", "minutes": 500}):
            self.assertEqual(400, self.c.req("POST", f"/api/p/{token}/cmd", body)[0], body)
        types = [c["type"] for c in self.c.tv("sync")[1]["commands"]]
        self.assertEqual(["set_grade", "set_interval", "set_count"], types)

    def test_kid_report(self):
        kid = {"days": [{"d": "2026-12-10", "l": 3, "g": 2, "s": 1, "evil": 1}, {"d": "x", "l": 1}],
               "recent": [{"k": "l", "t": "拼音 · 第 1 课", "d": "2026-12-10"}, {"k": "rm", "t": "x", "d": "2026-12-10"},
                          {"k": "s", "t": "长" * 99, "d": "2026-12-10"}],
               "stars": 42, "lessons": 10, "streak": 3, "badges": "many"}
        self.c.tv("sync", report={"days": [], "mistakes": [], "kid": kid})
        _, token = self.bind()
        k = self.c.req("GET", f"/api/p/{token}/status")[1]["report"]["data"]["kid"]
        self.assertEqual([{"d": "2026-12-10", "l": 3, "g": 2, "s": 1}], k["days"])
        self.assertEqual(["l", "s"], [x["k"] for x in k["recent"]])
        self.assertEqual(30, len(k["recent"][1]["t"]))
        self.assertEqual((42, 10, 3, 0), (k["stars"], k["lessons"], k["streak"], k["badges"]))

    def test_rate_limit(self):
        self.c.tv("sync")
        _, token = self.bind()
        codes = [self.c.req("POST", f"/api/p/{token}/cmd", {"type": "resume"})[0] for _ in range(22)]
        self.assertIn(429, codes)

    def test_stale_commands_expire(self):
        self.c.tv("sync")
        _, token = self.bind()
        self.c.req("POST", f"/api/p/{token}/cmd", {"type": "add_time", "minutes": 30})
        self.srv.service.s.q("UPDATE commands SET created = created - ?", app.CMD_TTL + 10)
        self.assertEqual([], self.c.tv("sync")[1]["commands"])
        self.assertEqual("expired", self.c.req("GET", f"/api/p/{token}/status")[1]["commands"][0]["state"])

    def test_unbind_and_leave(self):
        self.c.tv("sync")
        _, t1 = self.bind()
        _, t2 = self.bind()
        self.assertEqual(2, self.c.tv("sync")[1]["parents"])
        self.assertEqual(200, self.c.req("POST", f"/api/p/{t1}/leave")[0])
        self.assertEqual(404, self.c.req("GET", f"/api/p/{t1}/status")[0])
        self.c.tv("unbind_all")
        self.assertEqual(404, self.c.req("GET", f"/api/p/{t2}/status")[0])

    def test_offline_and_remaining_time(self):
        self.c.tv("sync", status={"free_left": 600})
        _, token = self.bind()
        self.srv.service.s.q("UPDATE devices SET last_seen = last_seen - 300")
        st = self.c.req("GET", f"/api/p/{token}/status")[1]
        self.assertFalse(st["online"])
        self.assertLessEqual(st["status"]["free_left"], 300)  # 按上报以来的时间折算

    def test_family_messages(self):
        self.c.tv("sync")
        _, token = self.bind()
        msg = lambda body: self.c.req("POST", f"/api/p/{token}/msg", body)
        jpeg = b"\xff\xd8\xff\xe0" + b"x" * 100
        self.assertEqual(400, msg({"text": "   "})[0])
        self.assertEqual(400, msg({"photo": base64.b64encode(b"GIF89a....").decode()})[0])
        self.assertEqual(400, msg({"photo": "not base64!"})[0])
        self.assertEqual(413, msg({"photo": base64.b64encode(b"\xff\xd8\xff" + b"x" * app.MSG_PHOTO).decode()})[0])
        s, p, _ = msg({"from": "妈妈", "text": "宝贝，晚饭在锅里，记得吃哦" + "！" * 300})
        self.assertEqual(200, s)
        s, p2, _ = msg({"from": "爸爸", "photo": base64.b64encode(jpeg).decode()})
        self.assertEqual(200, s)
        # 电视同步时收到，取照片，看过之后不再下发
        got = self.c.tv("sync")[1]["messages"]
        self.assertEqual([p["id"], p2["id"]], [m["id"] for m in got])
        self.assertEqual("妈妈", got[0]["from"])
        self.assertEqual(app.MSG_TEXT, len(got[0]["text"]))
        self.assertEqual([False, True], [m["photo"] for m in got])
        s, body, h = self.c.tv("msg_photo", id=p2["id"])
        self.assertEqual((200, jpeg, "image/jpeg"), (s, body, h["Content-Type"]))
        self.assertEqual(404, self.c.tv("msg_photo", id=p["id"])[0])
        other = {"device": "ZZZZZZZZZZ", "secret": hashlib.sha256(b"tv-2").hexdigest()}
        self.c.req("POST", "/api/tv/sync", other)
        self.assertEqual(404, self.c.req("POST", "/api/tv/msg_photo", {**other, "id": p2["id"]})[0])  # 别的电视取不到
        self.assertEqual("pending", self.c.req("GET", f"/api/p/{token}/status")[1]["messages"][0]["state"])
        self.c.tv("sync", msg_seen=[p["id"], p2["id"]])
        self.assertEqual([], self.c.tv("sync")[1]["messages"])
        self.assertEqual(["seen", "seen"], [m["state"] for m in self.c.req("GET", f"/api/p/{token}/status")[1]["messages"]])

    def test_message_limits(self):
        self.c.tv("sync")
        _, token = self.bind()
        codes = [self.c.req("POST", f"/api/p/{token}/msg", {"text": "hi"})[0] for _ in range(app.MSG_PER_DAY + 1)]
        self.assertEqual(429, codes[-1])
        self.assertEqual(5, len(self.c.tv("sync")[1]["messages"]))  # 一次最多下发 5 条
        self.srv.service.s.q("UPDATE messages SET created = created - ?", app.MSG_TTL + 10)
        self.assertEqual([], self.c.tv("sync")[1]["messages"])  # 电视太久没开：旧留言不再弹出
        self.assertEqual("expired", self.c.req("GET", f"/api/p/{token}/status")[1]["messages"][0]["state"])

    def test_bedtime_commands(self):
        self.c.tv("sync", status={"bedtime_on": True, "bedtime_sleep": 21 * 60, "bedtime_wake": 7 * 60, "bedtime_now": False})
        _, token = self.bind()
        st = self.c.req("GET", f"/api/p/{token}/status")[1]["status"]
        self.assertEqual((True, 1260, 420), (st["bedtime_on"], st["bedtime_sleep"], st["bedtime_wake"]))
        for body in ({"type": "set_bedtime", "minutes": -1}, {"type": "set_bedtime", "minutes": 1290},
                     {"type": "set_wake", "minutes": 400}, {"type": "bedtime_free", "minutes": 30}):
            self.assertEqual(200, self.c.req("POST", f"/api/p/{token}/cmd", body)[0], body)
        for body in ({"type": "set_bedtime", "minutes": 1440}, {"type": "bedtime_free", "minutes": 0}):
            self.assertEqual(400, self.c.req("POST", f"/api/p/{token}/cmd", body)[0], body)

    def test_expired_pair_code(self):
        self.c.tv("sync")
        s, p, _ = self.c.tv("pair")
        self.srv.service.s.q("UPDATE pairings SET expires = 0")
        self.assertEqual(410, self.c.req("GET", f"/b/{p['code']}")[0])


class DistTest(unittest.TestCase):
    """/dist/：题库、适配档案、升级包的下载"""

    def setUp(self):
        import tempfile
        self.tmp = tempfile.TemporaryDirectory()
        d = Path(self.tmp.name) / "dist"
        (d / "questions").mkdir(parents=True)
        (d / "apk").mkdir()
        (d / "questions" / "index.json").write_text('{"version":"v1","files":["primary.json"]}')
        (d / "questions" / "primary.json").write_text("[]")
        (d / "apk" / "quiz.apk").write_bytes(b"PK" + b"x" * 200_000)
        (d / "enlighten" / "f").mkdir(parents=True)
        (d / "enlighten" / "f" / "0123456789abcdef0123.webp").write_bytes(b"RIFF" + b"x" * 100)
        (d / "enlighten" / "f" / "0123456789abcdef0124.mp3").write_bytes(b"ID3" + b"x" * 100)
        (d / "secret.txt").write_text("不该被下载")
        (Path(self.tmp.name) / "outside.json").write_text('{"x":1}')
        (d / "link.json").symlink_to(Path(self.tmp.name) / "outside.json")
        self.srv = app.build_server(0, ":memory:", "https://x", "", dist_dir=str(d))
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.c = Client(self.srv.server_address[1])

    def tearDown(self):
        self.srv.shutdown(); self.srv.server_close(); self.srv.service.s.db.close(); self.tmp.cleanup()

    def test_serves_files(self):
        s, body, h = self.c.req("GET", "/dist/questions/index.json")
        self.assertEqual(200, s)
        self.assertEqual("v1", body["version"])
        self.assertEqual("no-cache", h["Cache-Control"])  # 清单每次都要回来问有没有更新
        s, body, h = self.c.req("GET", "/dist/apk/quiz.apk")
        self.assertEqual(200, s)
        self.assertEqual(200_002, len(body))
        self.assertEqual("application/vnd.android.package-archive", h["Content-Type"])
        # 内容没变：304，不重复下载
        c = http.client.HTTPConnection("127.0.0.1", self.srv.server_address[1], timeout=5)
        c.request("GET", "/dist/apk/quiz.apk", headers={"If-None-Match": h["ETag"]})
        r = c.getresponse(); r.read(); c.close()
        self.assertEqual(304, r.status)

    def test_serves_lesson_content(self):
        """启蒙乐园的插图和录音：类型正确，文件名由内容决定所以可以长期缓存"""
        c = http.client.HTTPConnection("127.0.0.1", self.srv.server_address[1], timeout=5)
        for name, ctype in (("0123456789abcdef0123.webp", "image/webp"), ("0123456789abcdef0124.mp3", "audio/mpeg")):
            c.request("GET", "/dist/enlighten/f/" + name)
            r = c.getresponse(); body = r.read()
            self.assertEqual(200, r.status)
            self.assertEqual(ctype, r.getheader("Content-Type"))
            self.assertIn("immutable", r.getheader("Cache-Control"))
            self.assertEqual(104 if name.endswith("webp") else 103, len(body))
        c.close()

    def test_refuses_anything_else(self):
        for path in ("/dist/secret.txt", "/dist/../app.py", "/dist/%2e%2e/app.py", "/dist/questions/../../outside.json",
                     "/dist/link.json", "/dist/", "/dist/nope.json", "/dist//etc/passwd.json"):
            self.assertEqual(404, self.c.req("GET", path)[0], path)

    def test_license_endpoint(self):
        self.assertEqual(404, self.c.req("GET", "/l/ABCDEFGHJK")[0])
        self.srv.service.s.q("INSERT INTO licenses(device, token, exp) VALUES(?,?,?)", "ABCDEFGHJK", "TVOS1.x.y", 1)
        s, body, _ = self.c.req("GET", "/l/abcdefghjk")
        self.assertEqual((200, b"TVOS1.x.y"), (s, body))
        self.assertEqual(404, self.c.req("GET", "/l/../../etc")[0])


class EnvFileTest(unittest.TestCase):
    def test_env_file_parsing(self):
        import os
        import tempfile
        with tempfile.NamedTemporaryFile("w", suffix=".env", delete=False, encoding="utf-8") as f:
            f.write("# 注释\n\nDOMAIN=tv.example.com\n"
                    "PLANS='[{\"id\":\"month\",\"name\":\"月卡\",\"days\":31,\"price\":1990}]'\n"
                    "QUOTED=\"a b\"\nEMPTY=\nKEEP_ME=from-file\n")
        os.environ["KEEP_ME"] = "from-env"
        try:
            env = app.load_env_file(f.name)
            self.assertEqual("tv.example.com", env["DOMAIN"])
            self.assertEqual(31, json.loads(env["PLANS"])[0]["days"])  # 单引号去掉，里面的双引号原样保留
            self.assertEqual("a b", env["QUOTED"])
            self.assertEqual("", env["EMPTY"])
            self.assertEqual("from-env", os.environ["KEEP_ME"])  # 已有的环境变量不覆盖
        finally:
            for k in ("DOMAIN", "PLANS", "QUOTED", "EMPTY", "KEEP_ME"):
                os.environ.pop(k, None)
            os.unlink(f.name)


try:
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    HAS_CRYPTO = True
except ImportError:  # pragma: no cover
    HAS_CRYPTO = False


@unittest.skipUnless(HAS_CRYPTO, "需要 cryptography")
class MemberTest(ServerCase):
    def setUp(self):
        self.priv = ec.generate_private_key(ec.SECP256R1())
        der = self.priv.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
        self.license_key = base64.b64encode(der).decode()
        super().setUp()

    def token(self, device=DEVICE, features=("remote",), days=30):
        b = lambda x: base64.urlsafe_b64encode(x).rstrip(b"=").decode()
        now = int(time.time() * 1000)
        body = b(json.dumps({"v": 1, "device": device, "plan": "family", "features": list(features),
                             "iat": now, "exp": now + days * 86400_000}).encode())
        sig = self.priv.sign(f"TVOS1.{body}".encode(), ec.ECDSA(hashes.SHA256()))
        return f"TVOS1.{body}.{b(sig)}"

    def cmd(self, token):
        return self.c.req("POST", f"/api/p/{token}/cmd", {"type": "add_time", "minutes": 15})

    def test_control_requires_membership(self):
        self.c.tv("sync")
        _, token = self.bind()
        st = self.c.req("GET", f"/api/p/{token}/status")[1]
        self.assertFalse(st["member"])  # 免费用户也能看状态
        self.assertEqual(402, self.cmd(token)[0])

        self.c.tv("sync", license=self.token(device="ZZZZZZZZZZ"))  # 别的电视的证书
        self.assertEqual(402, self.cmd(token)[0])
        self.c.tv("sync", license=self.token(features=("report",)))  # 套餐里没有远程管理
        self.assertEqual(402, self.cmd(token)[0])
        self.c.tv("sync", license=self.token(days=-1))  # 已过期
        self.assertEqual(402, self.cmd(token)[0])

        self.c.tv("sync", license=self.token())
        self.assertEqual(200, self.cmd(token)[0])
        self.assertTrue(self.c.req("GET", f"/api/p/{token}/status")[1]["member"])
        # 之后的同步不带证书也保持会员状态（直到到期）
        self.c.tv("sync")
        self.assertEqual(200, self.cmd(token)[0])

    def test_report_requires_membership(self):
        self.c.tv("sync", report={"days": [], "mistakes": [{"s": "语文", "q": "题", "a": "对", "p": "错"}]})
        _, token = self.bind()
        r = self.c.req("GET", f"/api/p/{token}/status")[1]["report"]
        self.assertEqual({"locked": True}, r)  # 没开通：看不到内容
        self.c.tv("sync", license=self.token(features=("remote", "report")))
        r = self.c.req("GET", f"/api/p/{token}/status")[1]["report"]
        self.assertFalse(r["locked"])
        self.assertEqual("题", r["data"]["mistakes"][0]["q"])

    def test_forged_license_rejected(self):
        self.c.tv("sync")
        _, token = self.bind()
        other = ec.generate_private_key(ec.SECP256R1())
        real = self.token()
        head, body, _ = real.split(".")
        sig = other.sign(f"{head}.{body}".encode(), ec.ECDSA(hashes.SHA256()))
        forged = f"{head}.{body}.{base64.urlsafe_b64encode(sig).rstrip(b'=').decode()}"
        self.c.tv("sync", license=forged)
        self.assertEqual(402, self.cmd(token)[0])


if __name__ == "__main__":
    unittest.main()
