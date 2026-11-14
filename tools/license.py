#!/usr/bin/env python3
"""家长会员授权证书工具。

  python3 tools/license.py genkey                      # 生成签发密钥（一辈子一次，在自己电脑上做）
  python3 tools/license.py issue ABCD-EFGH-JK --days 365   # 给一台电视签发 / 续费 365 天
  python3 tools/license.py show ABCD-EFGH-JK           # 查看这台电视现在的证书

签发的证书写到 licenses/<本机编号>，随题库一起发布到 Gitee，电视会自动取走（12 小时内，或家长打开会员页时立即）。
证书绑定本机编号、带签名，公开放着也没关系：拷到别的电视上无效，也改不了到期时间。

私钥来源（按顺序）：环境变量 LICENSE_PRIVATE_KEY（PEM 全文，CI 用）→ --key 指定的文件 → ~/tvos-license-private.pem
需要：pip install cryptography
"""
import argparse
import base64
import json
import os
import re
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LICENSES = Path(os.environ.get("LICENSE_DIR") or ROOT / "licenses")  # LICENSE_DIR 仅测试用
DEFAULT_KEY = Path.home() / "tvos-license-private.pem"
PREFIX = "TVOS1"
ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
PLANS = {
    "family": ["remote", "report", "textbook", "multi_child"],
    "basic": ["textbook"],
}
DAY_MS = 86400_000

try:
    from cryptography.exceptions import InvalidSignature
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
except ImportError:  # pragma: no cover
    sys.exit("缺少依赖：请先运行  pip install cryptography")


def b64url(b: bytes) -> str:
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode()


def unb64url(s: str) -> bytes:
    return base64.urlsafe_b64decode(s + "=" * (-len(s) % 4))


def normalize_code(code: str) -> str:
    c = re.sub(r"[\s-]", "", code).upper()
    if len(c) != 10 or any(ch not in ALPHABET for ch in c):
        sys.exit(f"本机编号格式不对：{code}（应为 10 位，如 ABCD-EFGH-JK，在电视「电视管家 → 家长会员」里查看）")
    return c


def pretty(code: str) -> str:
    return "-".join(code[i:i + 4] for i in range(0, len(code), 4))


def load_private(path: str | None):
    pem = os.environ.get("LICENSE_PRIVATE_KEY")
    if pem:
        data = pem.encode()
    else:
        p = Path(path) if path else DEFAULT_KEY
        if not p.exists():
            sys.exit(f"找不到私钥 {p}。第一次使用请先运行：python3 tools/license.py genkey")
        data = p.read_bytes()
    return serialization.load_pem_private_key(data, password=None)


def public_b64(pub) -> str:
    der = pub.public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
    return base64.b64encode(der).decode()


def sign(priv, payload: dict) -> str:
    body = b64url(json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode())
    head = f"{PREFIX}.{body}"
    sig = priv.sign(head.encode(), ec.ECDSA(hashes.SHA256()))  # DER 编码，和 Java 的 SHA256withECDSA 一致
    return f"{head}.{b64url(sig)}"


def verify(pub, token: str, device: str | None = None) -> dict:
    parts = token.strip().split(".")
    if len(parts) != 3 or parts[0] != PREFIX:
        raise ValueError("格式不对")
    try:
        pub.verify(unb64url(parts[2]), f"{parts[0]}.{parts[1]}".encode(), ec.ECDSA(hashes.SHA256()))
    except InvalidSignature:
        raise ValueError("签名无效")
    payload = json.loads(unb64url(parts[1]))
    if device and payload.get("device") != device:
        raise ValueError("不是这台电视的证书")
    return payload


def fmt_ms(ms: int) -> str:
    return time.strftime("%Y-%m-%d", time.localtime(ms / 1000))


