#!/usr/bin/env python3
"""生成拼音题（每日一练）：学龄前（g=0）和一年级（g=1）。

  python3 tools/gen_pinyin_questions.py          # 生成并追加到题库（题干已有的跳过）
  python3 tools/validate_questions.py --update-index

题目全部由下面的字表、词表按规则生成，读音逐个核对过；要加题就往表里加字、加词。
"""
import json
import random
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
QDIR = ROOT / "quiz/src/main/assets/questions"
rnd = random.Random(20261208)

# ---------------------------------------------------------------- 字表：字、拼音、组词（「X的Y」里的 X）
CHARS = [
    ("大", "dà", "大小"), ("小", "xiǎo", "大小"), ("人", "rén", "大人"), ("口", "kǒu", "门口"), ("手", "shǒu", "小手"),
    ("山", "shān", "高山"), ("水", "shuǐ", "河水"), ("火", "huǒ", "大火"), ("木", "mù", "木头"), ("土", "tǔ", "泥土"),
    ("日", "rì", "日出"), ("月", "yuè", "月亮"), ("天", "tiān", "天空"), ("上", "shàng", "上下"), ("下", "xià", "上下"),
    ("中", "zhōng", "中间"), ("门", "mén", "大门"), ("马", "mǎ", "小马"), ("牛", "niú", "黄牛"), ("羊", "yáng", "小羊"),
    ("鸟", "niǎo", "小鸟"), ("鱼", "yú", "小鱼"), ("虫", "chóng", "虫子"), ("米", "mǐ", "大米"), ("田", "tián", "田地"),
    ("禾", "hé", "禾苗"), ("竹", "zhú", "竹子"), ("花", "huā", "花朵"), ("草", "cǎo", "小草"), ("云", "yún", "白云"),
    ("雨", "yǔ", "下雨"), ("风", "fēng", "大风"), ("雪", "xuě", "下雪"), ("电", "diàn", "电灯"), ("车", "chē", "汽车"),
    ("书", "shū", "看书"), ("本", "běn", "本子"), ("笔", "bǐ", "铅笔"), ("刀", "dāo", "小刀"), ("尺", "chǐ", "尺子"),
    ("布", "bù", "花布"), ("衣", "yī", "衣服"), ("爸", "bà", "爸爸"), ("妈", "mā", "妈妈"), ("哥", "gē", "哥哥"),
    ("姐", "jiě", "姐姐"), ("弟", "dì", "弟弟"), ("妹", "mèi", "妹妹"), ("爷", "yé", "爷爷"), ("奶", "nǎi", "奶奶"),
    ("我", "wǒ", "我们"), ("你", "nǐ", "你好"), ("他", "tā", "他们"), ("来", "lái", "过来"), ("去", "qù", "出去"),
    ("吃", "chī", "吃饭"), ("喝", "hē", "喝水"), ("跑", "pǎo", "跑步"), ("跳", "tiào", "跳绳"), ("走", "zǒu", "走路"),
    ("看", "kàn", "看书"), ("听", "tīng", "听歌"), ("说", "shuō", "说话"), ("唱", "chàng", "唱歌"), ("笑", "xiào", "大笑"),
    ("哭", "kū", "哭鼻子"), ("红", "hóng", "红色"), ("黄", "huáng", "黄色"), ("蓝", "lán", "蓝色"), ("白", "bái", "白色"),
    ("黑", "hēi", "黑色"), ("绿", "lǜ", "绿色"), ("一", "yī", "一个"), ("二", "èr", "十二"), ("三", "sān", "三个"),
    ("四", "sì", "四个"), ("五", "wǔ", "五个"), ("六", "liù", "六个"), ("七", "qī", "七个"), ("八", "bā", "八个"),
    ("九", "jiǔ", "九个"), ("十", "shí", "十个"), ("鸭", "yā", "小鸭"), ("鹅", "é", "大鹅"), ("猫", "māo", "小猫"),
    ("狗", "gǒu", "小狗"), ("兔", "tù", "兔子"), ("猪", "zhū", "小猪"), ("熊", "xióng", "熊猫"), ("虎", "hǔ", "老虎"),
    ("桌", "zhuō", "桌子"), ("椅", "yǐ", "椅子"), ("灯", "dēng", "台灯"), ("球", "qiú", "皮球"), ("瓜", "guā", "西瓜"),
    ("果", "guǒ", "苹果"), ("蛋", "dàn", "鸡蛋"), ("面", "miàn", "面条"), ("汤", "tāng", "喝汤"), ("糖", "táng", "糖果"),
    ("星", "xīng", "星星"), ("河", "hé", "小河"), ("江", "jiāng", "长江"), ("船", "chuán", "小船"), ("飞", "fēi", "飞机"),
    ("叶", "yè", "树叶"), ("树", "shù", "大树"), ("家", "jiā", "回家"), ("学", "xué", "上学"), ("校", "xiào", "学校"),
    ("女", "nǚ", "女孩"), ("男", "nán", "男孩"), ("耳", "ěr", "耳朵"), ("目", "mù", "目光"), ("头", "tóu", "头发"),
    ("脚", "jiǎo", "小脚"), ("牙", "yá", "牙齿"), ("鼻", "bí", "鼻子"), ("毛", "máo", "羽毛"), ("皮", "pí", "皮球"),
    ("心", "xīn", "开心"), ("东", "dōng", "东西"), ("西", "xī", "西瓜"), ("南", "nán", "南方"), ("北", "běi", "北方"),
    ("春", "chūn", "春天"), ("夏", "xià", "夏天"), ("秋", "qiū", "秋天"), ("冬", "dōng", "冬天"), ("早", "zǎo", "早上"),
    ("晚", "wǎn", "晚上"), ("多", "duō", "多少"), ("少", "shǎo", "多少"), ("好", "hǎo", "你好"), ("高", "gāo", "高山"),
    ("坐", "zuò", "坐下"), ("回", "huí", "回家"), ("贝", "bèi", "贝壳"), ("杯", "bēi", "杯子"), ("怕", "pà", "害怕"),
    ("草", "cǎo", "草地"), ("菜", "cài", "青菜"), ("哭", "kū", "大哭"), ("宝", "bǎo", "宝贝"), ("包", "bāo", "书包"),
]
# 去掉同字重复（只留第一个）
_seen = set()
CHARS = [c for c in CHARS if not (c[0] in _seen or _seen.add(c[0]))]

