#!/usr/bin/env python3
"""用 ElevenLabs 批量生成「启蒙乐园」的固定语音，放到素材库 art/audio/（之后运行 tools/build_content.py）。

  ./gradlew :enlighten:testDebugUnitTest      # 先跑测试：会把要说的每句话写到 enlighten/build/phrases.txt
  python3 tools/gen_audio.py                  # 生成还没有录音的句子（已有的跳过）
  python3 tools/gen_audio.py --only 真棒！     # 重新生成某一句

需要环境变量 ELEVEN_API_KEY（云端会话里由网络代理代填，设成任意值即可）。
文件名是文字 SHA-1 的前 16 位，应用按同样的算法找录音；找不到的句子用电视自带的朗读。
"""
import argparse
import hashlib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
LIST = ROOT / "enlighten/build/phrases.txt"
# 录音存在素材库 art/audio/；哪些打包进应用、哪些放到服务器由 tools/build_content.py 决定
OUT = ROOT / "art"
VOICE = os.environ.get("ELEVEN_VOICE", "I23uc91tu5zY2PA1tKEN")  # Lin：标准普通话、温和的年轻女声
VOICE_EN = os.environ.get("ELEVEN_VOICE_EN", "oClOrzqamOXmtcB8iqTj")  # Emma：美式英语，给幼儿上课的老师声音


def english(text: str) -> bool:
    """纯英文的句子（英语单词）用英语老师的声音读"""
    return re.fullmatch(r"[A-Za-z][A-Za-z '\-.!?,]*", text) is not None
MODEL = os.environ.get("ELEVEN_MODEL", "eleven_v4")
CN = "零一二三四五六七八九十"


def cn_number(n: int) -> str:
    """0～99 的汉字读法：12 → 十二，20 → 二十"""
    if n <= 10:
        return CN[n]
    if n < 20:
        return "十" + CN[n - 10]
    tens, ones = divmod(n, 10)
    return CN[tens] + "十" + (CN[ones] if ones else "")


# 多音字：只改送去合成的文字（换成同音字），屏幕上显示的还是原文
POLYPHONES = {
    "一行白鹭": "一航白鹭",      # háng
    "草长莺飞": "草涨莺飞",      # zhǎng
    "数枝梅": "树枝梅",          # shù
    "为有暗香来": "未有暗香来",  # wèi
    "曲项向天歌": "区项向天歌",  # qū
    "春去花还在": "春去花孩在",  # hái
    "歌声振林樾": "歌声振林越",  # 樾 yuè（生僻字）
}


def spoken(text: str) -> str:
    """送去合成的文字：阿拉伯数字改成汉字，避免被读成英文；「2 点」读「两点」；多音字换成同音字"""
    if english(text):
        return text
    for k, v in POLYPHONES.items():
        text = text.replace(k, v)
    text = re.sub(r"(?<!\d)2 点", "两点", text)
    return re.sub(r"\d+", lambda m: cn_number(int(m.group())) if int(m.group()) < 100 else m.group(), text).replace(" ", "")


def tts(text: str) -> bytes:
    body = json.dumps({"text": spoken(text), "model_id": MODEL}).encode()
    req = urllib.request.Request(
        f"https://api.elevenlabs.io/v1/text-to-speech/{VOICE_EN if english(text) else VOICE}?output_format=mp3_22050_32", data=body,
        headers={"Content-Type": "application/json", "Accept": "audio/mpeg",
                 "xi-api-key": os.environ.get("ELEVEN_API_KEY", "proxy-injected")})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--only", default="", help="只生成这一句（原文）")
    ap.add_argument("--list", default=str(LIST), help="句子清单（默认启蒙乐园的；动一动用 quiz/build/move_phrases.txt）")
    ap.add_argument("--copy-to", default="", help="生成后把清单里的录音复制到这个目录（比如 quiz/src/main/assets）")
    ap.add_argument("--dry-run", action="store_true", help="只统计还缺多少句、多少字")
    a = ap.parse_args()
    lst = Path(a.list)
    if not lst.exists():
        sys.exit(f"没有 {lst}：先运行对应模块的测试（./gradlew :enlighten:testDebugUnitTest 或 :quiz:testDebugUnitTest）")
    rows = [l.split("\t", 1) for l in lst.read_text(encoding="utf-8").splitlines() if "\t" in l]
    if a.dry_run:
        missing = [t for n, t in rows if not (OUT / n).exists()]
        print(f"缺 {len(missing)} 句，约 {sum(len(spoken(t)) for t in missing)} 字")
        return
    done = 0
    for name, text in rows:
        assert name == "audio/" + hashlib.sha1(text.encode()).hexdigest()[:16] + ".mp3", (name, text)
        if a.only and text != a.only:
            continue
        dest = OUT / name
        if dest.exists() and not a.only:
            continue
        dest.parent.mkdir(parents=True, exist_ok=True)
        for attempt in range(3):
            try:
                data = tts(text)
                if len(data) < 1000:
                    raise OSError(f"录音太短（{len(data)} 字节）")
                dest.write_bytes(data)
                done += 1
                print(f"✓ {text}", flush=True)
                break
            except urllib.error.HTTPError as e:
                if e.code < 500 and e.code != 429:
                    sys.exit(f"✗ {text}：{e.code} {e.read().decode(errors='replace')[:300]}")
                print(f"… {text} 服务器忙（{e.code}），重试", flush=True)
            except OSError as e:
                print(f"… {text} 网络中断（{e}），重试", flush=True)
            time.sleep(8)
        else:
            sys.exit(f"✗ {text}：重试 3 次都失败")
    print(f"新生成 {done} 句，共 {len(rows)} 句")
    if a.copy_to:
        import shutil
        for name, _ in rows:
            dest = Path(a.copy_to) / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(OUT / name, dest)
        print(f"已复制 {len(rows)} 个录音到 {a.copy_to}")


if __name__ == "__main__":
    main()
