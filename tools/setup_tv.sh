#!/usr/bin/env bash
# 简桌面 · 一键配置（macOS / Linux）
# 在电脑上运行：自动安装三个 APK、授予权限、设默认桌面、开启无障碍守护。
#
#   bash tools/setup_tv.sh 电视IP           # 网络调试
#   bash tools/setup_tv.sh                  # USB 连接（已插线并授权）
#
# APK 放在当前目录或用 APK_DIR=路径 指定。需要电脑装有 adb，电视已开启「USB/网络调试」。
set -uo pipefail
cd "$(dirname "$0")/.."
APK_DIR="${APK_DIR:-.}"
IP="${1:-}"

L=com.jianzhuomian.launcher; Q=com.jianzhuomian.quiz; M=com.jianzhuomian.manager
GUARD="$L/$L.GuardAccessibilityService"

say() { printf '\n\033[1m%s\033[0m\n' "$*"; }
ok()  { printf '  \033[32m✓\033[0m %s\n' "$*"; }
warn(){ printf '  \033[33m!\033[0m %s\n' "$*"; }

command -v adb >/dev/null || { echo "没有找到 adb，请先安装 Android Platform Tools 并加入 PATH。"; exit 1; }

if [ -n "$IP" ]; then
  say "连接电视 $IP"
  adb connect "$IP:5555" || { echo "连接失败，请确认电视已开启网络调试、与电脑同一局域网。"; exit 1; }
  SERIAL="$IP:5555"
else
  SERIAL="$(adb devices | awk 'NR==2{print $1}')"
  [ -n "$SERIAL" ] || { echo "没有检测到设备，请用 USB 连接并在电视上允许调试，或传入电视 IP。"; exit 1; }
fi
A() { adb -s "$SERIAL" "$@"; }
A wait-for-device

# 找 APK：优先 <模块>-release.apk，其次目录里任意同名包的 apk
find_apk() {
  for f in "$APK_DIR/$1-release.apk" "$APK_DIR/$1.apk" "$APK_DIR/$1"*.apk; do
    [ -f "$f" ] && { echo "$f"; return; }
  done
}

say "安装应用"
for pair in "launcher:简桌面" "quiz:每日一练" "manager:电视管家"; do
  mod="${pair%%:*}"; name="${pair##*:}"
  apk="$(find_apk "$mod")"
  if [ -z "$apk" ]; then warn "没找到 $name 的 APK（跳过）"; continue; fi
  if A install -r -g "$apk" >/dev/null 2>&1 || A install -r "$apk" >/dev/null 2>&1; then
    ok "$name 已安装"
  else
    warn "$name 安装失败（可能需要在电视上允许未知来源）"
  fi
done

say "授予权限"
A shell appops set "$Q" SYSTEM_ALERT_WINDOW allow >/dev/null 2>&1 && ok "悬浮窗（看视频也能弹题）" || warn "悬浮窗授权未成功"

say "开启无障碍守护（防锁桌面、防后台清理）"
cur="$(A shell settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\r')"
case "$cur" in
  *"$L"*) ok "已开启" ;;
  null|""|*) new="$GUARD"; [ "$cur" != "null" ] && [ -n "$cur" ] && new="$cur:$GUARD"
     A shell settings put secure enabled_accessibility_services "$new" >/dev/null 2>&1
     A shell settings put secure accessibility_enabled 1 >/dev/null 2>&1
     ok "已开启" ;;
esac

say "设为默认桌面"
if A shell cmd package set-home-activity "$L/.HomeActivity" >/dev/null 2>&1; then
  ok "已设为默认桌面"
else
  warn "此机型不支持命令设置默认桌面；按主页键手动选「简桌面」，或依赖无障碍守护自动切回"
fi

say "完成"
echo "  还需手动一步：在电视「设置 → 应用 / 自启动管理」里，把 简桌面、每日一练、电视管家 加入自启动 / 后台白名单。"
echo "  具体位置见 电视管家 → 设备检测 → 加入后台/自启动白名单。"