# ---------------------------------------------------------------- 词表：词、拼音（每个字一个音节，轻声不标调）
WORDS = [
    ("苹果", "píng guǒ"), ("西瓜", "xī guā"), ("老师", "lǎo shī"), ("同学", "tóng xué"), ("学校", "xué xiào"),
    ("太阳", "tài yáng"), ("白云", "bái yún"), ("大海", "dà hǎi"), ("小鸟", "xiǎo niǎo"), ("熊猫", "xióng māo"),
    ("老虎", "lǎo hǔ"), ("公鸡", "gōng jī"), ("汽车", "qì chē"), ("飞机", "fēi jī"), ("火车", "huǒ chē"),
    ("电视", "diàn shì"), ("书包", "shū bāo"), ("铅笔", "qiān bǐ"), ("雨伞", "yǔ sǎn"), ("牙刷", "yá shuā"),
    ("米饭", "mǐ fàn"), ("面条", "miàn tiáo"), ("鸡蛋", "jī dàn"), ("牛奶", "niú nǎi"), ("草地", "cǎo dì"),
    ("花园", "huā yuán"), ("春天", "chūn tiān"), ("夏天", "xià tiān"), ("秋天", "qiū tiān"), ("冬天", "dōng tiān"),
    ("跑步", "pǎo bù"), ("唱歌", "chàng gē"), ("跳舞", "tiào wǔ"), ("读书", "dú shū"), ("写字", "xiě zì"),
    ("洗手", "xǐ shǒu"), ("刷牙", "shuā yá"), ("睡觉", "shuì jiào"), ("起床", "qǐ chuáng"), ("吃饭", "chī fàn"),
    ("喝水", "hē shuǐ"), ("红花", "hóng huā"), ("小河", "xiǎo hé"), ("大山", "dà shān"), ("田野", "tián yě"),
]
# 轻声词：第二个字读轻声
NEUTRAL = [("妈妈", "mā ma"), ("爸爸", "bà ba"), ("奶奶", "nǎi nai"), ("爷爷", "yé ye"), ("哥哥", "gē ge"),
           ("姐姐", "jiě jie"), ("弟弟", "dì di"), ("妹妹", "mèi mei"), ("兔子", "tù zi"), ("桌子", "zhuō zi"),
           ("椅子", "yǐ zi"), ("耳朵", "ěr duo"), ("月亮", "yuè liang"), ("星星", "xīng xing")]

