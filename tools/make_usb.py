#!/usr/bin/env python3
"""生成 U 盘安装包：dist/简桌面-U盘安装包.zip。

  ./gradlew assembleRelease           # 先编译（对外分发要配好正式签名）
  python3 tools/make_usb.py

解压后把「简桌面」文件夹整个拷到 U 盘根目录即可。家长只需要在电视上装一个「简桌面」，
打开后的设置向导会从 U 盘里自动装上其他应用（文件名 quiz.apk / manager.apk / enlighten.apk 不要改）。
"""
import shutil
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FOLDER = "简桌面"
FIRST = "先装这个-简桌面.apk"

GUIDE = """简桌面 · 安装说明
==================

一、准备
把这个「简桌面」文件夹整个拷到 U 盘的根目录（不要改里面的文件名），插到电视或电视盒子的 USB 口上。

二、安装（只需要手动装一个）
1. 在电视上打开「文件管理」「媒体中心」或「U 盘」之类的应用，进入 U 盘里的「简桌面」文件夹。
2. 选中「先装这个-简桌面.apk」，按确认键安装。
   · 如果提示「禁止安装未知来源应用」：到电视的 设置 → 安全（或 通用 / 账号与安全）里，
     打开「允许安装未知来源应用」，再装一次。
   · 如果电视上找不到能打开 U 盘的应用，或者点了没反应：见下面「装不上怎么办」。
3. 装好后打开「简桌面」。

三、按向导设置（U 盘先不要拔）
打开后会出现「开始使用」，从上到下做完：
  第 1 步  装上「每日一练」和「电视管家」——向导会自动从 U 盘里装，点一下就行
          家里有学龄前的小朋友，再装上「启蒙乐园」（识字、数学、英语、认识世界）
          装好后在 桌面设置 → 孩子模式 里把「启蒙乐园」勾成「孩子可用」
  第 2 步  设置家长密码、孩子的年级、多久答一次题
  第 3 步  把简桌面设为默认桌面、开启无障碍守护（向导会告诉你这台电视该点哪里）
做完选「设置好了，交给孩子」。之后可以拔掉 U 盘。

四、装不上怎么办
· 有些品牌的电视不允许从 U 盘安装应用。可以先在电视自带的应用商店里装一个「当贝市场」，
  用它里面的「本地安装 / U 盘安装」功能来装。
· 还是不行：请联系客服，可以用电脑通过网络帮你安装。
· 海信 VIDAA、三星、LG 等不是安卓系统的电视装不了，需要外接一个安卓电视盒子。

五、以后想重新设置
桌面右上角进入家长模式 → 桌面设置 → 重新运行设置向导。
"""


def main():
    out = ROOT / "dist" / "usb" / FOLDER
    shutil.rmtree(out.parent, ignore_errors=True)
    out.mkdir(parents=True)
    for module, name in (("launcher", FIRST), ("quiz", "quiz.apk"), ("manager", "manager.apk"), ("enlighten", "enlighten.apk")):
        src = ROOT / module / "build" / "outputs" / "apk" / "release" / f"{module}-release.apk"
        if not src.exists():
            sys.exit(f"找不到 {src.relative_to(ROOT)}，请先运行 ./gradlew assembleRelease")
        shutil.copy(src, out / name)
    # Windows 记事本需要 BOM 才能正确显示中文
    (out / "安装说明.txt").write_text(GUIDE, encoding="utf-8-sig", newline="\r\n")
    z = ROOT / "dist" / "简桌面-U盘安装包.zip"
    with zipfile.ZipFile(z, "w", zipfile.ZIP_DEFLATED) as f:
        for p in sorted(out.iterdir()):
            f.write(p, f"{FOLDER}/{p.name}")
    print(f"✓ {z.relative_to(ROOT)}（{z.stat().st_size // 1024} KB）")
    for p in sorted(out.iterdir()):
        print(f"  {FOLDER}/{p.name}")


if __name__ == "__main__":
    main()
