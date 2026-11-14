#!/usr/bin/env python3
"""生成上线需要的两把密钥（一辈子只做一次）。在你自己的电脑上运行，Windows / Mac / Linux 都可以：

    pip install cryptography
    python tools/make_keys.py

会在你的用户目录下生成文件夹「简桌面密钥」，里面有：
    release-keystore.p12          正式签名（应用的身份证）。以后每次发布新版本都要用它
    release-keystore.base64.txt   上面那个文件的文本形式，用来填 GitHub Secret
    license-private.pem           会员签发私钥。放到服务器上，用于付款后自动开通会员
    填写说明.txt                   每样东西填到哪里

⚠ 这个文件夹请备份到至少两个安全的地方（比如加密的网盘 + U 盘）。
  正式签名丢了：已经装了应用的电视再也收不到升级，只能卸载重装（家长设置全部丢失）。
  会员私钥泄露：任何人都能伪造会员。
  不要提交到代码仓库，不要发到聊天里。
"""
import base64
import datetime
import os
import secrets
import string
import sys
from pathlib import Path

try:
    from cryptography import x509
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec, rsa
    from cryptography.hazmat.primitives.serialization import pkcs12
    from cryptography.x509.oid import NameOID
except ImportError:
    sys.exit("缺少依赖，请先运行：pip install cryptography")

ALIAS = "tvos"  # 和 gradle/tvos-app.gradle 里默认的签名别名一致


def write_private(path: Path, data: bytes):
    """新建文件，只有自己能读；已经存在就不覆盖"""
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "wb") as f:
        f.write(data)


def main():
    out = Path(sys.argv[1]).expanduser() if len(sys.argv) > 1 else Path.home() / "简桌面密钥"
    if out.exists() and any(out.iterdir()):
        sys.exit(f"{out} 已经存在且不是空的。为防止覆盖已有的密钥，已停止。\n"
                 f"如果确实要重新生成，请先把这个文件夹移到别处（不要直接删除，里面可能是在用的密钥）。")
    out.mkdir(parents=True, exist_ok=True)

    # ---- 1. 正式签名：RSA 4096，证书有效期 100 年，PKCS12 格式（Android 打包工具直接认）
    password = "".join(secrets.choice(string.ascii_letters + string.digits) for _ in range(24))
    key = rsa.generate_private_key(public_exponent=65537, key_size=4096)
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "jianzhuomian")])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
            .serial_number(x509.random_serial_number())
            .not_valid_before(now - datetime.timedelta(days=1))
            .not_valid_after(now + datetime.timedelta(days=365 * 100))
            .sign(key, hashes.SHA256()))
    p12 = pkcs12.serialize_key_and_certificates(ALIAS.encode(), key, cert, None,
                                                serialization.BestAvailableEncryption(password.encode()))
    write_private(out / "release-keystore.p12", p12)
    b64 = base64.b64encode(p12).decode()
    write_private(out / "release-keystore.base64.txt", b64.encode())
    fingerprint = cert.fingerprint(hashes.SHA256()).hex(":").upper()

    # ---- 2. 会员签发密钥：ECDSA P-256（和 tools/license.py、电视端、服务端一致）
    lk = ec.generate_private_key(ec.SECP256R1())
    write_private(out / "license-private.pem",
                  lk.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8, serialization.NoEncryption()))
    pub = base64.b64encode(lk.public_key().public_bytes(serialization.Encoding.DER,
                                                        serialization.PublicFormat.SubjectPublicKeyInfo)).decode()

    guide = f"""简桌面 · 密钥填写说明（生成于 {now:%Y-%m-%d %H:%M} UTC）

⚠ 整个文件夹请备份到至少两个安全的地方。不要提交到代码仓库，不要发到聊天里。

一、GitHub 仓库 → Settings → Secrets and variables → Actions → Repository secrets → New repository secret
   1. 名称 TVOS_KEYSTORE_BASE64     值：release-keystore.base64.txt 的全部内容
   2. 名称 TVOS_KEYSTORE_PASSWORD   值：{password}

二、服务器：把 license-private.pem 传到服务器，然后运行配置脚本
   scp license-private.pem ubuntu@服务器IP:/tmp/
   ssh ubuntu@服务器IP
   sudo mv /tmp/license-private.pem /opt/jianzhuomian/secrets/
   sudo bash /opt/jianzhuomian/app/deploy/configure.sh

三、仓库的 gradle.properties（这是公钥，可以公开，也可以直接发给开发者帮你填）
   licensePublicKey={pub}

正式签名证书指纹（SHA-256，用来核对，公开无妨）：
   {fingerprint}
"""
    write_private(out / "填写说明.txt", guide.encode("utf-8"))

    print(f"""
✓ 已生成到：{out}

接下来：
  1. 打开「填写说明.txt」，按里面三步填好
  2. 马上把整个文件夹备份到两个安全的地方

公钥（可以发给开发者帮你填到 gradle.properties）：
licensePublicKey={pub}
""")


if __name__ == "__main__":
    main()