TONES = ["āáǎà", "ōóǒò", "ēéěè", "īíǐì", "ūúǔù", "ǖǘǚǜ"]
PLAIN = "aoeiuü"
INITIALS = ["zh", "ch", "sh", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h", "j", "q", "x", "r", "z", "c", "s", "y", "w"]
FINALS = ["a", "o", "e", "i", "u", "ü", "ai", "ei", "ui", "ao", "ou", "iu", "ie", "üe", "er", "an", "en", "in", "un", "ün", "ang", "eng", "ing", "ong"]
WHOLE = ["zhi", "chi", "shi", "ri", "zi", "ci", "si", "yi", "wu", "yu", "ye", "yue", "yuan", "yin", "yun", "ying"]
NEAR = {"b": ["p", "d"], "p": ["b", "q"], "d": ["t", "b"], "t": ["d", "f"], "n": ["l", "m"], "l": ["n", "r"], "m": ["n", "f"],
        "f": ["h", "t"], "g": ["k", "h"], "k": ["g", "h"], "h": ["f", "k"], "j": ["q", "x"], "q": ["j", "x"], "x": ["q", "j"],
        "zh": ["z", "ch"], "ch": ["c", "zh"], "sh": ["s", "ch"], "r": ["l", "y"], "z": ["zh", "c"], "c": ["ch", "z"],
        "s": ["sh", "c"], "y": ["w", "r"], "w": ["y", "h"]}
TONE_NAME = ["第一声", "第二声", "第三声", "第四声"]


def tone_of(py):
    for ch in py:
        for g in TONES:
            if ch in g:
                return g.index(ch) + 1
    return 0


def plain(py):
    out = ""
    for ch in py:
        for i, g in enumerate(TONES):
            if ch in g:
                ch = PLAIN[i]
                break
        out += ch
    return out


def retone(py, t):
    """把音节换成第 t 声（1～4）"""
    for k, ch in enumerate(py):
        for i, g in enumerate(TONES):
            if ch in g:
                return py[:k] + g[t - 1] + py[k + 1:]
    return py


def split(py):
    """声母、带调的韵母；y w 开头的、整体认读的返回 None"""
    p = plain(py)
    if p in WHOLE:
        return None
    ini = next((i for i in INITIALS if p.startswith(i) and len(p) > len(i)), "")
    fin_toned = py[len(ini):]
    fin = p[len(ini):]
    if ini in ("j", "q", "x") and fin.startswith("u"):
        fin = "ü" + fin[1:]
        fin_toned = {"ū": "ǖ", "ú": "ǘ", "ǔ": "ǚ", "ù": "ǜ", "u": "ü"}[fin_toned[0]] + fin_toned[1:]
    return ini, fin, fin_toned


def pick_wrong(answer, pool, n=3):
    out = []
    for x in pool:
        if x != answer and x not in out:
            out.append(x)
        if len(out) == n:
            break
    return out


Q = []  # (g, 题干, 答案, 干扰项, 解释)


def add(g, q, a, w, e=None):
    if len(w) == 3 and a not in w and len(set(w)) == 3:
        Q.append((g, q, a, w, e))


# ---------------------------------------------------------------- 学龄前
by_py = {}
for c, py, w in CHARS:
    by_py.setdefault(plain(py), []).append((c, py, w))

for idx, (c, py, word) in enumerate(CHARS):
    sp = split(py)
    # 1. 看拼音找字：干扰项优先选声母相同或韵母相同的字
    others = [x for x in CHARS if plain(x[1]) != plain(py)]
    rnd.shuffle(others)
    if sp:
        others.sort(key=lambda x: 0 if (split(x[1]) and (split(x[1])[0] == sp[0] or split(x[1])[1] == sp[1])) else 1)
    add(0, f"拼音“{py}”是哪个字？", c, [x[0] for x in others[:3]])

    # 2. 拼一拼：声母 + 韵母
    if sp and sp[0]:
        ini, fin, fin_t = sp
        t = tone_of(py)
        cands = [n + fin_t for n in NEAR.get(ini, [])] + ([ini + retone(fin_t, (t % 4) + 1)] if t else [])
        add(0, f"{ini} 和 {fin_t} 拼在一起，读作什么？", py, pick_wrong(py, cands))

    # 3. 声母是哪个（隔一个字出一道，免得太多）
    if sp and sp[0] and idx % 2 == 0:
        ini = sp[0]
        pool = NEAR.get(ini, []) + [x for x in INITIALS if x not in NEAR.get(ini, []) and x != ini]
        add(0, f"{word}的“{c}”（{py}），声母是哪个？", ini, pick_wrong(ini, pool))

    # 4. 韵母是哪个（只考 24 个基本韵母；y w 开头的韵母说法不一，不考）
    if sp and sp[1] in FINALS and sp[0] not in ("y", "w"):
        fin = sp[1]
        near = [f for f in FINALS if f != fin and (f[0] == fin[0] or f.rstrip("g") == fin.rstrip("g"))]
        rnd.shuffle(near)
        rest = [f for f in FINALS if f not in near and f != fin]
        rnd.shuffle(rest)
        add(0, f"{word}的“{c}”（{py}），韵母是哪个？", fin, pick_wrong(fin, near + rest))

    # 5. 第几声（隔一个字出一道）
    t = tone_of(py)
    if t and idx % 2 == 1:
        add(0, f"“{c}”读 {py}，是第几声？", TONE_NAME[t - 1], [x for x in TONE_NAME if x != TONE_NAME[t - 1]])

# 6. 声母一样的字
for c, py, word in CHARS[::3]:
    sp = split(py)
    if not sp or not sp[0]:
        continue
    same = [x for x in CHARS if x[0] != c and split(x[1]) and split(x[1])[0] == sp[0]]
    diff = [x for x in CHARS if split(x[1]) and split(x[1])[0] in NEAR.get(sp[0], [])]
    if same and len(diff) >= 3:
        rnd.shuffle(diff)
        add(0, f"哪个字的声母和“{c}”（{py}）一样？", rnd.choice(same)[0], [x[0] for x in diff[:3]],
            f"“{c}”的声母是 {sp[0]}。")

# ---------------------------------------------------------------- 一年级
# 7. 两拼、三拼、整体认读
KINDS = ["两拼音节", "三拼音节", "整体认读音节", "单韵母"]
for c, py, word in CHARS:
    p = plain(py)
    if p in WHOLE:
        kind = "整体认读音节"
    else:
        sp = split(py)
        if not sp or not sp[0]:
            continue
        fin = sp[1]
        if fin in FINALS:
            kind = "两拼音节"
        elif fin[0] in "iuü" and fin[1:] in FINALS + ["a", "o", "e", "an", "ang", "ao", "ong"]:
            kind = "三拼音节"
        else:
            continue
    add(1, f"“{c}”的拼音 {py} 是什么音节？", kind, [k for k in KINDS if k != kind],
        "声母+韵母是两拼，声母+介母+韵母是三拼；zhi chi shi ri zi ci si yi wu yu ye yue yuan yin yun ying 是整体认读音节。")

# 8. ü 见了 j q x y 去两点
# y 开头的 yu yue yuan yun 是整体认读音节，不当作「相拼」来考
for ini in ["j", "q", "x"]:
    for fin, wrong_extra in [("ü", "u"), ("üe", "ue"), ("ün", "un"), ("üan", "uan")]:
        written = ini + fin.replace("ü", "u")
        wrong = [ini + fin, ini + fin.replace("ü", "v"), ini + "i" + fin.replace("ü", "u")]
        add(1, f"{ini} 和 {fin} 相拼，正确的写法是哪个？", written, wrong, "小 ü 见了 j q x，去掉两点还读 ü。")

# 9. 声调标在哪：同一个音节不同写法
for c, py, word in CHARS:
    p = plain(py)
    vowels = [k for k, ch in enumerate(p) if ch in PLAIN]
    if len(vowels) < 2 or not tone_of(py):
        continue
    t = tone_of(py)
    wrong = []
    for k in vowels:
        cand = p[:k] + TONES[PLAIN.index(p[k])][t - 1] + p[k + 1:]
        if cand != py:
            wrong.append(cand)
    wrong.append(retone(py, (t % 4) + 1))
    add(1, f"“{c}”的拼音，声调标得对的是哪个？", py, wrong[:3], "有 a 标 a，没 a 找 o e，i u 并列标在后。")

# 10. 词语的拼音
for word, py in WORDS:
    syl = py.split()
    wrong = set()
    for k, s in enumerate(syl):
        t = tone_of(s)
        if t:
            w = syl.copy(); w[k] = retone(s, (t % 4) + 1); wrong.add(" ".join(w))
        sp = split(s)
        if sp and sp[0] in NEAR:
            w = syl.copy(); w[k] = NEAR[sp[0]][0] + sp[2]; wrong.add(" ".join(w))
    wrong = sorted(wrong)
    rnd.shuffle(wrong)
    add(1, f"“{word}”的拼音是哪个？", py, wrong[:3])

# 11. 轻声
for word, py in NEUTRAL:
    add(1, f"“{word}”（{py}）的第二个字读什么声调？", "轻声", ["第一声", "第二声", "第四声"], "轻声不标声调，读得又轻又短。")

# 12. 大写字母
for low in "bdpqmnfthgkjxrwyl":
    up = low.upper()
    pool = [x.upper() for x in NEAR.get(low, [])] + list("BDPQRUVWMN")
    add(1, f"字母 {low} 的大写是哪个？", up, pick_wrong(up, pool))

# ---------------------------------------------------------------- 写入题库（题干已有的跳过）
def write(fname, g):
    path = QDIR / fname
    data = json.loads(path.read_text(encoding="utf-8"))
    have = {(q["s"], q["q"]) for f in QDIR.glob("*.json") if f.name != "index.json"
            for q in json.loads(f.read_text(encoding="utf-8"))}
    n = 0
    for qg, q, a, w, e in Q:
        if qg != g or ("拼音", q) in have:
            continue
        item = {"s": "拼音", "g": g, "q": q, "a": a, "w": w}
        if e:
            item["e"] = e
        item["src"] = "自编"
        data.append(item)
        have.add(("拼音", q))
        n += 1
    # 和原文件一样：一行一道题
    path.write_text("[\n" + ",\n".join("  " + json.dumps(q, ensure_ascii=False) for q in data) + "\n]\n", encoding="utf-8")
    return n


if __name__ == "__main__":
    print(f"学龄前新增 {write('preschool.json', 0)} 题，一年级新增 {write('primary.json', 1)} 题")
