#!/usr/bin/env bash
# 把题库发布到 Gitee 公开仓库，电视上的每日一练会自动更新。
#
#   本地运行：bash tools/publish_questions.sh            （用你电脑上 Gitee 的 SSH 密钥）
#   CI 运行： GITEE_TOKEN=私人令牌 bash tools/publish_questions.sh
#
# 发布目标读取 gradle.properties 里的 questionsGiteeRepo（用户名/仓库名），也可以用 GITEE_REPO 覆盖。
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
SRC="$ROOT/quiz/src/main/assets/questions"

REPO="${GITEE_REPO:-$(sed -n 's/^questionsGiteeRepo=//p' gradle.properties | tr -d '[:space:]')}"
if [ -z "$REPO" ]; then
  echo "请先在 gradle.properties 里填写 questionsGiteeRepo=用户名/仓库名" >&2
  exit 1
fi
BRANCH="${GITEE_BRANCH:-master}"

# 发布前必须通过校验，且 index.json 要是最新的
python3 tools/validate_questions.py >/dev/null || {
  python3 tools/validate_questions.py | grep '✗' >&2
  echo "题库校验没通过，已停止发布" >&2
  exit 1
}
python3 tools/validate_profiles.py >/dev/null || {
  python3 tools/validate_profiles.py | grep '✗' >&2
  echo "适配档案校验没通过，已停止发布" >&2
  exit 1
}

# 认证：有令牌就走 HTTPS（令牌放在请求头里，不会出现在地址和日志中），否则用 SSH
GIT=(git)
if [ -n "${GITEE_REMOTE:-}" ]; then
  REMOTE="$GITEE_REMOTE"          # 测试用：可以指向本地仓库
elif [ -n "${GITEE_TOKEN:-}" ]; then
  REMOTE="https://gitee.com/${REPO}.git"
  AUTH=$(printf '%s:%s' "${REPO%%/*}" "$GITEE_TOKEN" | base64 | tr -d '\n')
  GIT=(git -c "http.https://gitee.com/.extraheader=AUTHORIZATION: basic ${AUTH}")
else
  REMOTE="git@gitee.com:${REPO}.git"
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
if ! "${GIT[@]}" clone --quiet --depth 1 --branch "$BRANCH" "$REMOTE" "$WORK/repo" 2>/dev/null; then
  # 仓库还是空的：新建分支
  git init --quiet "$WORK/repo"
  git -C "$WORK/repo" checkout --quiet -b "$BRANCH"
  git -C "$WORK/repo" remote add origin "$REMOTE"
fi

cd "$WORK/repo"
find . -maxdepth 1 -name '*.json' -delete
cp "$SRC"/*.json .
# 适配档案（设备型号 → 指引），和题库一起发布，供电视管家在线更新
PROFILES="$ROOT/core/src/main/assets/device/profiles.json"
[ -f "$PROFILES" ] && cp "$PROFILES" device-profiles.json
# 会员证书（licenses/<本机编号>）：每张都绑定设备并带签名，公开放着也无法挪用或篡改
rm -rf licenses
if [ -d "$ROOT/licenses" ]; then
  mkdir licenses
  for f in "$ROOT"/licenses/*; do
    n="$(basename "$f")"
    [[ "$n" =~ ^[A-HJ-NP-Z2-9]{10}$ ]] || continue           # 只发布证书文件，其他文件（如笔记）一律不发
    head -c 6 "$f" | grep -q '^TVOS1\.' || { echo "跳过格式不对的证书：$n" >&2; continue; }
    cp "$f" "licenses/$n"
  done
fi
LICENSE_COUNT=$(find licenses -type f 2>/dev/null | wc -l | tr -d ' ')
# 应用升级包（tools/make_update.py 生成）：有新的才替换，没有就保留仓库里现有的
if [ -f "$ROOT/dist/update/update.json" ]; then
  rm -rf apk
  mkdir apk
  cp "$ROOT"/dist/update/*.apk "$ROOT/dist/update/update.json" apk/
fi
VERSION=$(python3 -c "import json;print(json.load(open('index.json'))['version'])")
COUNT=$(python3 -c "import json;print(json.load(open('index.json')).get('count',''))")
cat > README.md <<MD
# 每日一练 · 在线题库

这个仓库由 [tvos](https://github.com/laowangopc/tvos) 自动发布，请不要直接修改（会被覆盖）。

- 题目数量：${COUNT}
- 版本：${VERSION}
- 订阅地址：\`https://gitee.com/${REPO}/raw/${BRANCH}/index.json\`
MD

git add -A
if git diff --cached --quiet; then
  echo "题库和证书都没有变化，无需发布"
  exit 0
fi
git -c user.name="tvos-bot" -c user.email="tvos-bot@users.noreply.gitee.com" commit --quiet -m "题库更新：${COUNT} 题（${VERSION}）"
"${GIT[@]}" push --quiet origin "$BRANCH"
echo "已发布 ${COUNT} 题、${LICENSE_COUNT} 张会员证书：https://gitee.com/${REPO}/raw/${BRANCH}/index.json"
