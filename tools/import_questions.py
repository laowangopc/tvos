#!/usr/bin/env python3
"""把表格里整理好的题目导入题库。

  python3 tools/import_questions.py template            生成空白表格 questions-template.csv（用 Excel / WPS 打开填写）
  python3 tools/import_questions.py check 我的题目.csv   只检查，不改题库
  python3 tools/import_questions.py add 我的题目.csv     检查并导入，然后自动更新题库清单
  python3 tools/import_questions.py gaps                 看哪个年级、哪个科目的题最少，优先补哪里

表格的列（第一行是表头，顺序随意）：
  科目  年级  题目  正确答案  错误选项1  错误选项2  错误选项3  解析  来源
  · 年级可以写 3、三年级、初一、高二
  · 来源必填：自己写的填「自编」；参考了别处的填书名或网址。以后有人质疑版权时能查到每道题的出处
  · Excel 另存为「CSV UTF-8」或普通 CSV 都可以（会自动识别编码）

导入时会：检查格式 → 和题库里已有的题去重 → 按年级写入 preschool / primary / middle / high.json → 更新 index.json。
有问题的行不会导入，会列出行号和原因。
"""
import csv
import io
import json
import re
import subprocess
import sys
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
QDIR = ROOT / "quiz/src/main/assets/questions"
SUBJECTS = ["语文", "拼音", "数学", "英语", "常识", "科学", "物理", "化学", "生物", "历史", "地理", "道德与法治", "思想政治"]
# 各年级实际开设的科目（数学由应用按年级自动出题，不在这里统计缺口）
EXPECTED = {
    0: ["语文", "拼音", "英语", "常识"],
    **{g: ["语文", "英语", "科学", "道德与法治"] for g in range(1, 7)},
    7: ["语文", "英语", "历史", "地理", "生物", "道德与法治"],
    8: ["语文", "英语", "物理", "历史", "地理", "生物", "道德与法治"],
    9: ["语文", "英语", "物理", "化学", "历史", "道德与法治"],
    **{g: ["语文", "英语", "物理", "化学", "生物", "历史", "地理", "思想政治"] for g in (10, 11, 12)},
}
GRADE_NAMES = ["学龄前", "一年级", "二年级", "三年级", "四年级", "五年级", "六年级", "初一", "初二", "初三", "高一", "高二", "高三"]
GRADE_ALIAS = {n: i for i, n in enumerate(GRADE_NAMES)}
GRADE_ALIAS.update({"学龄前": 0, "幼儿园": 0, "小班": 0, "中班": 0, "大班": 0})
GRADE_ALIAS.update({"七年级": 7, "八年级": 8, "九年级": 9, "小一": 1, "小二": 2, "小三": 3, "小四": 4, "小五": 5, "小六": 6})
COLUMNS = ["科目", "年级", "题目", "正确答案", "错误选项1", "错误选项2", "错误选项3", "解析", "来源"]
MAX_STEM, MAX_OPTION, MAX_EXPLAIN = 120, 40, 300  # 电视上一屏能舒服显示的长度


def file_for(grade: int) -> Path:
    return QDIR / ("preschool.json" if grade == 0 else "primary.json" if grade <= 6 else "middle.json" if grade <= 9 else "high.json")


def norm(s: str) -> str:
    """去重用：去掉空白和标点，统一全半角。'1+1=？' 和 '1 + 1 = ?' 算同一道题"""
    s = "".join(chr(ord(c) - 0xFEE0) if 0xFF01 <= ord(c) <= 0xFF5E else c for c in s)
    return re.sub(r"[\s\W_]+", "", s).lower()


def parse_grade(v: str):
    v = v.strip()
    if v in GRADE_ALIAS:
        return GRADE_ALIAS[v]
    m = re.fullmatch(r"(\d{1,2})(年级)?", v)
    return int(m.group(1)) if m and 0 <= int(m.group(1)) <= 12 else None


def read_rows(path: Path):
    raw = path.read_bytes()
    for enc in ("utf-8-sig", "gb18030"):
        try:
            text = raw.decode(enc)
            break
        except UnicodeDecodeError:
            continue
    else:
        sys.exit("看不懂这个文件的编码：请在 Excel 里另存为「CSV UTF-8（逗号分隔）」")
    first = text.split("\n", 1)[0]
    delim = "\t" if first.count("\t") > first.count(",") else ","
    rows = list(csv.reader(io.StringIO(text), delimiter=delim))
    if not rows:
        sys.exit("文件是空的")
    header = [h.strip() for h in rows[0]]
    missing = [c for c in COLUMNS if c not in header and c != "解析"]
    if missing:
        sys.exit(f"表头里缺少这些列：{'、'.join(missing)}。可以先运行 template 生成一份空白表格")
    idx = {c: header.index(c) for c in COLUMNS if c in header}
    out = []
    for n, r in enumerate(rows[1:], start=2):
        if not any(c.strip() for c in r):
            continue
        out.append((n, {c: (r[i].strip() if i < len(r) else "") for c, i in idx.items()}))
    return out


def load_bank():
    bank = {}
    for f in ("preschool.json", "primary.json", "middle.json", "high.json"):
        bank[f] = json.loads((QDIR / f).read_text(encoding="utf-8"))
    return bank


