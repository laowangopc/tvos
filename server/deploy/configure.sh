#!/usr/bin/env bash
# 简桌面服务端 · 首次配置（交互式，登录服务器后运行一次）
#   bash /opt/jianzhuomian/app/deploy/configure.sh
#
# 会问你域名等信息，生成配置文件 /opt/jianzhuomian/.env（只保存在这台服务器上），
# 申请 HTTPS 证书，然后启动服务。想改配置时再运行一次，或直接编辑 .env 后运行 install.sh。
set -euo pipefail

BASE="${JZM_BASE:-/opt/jianzhuomian}"
DRY="${JZM_DRY_RUN:-0}"
APP="$BASE/app"
ENV_FILE="$BASE/.env"
SECRETS="$BASE/secrets"

[ "$DRY" = 1 ] || [ "$(id -u)" = 0 ] || { echo "请用 root 运行" >&2; exit 1; }
mkdir -p "$SECRETS"

old() { [ -f "$ENV_FILE" ] && sed -n "s/^$1=//p" "$ENV_FILE" | tail -1 | sed "s/^'\(.*\)'$/\1/" || true; }
ask() { # ask 变量名 提示 默认值
  local v
  read -r -p "$2${3:+ [$3]}: " v
  printf -v "$1" '%s' "${v:-$3}"
}

echo "== 简桌面服务端 · 配置"
echo "直接回车表示使用方括号里的值。"
echo

ask DOMAIN "域名（已备案、已解析到这台服务器，如 tv.example.com）" "$(old DOMAIN)"
DOMAIN="${DOMAIN#https://}"; DOMAIN="${DOMAIN%%/*}"
[[ "$DOMAIN" =~ ^[A-Za-z0-9.-]+\.[A-Za-z]{2,}$ ]] || { echo "域名格式不对：$DOMAIN" >&2; exit 1; }
ask EMAIL "邮箱（HTTPS 证书快到期时通知你，可留空）" "$(old CERT_EMAIL)"
ask TRIAL "新电视免费试用几天（0 = 不提供试用）" "$(old TRIAL_DAYS || true)"
APP_PORT="$(old APP_PORT)"; APP_PORT="${APP_PORT:-18640}"
WEB_SERVER="$(old WEB_SERVER)"; WEB_SERVER="${WEB_SERVER:-auto}"
TRIAL="${TRIAL:-7}"
[[ "$TRIAL" =~ ^[0-9]+$ ]] || { echo "试用天数要是数字" >&2; exit 1; }

ADMIN_TOKEN="$(old ADMIN_TOKEN)"
if [ -z "$ADMIN_TOKEN" ]; then
  ADMIN_TOKEN="$(python3 -c 'import secrets;print(secrets.token_urlsafe(24))')"
  NEW_TOKEN=1
fi

# ---- 会员签发私钥（试用、激活码、在线付款都需要；没有就只做手机远程管理）
LICENSE_LINE="#LICENSE_PRIVATE_KEY="
if [ -f "$SECRETS/license-private.pem" ]; then
  LICENSE_LINE="LICENSE_PRIVATE_KEY=$SECRETS/license-private.pem"
  echo "✓ 找到会员签发私钥"
else
  echo "· 没有找到会员签发私钥 $SECRETS/license-private.pem：试用、激活码、在线付款暂不开启"
fi

# ---- 汇付（可选）
HUIFU_BLOCK="# 汇付在线付款：未配置"
if [ -f "$SECRETS/huifu_private_key.txt" ] && [ -f "$SECRETS/huifu_public_key.txt" ]; then
  echo "✓ 找到汇付密钥文件"
  ask HF_SYS "汇付 系统号 sys_id" "$(old HUIFU_SYS_ID)"
  ask HF_PROD "汇付 产品号 product_id" "$(old HUIFU_PRODUCT_ID)"
  ask HF_HUIFU "汇付 收款商户号（和系统号相同就直接回车）" "$(old HUIFU_HUIFU_ID)"
  ask HF_PROJ "汇付 统一收银台项目号" "$(old HUIFU_PROJECT_ID)"
  ask PRICE_M "月卡价格（元）" "$(old PRICE_MONTH_YUAN)"
  ask PRICE_Y "年卡价格（元）" "$(old PRICE_YEAR_YUAN)"
  fen() { python3 -c "import sys;from decimal import Decimal as D;v=D(sys.argv[1]);assert v>0;print(int(v*100))" "$1" 2>/dev/null || { echo "价格格式不对：$1" >&2; exit 1; }; }
  FM="$(fen "$PRICE_M")"; FY="$(fen "$PRICE_Y")"
  if [ -z "$HF_SYS" ] || [ -z "$HF_PROD" ] || [ -z "$HF_PROJ" ]; then
    echo "汇付的系统号、产品号、项目号都要填；先跳过在线付款" >&2
  elif [ "$LICENSE_LINE" = "#LICENSE_PRIVATE_KEY=" ]; then
    echo "在线付款需要会员签发私钥，先跳过在线付款" >&2
  else
    HUIFU_BLOCK="HUIFU_SYS_ID=$HF_SYS
