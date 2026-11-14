#!/usr/bin/env bash
# 简桌面服务端 · 安装 / 升级（不交互，可以反复运行）
#
# 由 GitHub「部署服务器」工作流在服务器上调用；也可以登录服务器手动运行：
#   bash /opt/jianzhuomian/app/deploy/install.sh
#
# 做的事：装系统依赖 → 建运行用户和目录 → 配置 systemd 服务 →（配置过域名的话）配置 Nginx → 重启服务 → 健康检查
# 不用 Docker：国内服务器拉不到 Docker Hub 的镜像，这里只用 Ubuntu 软件源里的包。
set -euo pipefail

BASE="${JZM_BASE:-/opt/jianzhuomian}"     # 测试时可以指到别的目录
DRY="${JZM_DRY_RUN:-0}"                    # 1 = 只生成配置文件，不装包、不动系统服务（测试用）
APP="$BASE/app"
ENV_FILE="$BASE/.env"
SVC=jianzhuomian
USER_NAME=jianzhuomian
PORT=8080

run() { if [ "$DRY" = 1 ]; then echo "[dry-run] $*"; else "$@"; fi; }
say() { echo "== $*"; }

if [ "$DRY" != 1 ]; then
  [ "$(id -u)" = 0 ] || { echo "请用 root 运行" >&2; exit 1; }
  . /etc/os-release
  case "$ID:${VERSION_ID%%.*}" in
    ubuntu:2[2-9]|ubuntu:[3-9]*) ;;
    *) echo "需要 Ubuntu 22.04 或更新的版本（当前：$PRETTY_NAME）" >&2; exit 1 ;;
  esac
fi