def check(rows, bank):
    """返回 (可导入的题目列表, 问题列表)"""
    seen = {(q["s"], norm(q["q"])): "题库里已有" for qs in bank.values() for q in qs}
    good, bad = [], []
    for n, r in rows:
        errs = []
        if r["科目"] not in SUBJECTS:
            errs.append(f"科目「{r['科目']}」不认识，应为：{'、'.join(SUBJECTS)}")
        g = parse_grade(r["年级"])
        if g is None:
            errs.append(f"年级「{r['年级']}」不认识，可以写 0～12、学龄前、三年级、初一、高二")
        stem, ans = r["题目"], r["正确答案"]
        wrongs = [r["错误选项1"], r["错误选项2"], r["错误选项3"]]
        if not stem:
            errs.append("题目是空的")
        elif len(stem) > MAX_STEM:
            errs.append(f"题目太长（{len(stem)} 字，最多 {MAX_STEM}）")
        if not ans or any(not w for w in wrongs):
            errs.append("正确答案和 3 个错误选项都要填")
        elif len({re.sub(r"\s+", "", x).lower() for x in [ans, *wrongs]}) != 4:  # 选项只忽略空格和大小写：-10 和 10 是不同的
            errs.append("4 个选项里有重复的")
        elif max(len(x) for x in [ans, *wrongs]) > MAX_OPTION:
            errs.append(f"选项太长（最多 {MAX_OPTION} 字）")
        if len(r.get("解析", "")) > MAX_EXPLAIN:
            errs.append(f"解析太长（最多 {MAX_EXPLAIN} 字）")
        if not r["来源"]:
            errs.append("来源没填（自己写的填「自编」）")
        if not errs:
            key = (r["科目"], norm(stem))
            if key in seen:
                errs.append(f"重复：{seen[key]}")
            else:
                seen[key] = f"和第 {n} 行重复"
        if errs:
            bad.append((n, stem[:20], errs))
        else:
            q = {"s": r["科目"], "g": g, "q": stem, "a": ans, "w": wrongs}
            if r.get("解析"):
                q["e"] = r["解析"]
            q["src"] = r["来源"]
            good.append(q)
    return good, bad


def write_bank(bank):
    for f, qs in bank.items():
        lines = ",\n".join("  " + json.dumps(q, ensure_ascii=False) for q in qs)
        (QDIR / f).write_text("[\n" + lines + "\n]\n", encoding="utf-8")


def cmd_template():
    out = Path("questions-template.csv")
    buf = io.StringIO()
    w = csv.writer(buf)
    w.writerow(COLUMNS)
    w.writerow(["语文", "三年级", "“春眠不觉晓”的下一句是？", "处处闻啼鸟", "夜来风雨声", "花落知多少", "春风吹又生", "出自孟浩然《春晓》。", "自编"])
    out.write_text(buf.getvalue(), encoding="utf-8-sig")  # 带 BOM，Excel 直接打开不乱码
    print(f"✓ 已生成 {out}：用 Excel / WPS 打开，删掉示例行，一行一道题")


def cmd_import(path: str, write: bool):
    rows = read_rows(Path(path))
    bank = load_bank()
    good, bad = check(rows, bank)
    for n, stem, errs in bad:
        print(f"✗ 第 {n} 行「{stem}」：{'；'.join(errs)}")
    per = Counter((q["g"], q["s"]) for q in good)
    print(f"\n共 {len(rows)} 行：可导入 {len(good)} 题，有问题 {len(bad)} 行")
    for (g, s), c in sorted(per.items()):
        print(f"  {GRADE_NAMES[g]} {s} +{c}")
    if not write:
        print("\n这是检查，没有改题库。确认无误后把 check 换成 add 再运行一次。")
        return 1 if bad else 0
    if not good:
        return 1
    for q in good:
        bank[file_for(q["g"]).name].append(q)
    write_bank(bank)
    r = subprocess.run([sys.executable, str(ROOT / "tools/validate_questions.py"), "--update-index"], capture_output=True, text=True)
    print("\n" + "\n".join(l for l in r.stdout.splitlines() if l.startswith(("共", "✗", "已更新"))))
    print(f"✓ 已导入 {len(good)} 题。提交并合并到 main 后会自动发布，电视 12 小时内更新。")
    return r.returncode


def cmd_gaps(minimum: int):
    per = Counter((q["g"], q["s"]) for qs in load_bank().values() for q in qs)
    total = sum(per.values())
    print(f"题库共 {total} 题。下面是少于 {minimum} 题的年级和科目（数学由应用自动出题，不算）：\n")
    gaps = sorted(((per[(g, s)], g, s) for g, subs in EXPECTED.items() for s in subs if per[(g, s)] < minimum))
    for c, g, s in gaps:
        print(f"  {GRADE_NAMES[g]:<4} {s:<6} 现有 {c:>2} 题，还差 {minimum - c}")
    print(f"\n共 {len(gaps)} 处偏少，补齐还需要 {sum(minimum - c for c, _, _ in gaps)} 题。")
    print("孩子每天大约答 10～20 题，同一年级同一科目少于 30 题时，一两周内就会遇到重复。")


def main():
    a = sys.argv[1:]
    if a[:1] == ["template"]:
        cmd_template()
    elif a[:1] in (["check"], ["add"]) and len(a) == 2:
        sys.exit(cmd_import(a[1], a[0] == "add"))
    elif a[:1] == ["gaps"]:
        cmd_gaps(int(a[1]) if len(a) > 1 else 30)
    else:
        print(__doc__)
        sys.exit(2)


if __name__ == "__main__":
    main()
