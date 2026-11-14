#!/usr/bin/env bash
# 生成正式签名密钥（一辈子只做一次）。在你自己的电脑上运行，不要在别人的电脑或云端运行。
#
#   bash tools/make_release_key.sh            # 生成到 ~/tvos-release.jks
#
# 生成后：
#   1) 把 ~/tvos-release.jks 和密码备份到至少两个安全的地方（网盘加密压缩包 + U 盘）。
#      丢了它，已经装了应用的用户就再也收不到升级（只能卸载重装，家长设置全部丢失）。
#   2) 按脚本最后的提示，把两项内容填到 GitHub 仓库 → Settings → Secrets and variables → Actions。
#   3) 绝对不要把 .jks 文件或密码提交到仓库、发到聊天里。
set -euo pipefail
OUT="${1:-$HOME/tvos-release.jks}"
if [ -e "$OUT" ]; then
  echo "已经存在 $OUT ，为防止覆盖已停止。真的要重新生成请先手动移走它。" >&2
  exit 1
fi
command -v keytool >/dev/null || { echo "找不到 keytool：请先安装 JDK 17（例如 Temurin）" >&2; exit 1; }
PASS="$( (LC_ALL=C tr -dc 'A-Za-z0-9' </dev/urandom || true) | head -c 24)"
keytool -genkeypair -v -keystore "$OUT" -storetype PKCS12 -alias tvos -keyalg RSA -keysize 4096 \
  -validity 36500 -storepass "$PASS" -keypass "$PASS" -dname "CN=tvos" >/dev/null 2>&1
chmod 600 "$OUT"
B64="$OUT.base64.txt"
base64 <"$OUT" | tr -d '\n' >"$B64"
chmod 600 "$B64"
cat <<MSG

✓ 已生成正式签名：$OUT

请在 GitHub 仓库 → Settings → Secrets and variables → Actions → New repository secret 添加：
  名称 TVOS_KEYSTORE_BASE64     值：$B64 文件里的全部内容（复制完请删除这个 txt）
  名称 TVOS_KEYSTORE_PASSWORD   值：$PASS

本机编译正式包（可选）：在 ~/.gradle/gradle.properties 里加两行
  TVOS_KEYSTORE_FILE=$OUT
  TVOS_KEYSTORE_PASSWORD=$PASS

⚠ 现在就把 $OUT 和上面的密码备份到两个安全的地方。
MSG
