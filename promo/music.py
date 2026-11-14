#!/usr/bin/env python3
"""宣传片配乐：纯程序合成的氛围音乐（没有任何采样素材，不涉及版权）。
用法：python3 promo/music.py  → promo/out/music.wav
"""
import pathlib
import wave

import numpy as np

SR = 44100
DUR = 62.0
N = int(SR * DUR)
t = np.arange(N) / SR
rng = np.random.default_rng(7)


def note(name: str) -> float:
    names = {"C": 0, "C#": 1, "D": 2, "D#": 3, "E": 4, "F": 5, "F#": 6, "G": 7, "G#": 8, "A": 9, "A#": 10, "B": 11}
    n, octv = name[:-1], int(name[-1])
    return 440.0 * 2 ** ((names[n] + 12 * (octv + 1) - 69) / 12)


# 和弦进行（每个约 7.75 秒）：温暖、开阔，不悲不喜
CHORDS = [
    ["F3", "A3", "C4", "E4", "G4"],
    ["E3", "G3", "B3", "D4", "F#4"],
    ["A2", "E3", "G3", "C4", "E4"],
    ["C3", "G3", "B3", "E4", "G4"],
    ["F3", "A3", "C4", "E4", "A4"],
    ["G2", "D3", "B3", "E4", "G4"],
    ["A2", "E3", "C4", "E4", "B4"],
    ["C3", "G3", "D4", "E4", "B4"],
]
SEG = DUR / len(CHORDS)


def env_segment(start, length, attack=2.6, release=3.2):
    """一段和弦的包络：缓慢起、缓慢收，和下一段交叠"""
    e = np.zeros(N)
    s0 = int(start * SR)
    s1 = int(min(DUR, start + length + release) * SR)
    x = t[s0:s1] - start
    up = np.clip(x / attack, 0, 1)
    down = np.clip(1 - (x - length) / release, 0, 1)
    e[s0:s1] = np.sin(up * np.pi / 2) ** 2 * down
    return e


def pad(stereo_detune):
    out = np.zeros(N)
    for i, ch in enumerate(CHORDS):
        e = env_segment(i * SEG, SEG)
        for j, n in enumerate(ch):
            f = note(n)
            ph = rng.uniform(0, 2 * np.pi)
            tone = (
                np.sin(2 * np.pi * f * (1 + stereo_detune) * t + ph)
                + np.sin(2 * np.pi * f * (1 - stereo_detune) * t + ph * 1.3)
                + 0.22 * np.sin(2 * np.pi * 2 * f * t + ph)
                + 0.06 * np.sin(2 * np.pi * 3 * f * t)
            )
            # 每个音轻微的音量起伏，像在呼吸（6.4 秒，与界面的呼吸节拍一致）
            lfo = 0.85 + 0.15 * np.sin(2 * np.pi * t / 6.4 + j)
            out += tone * e * lfo * (0.9 if j else 0.7)
    return out


def sub():
    out = np.zeros(N)
    for i, ch in enumerate(CHORDS):
        f = note(ch[0]) / 2
        out += np.sin(2 * np.pi * f * t) * env_segment(i * SEG, SEG, 3.0, 3.0)
    return out * 0.9


def shimmer():
    out = np.zeros(N)
    for i, ch in enumerate(CHORDS):
        f = note(ch[-1]) * 2
        trem = 0.5 + 0.5 * np.sin(2 * np.pi * 0.23 * t + i)
        out += np.sin(2 * np.pi * f * t) * trem * env_segment(i * SEG + 1.5, SEG - 1.0, 3.0, 2.5)
    return out * 0.18


def bells():
    """段落开始处的铃音（五声音阶）"""
    hits = [(0.9, "E6"), (6.4, "G5"), (13.5, "A5"), (20.6, "E6"), (26.9, "D6"), (32.9, "G5"),
            (36.4, "C6"), (41.8, "A5"), (47.5, "E6"), (53.9, "G5"), (54.3, "C6"), (56.1, "E6")]
    out = np.zeros(N)
    for at, n in hits:
        f = note(n)
        s0 = int(at * SR)
        x = t[s0:] - at
        dec = np.exp(-x / 2.2)
        tone = np.sin(2 * np.pi * f * x) + 0.35 * np.sin(2 * np.pi * 2.76 * f * x) * np.exp(-x / 0.6) \
            + 0.15 * np.sin(2 * np.pi * 5.4 * f * x) * np.exp(-x / 0.25)
        atk = np.clip(x / 0.004, 0, 1)
        out[s0:] += tone * dec * atk
    return out * 0.32


def reverb(x, seconds=3.4, seed=3):
    """卷积混响：指数衰减的噪声冲激响应（先做简单低通，让尾音更暖）"""
    r = np.random.default_rng(seed)
    L = int(seconds * SR)
    ir = r.standard_normal(L) * np.exp(-np.arange(L) / (SR * 0.9))
    k = 24
    ir = np.convolve(ir, np.ones(k) / k, mode="same")
    ir[0] = 0
    ir /= np.sqrt(np.sum(ir ** 2))
    n = len(x) + L
    size = 1 << (n - 1).bit_length()
    y = np.fft.irfft(np.fft.rfft(x, size) * np.fft.rfft(ir, size), size)[: len(x)]
    return y


def channel(detune, seed):
    dry = pad(detune) * 0.11 + sub() * 0.10 + shimmer() + bells()
    wet = reverb(dry, seed=seed)
    return dry * 0.55 + wet * 0.55


left = channel(0.0016, 3)
right = channel(0.0022, 5)
mix = np.stack([left, right], axis=1)
# 淡入淡出
fade_in = np.clip(t / 1.5, 0, 1)[:, None]
fade_out = np.clip((DUR - t) / 3.5, 0, 1)[:, None]
mix *= fade_in * fade_out
mix /= np.max(np.abs(mix)) / 0.85

out = pathlib.Path(__file__).resolve().parent / "out"
out.mkdir(exist_ok=True)
with wave.open(str(out / "music.wav"), "wb") as w:
    w.setnchannels(2)
    w.setsampwidth(2)
    w.setframerate(SR)
    w.writeframes((mix * 32767).astype("<i2").tobytes())
print("done", out / "music.wav")