say "安装系统依赖"
if [ "$DRY" != 1 ]; then
  export DEBIAN_FRONTEND=noninteractive
  need=()
  for p in python3 python3-cryptography nginx certbot python3-certbot-nginx curl; do
    dpkg -s "$p" >/dev/null 2>&1 || need+=("$p")
  done
  if [ ${#need[@]} -gt 0 ]; then
    apt-get update -qq
    apt-get install -y -qq "${need[@]}" >/dev/null
  fi
fi

say "用户和目录"
if [ "$DRY" != 1 ] && ! id "$USER_NAME" >/dev/null 2>&1; then
  useradd --system --home-dir "$BASE" --shell /usr/sbin/nologin "$USER_NAME"
fi
mkdir -p "$BASE/data" "$BASE/secrets"
if [ "$DRY" != 1 ]; then
  chown -R "$USER_NAME:$USER_NAME" "$BASE/data" "$BASE/secrets"
  chmod 700 "$BASE/data" "$BASE/secrets"
  [ -f "$ENV_FILE" ] && { chown root:"$USER_NAME" "$ENV_FILE"; chmod 640 "$ENV_FILE"; }
  chown -R root:root "$APP"; chmod -R go-w "$APP"
fi

say "systemd 服务"
UNIT_DIR="${JZM_UNIT_DIR:-/etc/systemd/system}"
mkdir -p "$UNIT_DIR"
cat > "$UNIT_DIR/$SVC.service" <<UNIT
[Unit]
Description=简桌面 家长服务
After=network-online.target
Wants=network-online.target

[Service]
User=$USER_NAME
Group=$USER_NAME
WorkingDirectory=$APP
Environment=TVOS_ENV_FILE=$ENV_FILE
Environment=HOST=127.0.0.1
Environment=PORT=$PORT
Environment=TVOS_DB=$BASE/data/tvos.db
ExecStart=/usr/bin/python3 $APP/app.py
Restart=always
RestartSec=3
# 加固：只能写自己的数据目录
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
PrivateTmp=true
ReadWritePaths=$BASE/data

[Install]
WantedBy=multi-user.target
UNIT

if [ ! -f "$ENV_FILE" ]; then
  echo
  echo "还没有配置。请登录服务器运行一次："
  echo "  bash $APP/deploy/configure.sh"
  echo "（它会问你域名等信息，申请 HTTPS 证书，然后启动服务。之后每次部署都不用再管。）"
  exit 3
fi

DOMAIN="$(sed -n 's/^DOMAIN=//p' "$ENV_FILE" | tr -d "'\"[:space:]")"
[ -n "$DOMAIN" ] || { echo "$ENV_FILE 里没有 DOMAIN" >&2; exit 1; }

say "Nginx（$DOMAIN）"
NGINX_DIR="${JZM_NGINX_DIR:-/etc/nginx}"
mkdir -p "$NGINX_DIR/sites-available" "$NGINX_DIR/sites-enabled"
CONF="$NGINX_DIR/sites-available/$SVC.conf"
# 不少国内云服务器关掉了 IPv6：这时监听 [::] 会让 Nginx 起不来，所以只在系统支持时才加
if [ -n "${JZM_IPV6:-}" ]; then V6="$JZM_IPV6"; elif [ -f /proc/net/if_inet6 ]; then V6=1; else V6=0; fi
l6() { [ "$V6" = 1 ] && echo "    listen [::]:$1;" || true; }
CERT="${JZM_CERT_ROOT:-/etc/letsencrypt/live}/$DOMAIN"
if [ -f "$CERT/fullchain.pem" ]; then
  cat > "$CONF" <<NGINX
# 由 install.sh 生成，重新部署会覆盖
server {
    listen 80;
$(l6 80)
    server_name $DOMAIN;
    location /.well-known/acme-challenge/ { root /var/www/html; }
    location / { return 301 https://\$host\$request_uri; }
}
server {
    # "ssl http2" 是老写法，Ubuntu 22.04（1.18）到 24.04（1.24）都认；新版 nginx 只会提示过时，照样能用
    listen 443 ssl http2;
$(l6 "443 ssl http2")
    server_name $DOMAIN;
    ssl_certificate     $CERT/fullchain.pem;
    ssl_certificate_key $CERT/privkey.pem;
    ssl_protocols TLSv1.2 TLSv1.3;
    # 网址里带着家长令牌：不记录访问日志
    access_log off;
    client_max_body_size 64k;
    location / {
        proxy_pass http://127.0.0.1:$PORT;
        proxy_set_header Host \$host;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto https;
        proxy_read_timeout 30s;
    }
}
NGINX
else
  # 还没有证书：先只开 80 端口，供 configure.sh 申请证书
  cat > "$CONF" <<NGINX
server {
    listen 80;
$(l6 80)
    server_name $DOMAIN;
    location /.well-known/acme-challenge/ { root /var/www/html; }
    location / { return 503; }
}
NGINX
fi
ln -sf "$CONF" "$NGINX_DIR/sites-enabled/$SVC.conf"
if [ "$DRY" != 1 ]; then
  mkdir -p /var/www/html
  # 系统自带的默认站点也监听 80，会抢走证书验证请求：关掉它（我们的站点只响应自己的域名）
  rm -f "$NGINX_DIR/sites-enabled/default"
  nginx -t
  systemctl enable --now nginx >/dev/null 2>&1 || true
  systemctl reload nginx
fi

say "每日备份"
CRON_DIR="${JZM_CRON_DIR:-/etc/cron.d}"
mkdir -p "$CRON_DIR"
echo "37 3 * * * $USER_NAME /usr/bin/python3 $APP/deploy/backup.py $BASE/data/tvos.db" > "$CRON_DIR/$SVC-backup"
[ "$DRY" = 1 ] || chmod 644 "$CRON_DIR/$SVC-backup"

say "启动服务"
run systemctl daemon-reload
run systemctl enable "$SVC" >/dev/null 2>&1 || true
run systemctl restart "$SVC"

if [ "$DRY" != 1 ]; then
  say "健康检查"
  for i in $(seq 1 15); do
    if curl -fsS "http://127.0.0.1:$PORT/healthz" >/dev/null 2>&1; then
      journalctl -u "$SVC" -n 5 --no-pager -o cat | grep "tvos server on" | tail -1 || true
      if [ -f "$CERT/fullchain.pem" ] && curl -fsS --resolve "$DOMAIN:443:127.0.0.1" "https://$DOMAIN/healthz" >/dev/null 2>&1; then
        echo "✓ 服务正常：https://$DOMAIN"
      else
        echo "✓ 服务已启动；HTTPS 还没就绪，请运行 configure.sh 申请证书"
      fi
      exit 0
    fi
    sleep 1
  done
  echo "✗ 服务没有启动成功，最近的日志：" >&2
  journalctl -u "$SVC" -n 30 --no-pager -o cat >&2
  exit 1
fi