HUIFU_PRODUCT_ID=$HF_PROD
HUIFU_HUIFU_ID=$HF_HUIFU
HUIFU_PROJECT_ID=$HF_PROJ
HUIFU_PROJECT_TITLE=简桌面
HUIFU_PRIVATE_KEY=$SECRETS/huifu_private_key.txt
HUIFU_PUBLIC_KEY=$SECRETS/huifu_public_key.txt
PRICE_MONTH_YUAN=$PRICE_M
PRICE_YEAR_YUAN=$PRICE_Y
PLANS='[{\"id\":\"month\",\"name\":\"月卡\",\"days\":31,\"price\":$FM},{\"id\":\"year\",\"name\":\"年卡\",\"days\":365,\"price\":$FY}]'"
  fi
else
  echo "· 没有找到汇付密钥文件：在线付款暂不开启（之后放好文件再运行一次本脚本即可）"
fi

umask 077
cat > "$ENV_FILE.tmp" <<CONF
# 简桌面服务端配置。由 configure.sh 生成；可以直接编辑，改完运行 install.sh 生效
DOMAIN=$DOMAIN
PUBLIC_URL=https://$DOMAIN
CERT_EMAIL=$EMAIL
TRIAL_DAYS=$TRIAL
# 服务只监听本机这个端口，由 Nginx 转发；被占用时改成别的
APP_PORT=$APP_PORT
# auto：有系统 Nginx 就用它，有宝塔/1Panel 等就不碰；nginx：用系统 Nginx；none：不碰 Web 服务器，自己在面板里配反向代理
WEB_SERVER=$WEB_SERVER
ADMIN_TOKEN=$ADMIN_TOKEN
$LICENSE_LINE
$(printf '%b' "$HUIFU_BLOCK" | sed 's/\\"/"/g')
CONF
mv "$ENV_FILE.tmp" "$ENV_FILE"
echo "✓ 已写入 $ENV_FILE"

if [ "$DRY" = 1 ]; then exit 0; fi

# 先跑一遍安装：建好服务，Nginx 开好 80 端口（只加我们自己的站点），出问题会说明原因并停下
set +e
JZM_BASE="$BASE" bash "$APP/deploy/install.sh"
rc=$?
set -e
[ $rc -eq 0 ] || exit $rc

# 只有简桌面自己的 Nginx 站点在时才申请证书；用宝塔等面板的服务器，证书在面板里申请
OUR_SITE="$(ls /etc/nginx/sites-available/jianzhuomian.conf /etc/nginx/conf.d/jianzhuomian.conf 2>/dev/null | head -1 || true)"
if [ -n "$OUR_SITE" ] && [ ! -f "/etc/letsencrypt/live/$DOMAIN/fullchain.pem" ]; then
  echo "== 申请 HTTPS 证书（Let's Encrypt）"
  mail=(--register-unsafely-without-email); [ -n "$EMAIL" ] && mail=(-m "$EMAIL")
  # --webroot：只往我们自己的目录放验证文件，不改任何 Nginx 配置
  # --deploy-hook：只挂在这张证书上，续期后平滑重载 Nginx
  if ! certbot certonly --webroot -w "$BASE/acme" -d "$DOMAIN" --non-interactive --agree-tos "${mail[@]}" \
      --deploy-hook "systemctl reload nginx"; then
    echo
    echo "✗ 证书申请失败。常见原因："
    echo "  1. 域名还没解析到这台服务器的 IP（ping $DOMAIN 看一下）"
    echo "  2. 云服务器的安全组 / 防火墙没放行 80 和 443 端口"
    echo "  处理好后再运行一次本脚本。服务和其他网站都不受影响。"
    exit 1
  fi
  JZM_BASE="$BASE" bash "$APP/deploy/install.sh"
fi

echo
echo "================ 配置完成 ================"
echo "服务地址：https://$DOMAIN"
echo "管理后台：https://$DOMAIN/admin"
if [ "${NEW_TOKEN:-0}" = 1 ]; then
  echo "后台口令：$ADMIN_TOKEN"
  echo "（只显示这一次，请马上存到密码管理器里。忘了可以在 $ENV_FILE 里查看）"
fi
echo
echo "最后一步：把仓库 gradle.properties 里的 remoteServer 改成 https://$DOMAIN ，重新编译应用。"
