#!/usr/bin/env python3
"""校验适配档案 core/src/main/assets/device/profiles.json：
  python3 tools/validate_profiles.py
确保格式正确、每条都有指引、正则可编译、match 不会误伤，并和 App 的解析保持一致。
"""
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
PROFILES = ROOT / "core/src/main/assets/device/profiles.json"
# 与 DeviceProfile.steps / DeviceActivity 使用的键保持一致
STEP_KEYS = {"home", "overlay", "accessibility", "whitelist", "install"}

errors, warnings = [], []


def main():
    try:
        data = json.loads(PROFILES.read_text(encoding="utf-8"))
    except FileNotFoundError:
        errors.append(f"找不到 {PROFILES}")
        return
    except json.JSONDecodeError as e:
        errors.append(f"JSON 格式错误：{e}")
        return

    if not isinstance(data, dict) or "profiles" not in data:
        errors.append("顶层应是对象且含 profiles 数组")
        return
    profiles = data["profiles"]
    if not isinstance(profiles, list) or not profiles:
        errors.append("profiles 应是非空数组")
        return

    names = []
    generic = 0
    for i, p in enumerate(profiles):
        at = f"profiles[{i}]"
        name = p.get("name")
        if not name:
            errors.append(f"{at}: 缺少 name")
            name = at
        names.append(name)

        m = p.get("match")
        if m in (None, ""):
            generic += 1
        else:
            try:
                re.compile(m)
            except re.error as e:
                errors.append(f"{name}: match 正则无法编译：{e}")
            # 大小写：App 用小写 matchKey 匹配，正则含大写字母基本匹配不到
            if any(c.isupper() for c in m):
                warnings.append(f"{name}: match 含大写字母，App 按小写匹配，建议改成小写")

        for k in ("minSdk", "maxSdk"):
            if k in p and not isinstance(p[k], int):
                errors.append(f"{name}: {k} 应为整数")

        steps = p.get("steps", {})
        if not isinstance(steps, dict) or not steps:
            errors.append(f"{name}: 至少要有一条指引（steps）")
        else:
            for sk, sv in steps.items():
                if sk not in STEP_KEYS:
                    warnings.append(f"{name}: 未知指引键 '{sk}'（App 不会展示；已知键：{sorted(STEP_KEYS)}）")
                if not isinstance(sv, list) or not all(isinstance(x, str) and x.strip() for x in sv):
                    errors.append(f"{name}: steps.{sk} 应为非空字符串数组")

        ki = p.get("known_issues", [])
        if not isinstance(ki, list) or not all(isinstance(x, str) for x in ki):
            errors.append(f"{name}: known_issues 应为字符串数组")

    if generic == 0:
        warnings.append("没有通用兜底档案（match 为空的一条），未收录机型将没有任何指引")
    if generic > 1:
        warnings.append(f"有 {generic} 条通用兜底档案，只有排在最前的会生效")

    dup = {n for n in names if names.count(n) > 1}
    if dup:
        warnings.append(f"存在重名档案：{sorted(dup)}")

    # 兜底档案应排在最后（否则会先于专用档案匹配，专用档案永不生效）
    for i, p in enumerate(profiles[:-1]):
        if p.get("match") in (None, ""):
            errors.append(f"{p.get('name')}: 通用兜底档案（match 为空）必须排在最后一条")

    print(f"共 {len(profiles)} 条档案：{', '.join(names)}")


main()
for w in warnings:
    print("!", w)
for e in errors:
    print("✗", e)
print(f"{len(errors)} 个错误，{len(warnings)} 个警告")
sys.exit(1 if errors else 0)
