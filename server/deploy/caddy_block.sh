#!/usr/bin/env bash
# 管理网关 Caddyfile 里属于简桌面的那一段（install-docker.sh 和测试共用）。只读文件、写标准输出，不改文件。
#
#   caddy_block.sh render <Caddyfile> <域名> <上游>   输出：原文件内容（去掉旧的简桌面段）+ 新的简桌面段
#   caddy_block.sh others <Caddyfile>                 输出：除简桌面段以外所有站点的地址，一行一个（小写）
set -euo pipefail

MARK_BEGIN="# >>> jianzhuomian（简桌面）：由 /opt/jianzhuomian/app/deploy/install-docker.sh 管理，请勿手动修改这一段"
MARK_END="# <<< jianzhuomian"

strip_ours() { awk -v b="$MARK_BEGIN" -v e="$MARK_END" '$0==b{skip=1} !skip{print} $0==e{skip=0}' "$1"; }

case "${1:-}" in
  render)
    f="$2"; domain="$3"; upstream="$4"
    # 去掉旧的一段，再去掉末尾多余的空行
    strip_ours "$f" | sed -e :a -e '/^\n*$/{$d;N;ba' -e '}'
    printf '\n%s\n%s {\n\trequest_body {\n\t\tmax_size 64KB\n\t}\n\treverse_proxy %s\n}\n%s\n' \
      "$MARK_BEGIN" "$domain" "$upstream" "$MARK_END"
    ;;
  others)
    # 顶层站点块的地址行：不以空白、{、( 开头，以 { 结尾；地址之间用逗号或空格分隔
    strip_ours "$2" | sed 's/#.*//' | grep -E '^[^[:space:]{(].*\{[[:space:]]*$' \
      | sed 's/{[[:space:]]*$//' | tr ',' ' ' | tr -s ' \t' '\n' | sed '/^$/d' \
      | sed -E 's#^https?://##; s#:[0-9]+$##' | tr 'A-Z' 'a-z' || true
    ;;
  *) echo "用法：$0 render <Caddyfile> <域名> <上游> | others <Caddyfile>" >&2; exit 2 ;;
esac
