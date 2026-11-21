#!/usr/bin/env bash
# 把题库、适配档案、应用升级包发布到自己的服务器（https://域名/dist/...），电视从那里下载。
# 由 GitHub 工作流调用（需要先用 .github/actions/server-ssh 连好服务器，别名 target）：
#
#   bash tools/publish_server.sh questions profiles     # 题库 + 适配档案
#   bash tools/publish_server.sh apk                    # 升级包（先运行 tools/make_update.py）
#
# 每一部分整体替换：先放到同一块盘上的临时目录，再一次改名换上去，电视不会下载到一半新一半旧的内容。
# 上传用 rsync 增量（只传有变化的部分），服务器上没有 rsync 时整包上传。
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

# ---------------------------------------------------------------- 上传
# 服务器上传很慢（约 20KB/s），所以用 rsync 增量上传：
#   服务器上留一份「上次发布的内容」（发布用户的 ~/.jzm-stage），rsync 只传有变化的部分：
#   启蒙乐园的文件名就是内容的指纹，已经有的直接跳过；APK 只传和上次不一样的块（插图、录音大多没变）。
#   传完再在服务器上复制一份、一次改名换上去，电视不会下载到一半新一半旧的内容。
# 服务器上没有 rsync 时退回原来的整包上传。
PARTS=$(ls -A "$STAGE" | tr '\n' ' ')
DIRS=$(for n in $PARTS; do [ -d "$STAGE/$n" ] && printf '%s ' "$n"; done; true)
if command -v rsync >/dev/null && ssh target 'command -v rsync >/dev/null'; then
  RSTAGE="$(ssh target 'echo $HOME')/.jzm-stage"
  # 第一次用增量上传：拿服务器上现有的内容当底子，不用从零传
  ssh target "[ -d '$RSTAGE' ] || { mkdir -p '$RSTAGE' && cp -a /opt/jianzhuomian/dist/. '$RSTAGE/' 2>/dev/null; rm -rf '$RSTAGE'/.old-* '$RSTAGE'/.dist-new*; true; }"
  # rsync 不会自己建多层目录：先建好
  ssh target "cd '$RSTAGE' && mkdir -p $DIRS enlighten/f"
  for name in $PARTS; do
    if [ "$name" = enlighten ]; then
      # 课程文件按内容指纹命名：服务器上有的就不再传，没用了的删掉
      rsync -rtz --ignore-existing --delete "$STAGE/enlighten/f/" "target:$RSTAGE/enlighten/f/"
      rsync -rtz --delete --exclude f/ "$STAGE/enlighten/" "target:$RSTAGE/enlighten/"
    elif [ -d "$STAGE/$name" ]; then
      rsync -rtz --delete "$STAGE/$name/" "target:$RSTAGE/$name/"
    else
      rsync -tz "$STAGE/$name" "target:$RSTAGE/$name"
    fi
    echo "  已上传 $name"
  done
  ssh target "${SUDO:-} bash -s -- '$RSTAGE' $PARTS" <<'REMOTE'
set -euo pipefail
RSTAGE="$1"; shift
B=/opt/jianzhuomian/dist
mkdir -p "$B"
NEW="$(mktemp -d /opt/jianzhuomian/.dist-new.XXXXXX)"
for name in "$@"; do cp -a "$RSTAGE/$name" "$NEW/$name"; done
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
  echo "✓ 已发布到服务器（增量上传）"
  exit 0
fi

echo "服务器上没有 rsync，整包上传"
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
