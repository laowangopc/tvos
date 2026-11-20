#!/usr/bin/env bash
# 把题库、适配档案、应用升级包发布到自己的服务器（https://域名/dist/...），电视从那里下载。
# 由 GitHub 工作流调用（需要先用 .github/actions/server-ssh 连好服务器，别名 target）：
#
#   bash tools/publish_server.sh questions profiles     # 题库 + 适配档案
#   bash tools/publish_server.sh apk                    # 升级包（先运行 tools/make_update.py）
#
# 每一部分整体替换：先放到同一块盘上的临时目录，再一次改名换上去，电视不会下载到一半新一半旧的内容。
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
[ $# -gt 0 ] || { echo "用法：$0 questions|profiles|apk|enlighten ..." >&2; exit 2; }

STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
for part in "$@"; do
  case "$part" in
    questions)
      python3 tools/validate_questions.py >/dev/null || { python3 tools/validate_questions.py | grep '✗' >&2; echo "题库校验没通过，已停止发布" >&2; exit 1; }
      mkdir -p "$STAGE/questions"
      cp quiz/src/main/assets/questions/*.json "$STAGE/questions/"
      echo "题库：$(python3 -c "import json;d=json.load(open('$STAGE/questions/index.json'));print(d.get('count'),'题，版本',d['version'])")"
      ;;
    profiles)
      python3 tools/validate_profiles.py >/dev/null || { python3 tools/validate_profiles.py | grep '✗' >&2; echo "适配档案校验没通过，已停止发布" >&2; exit 1; }
      cp core/src/main/assets/device/profiles.json "$STAGE/device-profiles.json"
      echo "适配档案：$(python3 -c "import json;print(len(json.load(open('$STAGE/device-profiles.json'))['profiles']),'条')" 2>/dev/null || echo 已准备)"
      ;;
    apk)
      [ -f dist/update/update.json ] || { echo "没有 dist/update/update.json，请先运行 tools/make_update.py" >&2; exit 1; }
      mkdir -p "$STAGE/apk"
      cp dist/update/update.json dist/update/*.apk "$STAGE/apk/"
      echo "升级包：$(python3 -c "import json;d=json.load(open('$STAGE/apk/update.json'));print(d['version_name'],'（',d['version_code'],'）')")"
      ;;
    enlighten)
      # 启蒙乐园的课程内容（插图、录音），电视用到时下载。先运行 tools/build_content.py --dist
      [ -f dist/enlighten/index.json ] || { echo "没有 dist/enlighten/index.json，请先运行 tools/build_content.py --dist" >&2; exit 1; }
      cp -r dist/enlighten "$STAGE/enlighten"
      echo "启蒙乐园内容：$(ls dist/enlighten/f | wc -l) 个文件"
      ;;
    *) echo "不认识的部分：$part" >&2; exit 2 ;;
  esac
done

tar czf "$STAGE.tgz" -C "$STAGE" .
trap 'rm -rf "$STAGE" "$STAGE.tgz"' EXIT
scp -q "$STAGE.tgz" target:/tmp/jzm-dist.tgz
ssh target "${SUDO:-} bash -s" <<'REMOTE'
set -euo pipefail
B=/opt/jianzhuomian/dist
mkdir -p "$B"
NEW="$(mktemp -d /opt/jianzhuomian/.dist-new.XXXXXX)"
tar xzf /tmp/jzm-dist.tgz -C "$NEW" && rm -f /tmp/jzm-dist.tgz
for p in "$NEW"/*; do
  name="$(basename "$p")"
  if [ -d "$p" ]; then
    [ -e "$B/$name" ] && mv "$B/$name" "$B/.old-$name"
    mv "$p" "$B/$name"
    rm -rf "$B/.old-$name"
  else
    mv -f "$p" "$B/$name"
  fi
  echo "  已更新 $name"
done
rmdir "$NEW"
chmod -R a+rX "$B"
REMOTE
echo "✓ 已发布到服务器"