def cmd_genkey(a):
    out = Path(a.out).expanduser()
    if out.exists():
        sys.exit(f"已经存在 {out}，为防止覆盖已停止。")
    priv = ec.generate_private_key(ec.SECP256R1())
    pem = priv.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption())
    fd = os.open(out, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(pem)
    print(f"""
✓ 已生成签发私钥：{out}

1) 把下面这行填进仓库的 gradle.properties（这是公钥，可以公开）：
licensePublicKey={public_b64(priv.public_key())}

2) 在 GitHub 仓库 → Settings → Secrets and variables → Actions 新建 secret：
   名称 LICENSE_PRIVATE_KEY，值为 {out} 的全部内容（包括 BEGIN/END 两行）
   这样以后在手机上打开 GitHub → Actions →「签发会员证书」就能开通，不用电脑。

⚠ 私钥丢了：已售出的会员不受影响，但再也签发不了新证书（只能换钥匙并让所有用户升级应用）。
⚠ 私钥泄露：任何人都能伪造会员。请备份到两个安全的地方，绝不提交到仓库、绝不发到聊天里。
""")


def cmd_issue(a):
    code = normalize_code(a.device)
    priv = load_private(a.key)
    pub = priv.public_key()
    now = int(time.time() * 1000)
    start = now
    f = LICENSES / code
    if f.exists() and not a.fresh:
        try:
            old = verify(pub, f.read_text(), code)
            if old["exp"] > now:
                start = old["exp"]  # 续费：从原到期日往后加
                print(f"  续费：原到期 {fmt_ms(old['exp'])}")
        except ValueError as e:
            print(f"  原证书无效（{e}），重新签发")
    if a.plan not in PLANS:
        sys.exit(f"未知套餐 {a.plan}，可选：{', '.join(PLANS)}")
    payload = {"v": 1, "device": code, "plan": a.plan, "features": PLANS[a.plan], "iat": now, "exp": start + a.days * DAY_MS}
    token = sign(priv, payload)
    verify(pub, token, code)  # 自检
    LICENSES.mkdir(exist_ok=True)
    f.write_text(token)
    print(f"✓ {pretty(code)}  套餐 {a.plan}  到期 {fmt_ms(payload['exp'])}")
    print(f"  已写入 {f}，发布后电视会自动生效（家长打开会员页可立即刷新）")


def cmd_show(a):
    code = normalize_code(a.device)
    f = LICENSES / code
    if not f.exists():
        sys.exit(f"{pretty(code)} 还没有证书")
    token = f.read_text()
    try:
        pub = load_private(a.key).public_key()
        p = verify(pub, token, code)
        state = "有效" if p["exp"] > time.time() * 1000 else "已过期"
    except SystemExit:
        p = json.loads(unb64url(token.split(".")[1]))
        state = "（没有私钥，未验证签名）"
    print(f"{pretty(code)}  套餐 {p['plan']}  签发 {fmt_ms(p['iat'])}  到期 {fmt_ms(p['exp'])}  {state}")


def main():
    ap = argparse.ArgumentParser(description="家长会员授权证书工具")
    sub = ap.add_subparsers(dest="cmd", required=True)
    g = sub.add_parser("genkey", help="生成签发密钥")
    g.add_argument("--out", default=str(DEFAULT_KEY))
    g.set_defaults(fn=cmd_genkey)
    i = sub.add_parser("issue", help="签发或续费")
    i.add_argument("device", help="本机编号，如 ABCD-EFGH-JK")
    i.add_argument("--days", type=int, default=365)
    i.add_argument("--plan", default="family")
    i.add_argument("--fresh", action="store_true", help="不在原到期日上累加，从今天重新算")
    i.add_argument("--key")
    i.set_defaults(fn=cmd_issue)
    s = sub.add_parser("show", help="查看证书")
    s.add_argument("device")
    s.add_argument("--key")
    s.set_defaults(fn=cmd_show)
    a = ap.parse_args()
    if getattr(a, "days", 1) <= 0:
        sys.exit("--days 必须大于 0")
    a.fn(a)


if __name__ == "__main__":
    main()
