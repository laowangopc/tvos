#!/usr/bin/env bash
# 简桌面服务端 · 安装 / 升级（不交互，可以反复运行）
#
# 由 GitHub「部署服务器」工作流在服务器上调用；也可以登录服务器手动运行：
#   bash /opt/jianzhuomian/app/deploy/install.sh
#
# 原则：服务器上可能还跑着别的服务，这个脚本只动属于简桌面的东西——
#   · 自己的目录 /opt/jianzhuomian、自己的用户、自己的 systemd 服务、自己的一个 Nginx 站点文件、自己的定时备份
#   · 不删除、不修改任何已有的网站和配置；不重启别的服务（Nginx 只做平滑重载，不断开现有连接）
#   · 端口被占用、已有 Nginx 配置本身有问题、域名和已有网站冲突时，直接停下并说明原因，什么都不改
#   · 加上我们的站点后 Nginx 自检不通过，立刻撤回我们的改动
#   · 已经有 Nginx 就用现成的；服务器上是宝塔、1Panel、Apache、Docker 等其他 Web 服务时不碰它们，
#     只启动我们的服务，并告诉你在面板里怎么加反向代理
set -euo pipefail

BASE="${JZM_BASE:-/opt/jianzhuomian}"     # 测试时可以指到别的目录
DRY="${JZM_DRY_RUN:-0}"                    # 1 = 只生成配置文件，不装包、不动系统服务（测试用）
APP="$BASE/app"
ENV_FILE="$BASE/.env"
SVC=jianzhuomian
USER_NAME=jianzhuomian
NGINX_DIR="${JZM_NGINX_DIR:-/etc/nginx}"

run() { if [ "$DRY" = 1 ]; then echo "[dry-run] $*"; else "$@"; fi; }
say() { echo "== $*"; }
die() { echo "✗ $*" >&2; exit 1; }
conf() { [ -f "$ENV_FILE" ] && sed -n "s/^$1=//p" "$ENV_FILE" | tail -1 | sed "s/^'\(.*\)'$/\1/; s/^\"\(.*\)\"$/\1/" || true; }

if [ "$DRY" != 1 ]; then
  [ "$(id -u)" = 0 ] || die "请用 root 运行"
  . /etc/os-release
  case "$ID:${VERSION_ID%%.*}" in
    ubuntu:2[2-9]|ubuntu:[3-9]*|debian:1[1-9]) ;;
    *) die "需要 Ubuntu 22.04 / Debian 11 或更新的版本（当前：$PRETTY_NAME）" ;;
  esac
fi

# 运行方式：auto（默认）/ docker / systemd。
# 服务器上已有占用 443 的 Caddy 网关容器时，和其他服务一样用 Docker 跑、接到网关上（见 install-docker.sh）
RUNTIME="$(conf RUNTIME)"; RUNTIME="${RUNTIME:-auto}"
if [ "$RUNTIME" = auto ] && [ "$DRY" != 1 ] && command -v docker >/dev/null \
    && docker ps --format '{{.Image}}\t{{.Ports}}' 2>/dev/null | grep -qE 'caddy.*:443->443'; then
  RUNTIME=docker
fi
if [ "$RUNTIME" = docker ]; then
  echo "运行方式：Docker（接入已有的 Caddy 网关）"
  exec bash "$APP/deploy/install-docker.sh"
fi

PORT="$(conf APP_PORT)"; PORT="${PORT:-18640}"   # 选一个不常见的端口，减少和其他服务撞车
[[ "$PORT" =~ ^[0-9]+$ ]] || die "APP_PORT 应该是数字"

# ---------------------------------------------------------------- 看看服务器上已经有什么

listening() { # 端口 → 占用它的进程名（没有占用则为空）
  [ "$DRY" = 1 ] && return 0
  ss -ltnpH "sport = :$1" 2>/dev/null | grep -o 'users:(("[^"]*",pid=[0-9]*' | head -1 | sed 's/users:(("//; s/",pid=/ /'
}
our_pid() { systemctl show -p MainPID --value "$SVC" 2>/dev/null || echo 0; }

# Web 服务器：auto（默认，自动判断）/ nginx（用系统 Nginx）/ none（不碰 Web 服务器，自己在面板里配反向代理）
WEB="$(conf WEB_SERVER)"; WEB="${WEB:-auto}"
if [ "$WEB" = auto ]; then
  if [ "$DRY" = 1 ]; then
    WEB=nginx
  elif [ -x /usr/sbin/nginx ] && systemctl is-active --quiet nginx; then
    WEB=nginx                                    # 系统自带的 Nginx 正在运行：在它上面加一个站点
  elif [ -n "$(listening 80)$(listening 443)" ] || [ -d /www/server/panel ] || [ -d /opt/1panel ]; then
    # 80/443 被别的程序占着（宝塔、1Panel、Apache、Docker……）：不碰。
    # 尤其不能去启动一个闲置的系统 Nginx——开机时它可能抢先占住 80 端口，把别人的网站顶掉
    WEB=none
  else
    WEB=nginx                                    # 干净的服务器：装一个 Nginx
  fi
fi
echo "Web 服务器：$([ "$WEB" = nginx ] && echo "使用系统 Nginx" || echo "不改动（由面板或其他程序管理）")"

say "安装依赖（只补缺的，不升级已有的软件）"
if [ "$DRY" != 1 ]; then
  export DEBIAN_FRONTEND=noninteractive
  need=()
  command -v python3 >/dev/null || need+=(python3)
  python3 -c 'import cryptography' 2>/dev/null || need+=(python3-cryptography)
  if [ "$WEB" = nginx ]; then
    [ -x /usr/sbin/nginx ] || need+=(nginx)
    command -v certbot >/dev/null || need+=(certbot)
  fi
  command -v curl >/dev/null || need+=(curl)
  if [ ${#need[@]} -gt 0 ]; then
    echo "需要安装：${need[*]}"
    apt-get update -qq
    apt-get install -y -qq --no-upgrade "${need[@]}" >/dev/null
  fi
fi

say "检查端口 $PORT"
if [ "$DRY" != 1 ]; then
  who="$(listening "$PORT")"
  if [ -n "$who" ] && [ "${who##* }" != "$(our_pid)" ]; then
    die "端口 $PORT 已经被「${who% *}」占用。为了不影响它，已停止。请在 $ENV_FILE 里加一行 APP_PORT=其他端口（如 18641），再运行一次"
  fi
fi

say "用户和目录"
if [ "$DRY" != 1 ] && ! id "$USER_NAME" >/dev/null 2>&1; then
  useradd --system --home-dir "$BASE" --shell /usr/sbin/nologin "$USER_NAME"
fi
mkdir -p "$BASE/data" "$BASE/secrets" "$BASE/acme" "$BASE/dist"
if [ "$DRY" != 1 ]; then
  chmod 755 "$BASE" "$BASE/acme"                 # acme：证书验证文件，Nginx 要能读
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
Environment=TVOS_DIST=$BASE/dist
ExecStart=/usr/bin/python3 $APP/app.py
Restart=always
RestartSec=3
# 资源上限：不和服务器上的其他服务抢资源
MemoryMax=300M
CPUQuota=50%
TasksMax=100
# 加固：只能写自己的数据目录
NoNewPrivileges=true
ProtectSystem=strict
ProtectHome=true
PrivateTmp=true
ReadWritePaths=$BASE/data

[Install]
WantedBy=multi-user.target
UNIT

say "每日备份"
CRON_DIR="${JZM_CRON_DIR:-/etc/cron.d}"
mkdir -p "$CRON_DIR"
echo "37 3 * * * $USER_NAME /usr/bin/python3 $APP/deploy/backup.py $BASE/data/tvos.db" > "$CRON_DIR/$SVC-backup"
[ "$DRY" = 1 ] || chmod 644 "$CRON_DIR/$SVC-backup"

if [ ! -f "$ENV_FILE" ]; then
  echo
  echo "还没有配置。请登录服务器运行一次："
  echo "  bash $APP/deploy/configure.sh"
  echo "（它会问你域名等信息，然后启动服务。之后每次部署都不用再管。）"
  exit 3
fi

DOMAIN="$(conf DOMAIN)"
[ -n "$DOMAIN" ] || die "$ENV_FILE 里没有 DOMAIN"

# ---------------------------------------------------------------- Nginx：只加我们自己的一个站点文件

nginx_site() {
  local CERT="${JZM_CERT_ROOT:-/etc/letsencrypt/live}/$DOMAIN"
  local V6; if [ -n "${JZM_IPV6:-}" ]; then V6="$JZM_IPV6"; elif [ -f /proc/net/if_inet6 ]; then V6=1; else V6=0; fi
  l6() { [ "$V6" = 1 ] && echo "    listen [::]:$1;" || true; }
  echo "# 简桌面：由 $APP/deploy/install.sh 生成，重新部署会覆盖。只对 $DOMAIN 生效，不影响其他网站"
  cat <<NGINX
server {
    listen 80;
$(l6 80)
    server_name $DOMAIN;
    location /.well-known/acme-challenge/ { root $BASE/acme; }
NGINX
  if [ -f "$CERT/fullchain.pem" ]; then
    cat <<NGINX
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
    # 还没有证书：先只开 80 端口，供申请证书用
    echo "    location / { return 503; }"
    echo "}"
  fi
}

if [ "$WEB" = nginx ]; then
  say "Nginx 站点（$DOMAIN）"
  # 系统 Nginx 一般有 sites-enabled 和 conf.d 两种放法，看主配置里引用的是哪个
  if grep -qE '^[^#]*include[^;]*sites-enabled' "$NGINX_DIR/nginx.conf" 2>/dev/null || [ "$DRY" = 1 ]; then
    mkdir -p "$NGINX_DIR/sites-available" "$NGINX_DIR/sites-enabled"
    CONF="$NGINX_DIR/sites-available/$SVC.conf"; LINK="$NGINX_DIR/sites-enabled/$SVC.conf"
  else
    mkdir -p "$NGINX_DIR/conf.d"
    CONF="$NGINX_DIR/conf.d/$SVC.conf"; LINK=""
  fi
  if [ "$DRY" != 1 ]; then
    # 改之前：现有配置必须本身是好的，否则任何重载都会失败，不碰
    nginx -t >/dev/null 2>&1 || die "现有的 Nginx 配置自检不通过（运行 nginx -t 查看）。为了不影响其他网站，没有做任何修改"
    # 域名不能和已有网站重复
    if nginx -T 2>/dev/null | awk -v f="$CONF" -v d="$DOMAIN" '
        /^# configuration file /{cur=$4; sub(/:$/,"",cur)}
        $1=="server_name" && cur!=f { for (i=2;i<=NF;i++) { n=$i; sub(/;$/,"",n); if (tolower(n)==tolower(d)) found=1 } }
        END { exit found ? 0 : 1 }'; then
      die "已经有别的网站在用 $DOMAIN。为了不影响它，已停止。请换一个子域名"
    fi
  fi
  [ -f "$CONF" ] && cp "$CONF" "$CONF.jzm-prev"
  nginx_site > "$CONF"
  [ -n "$LINK" ] && ln -sf "$CONF" "$LINK"
  if [ "$DRY" != 1 ]; then
    if ! nginx -t >/dev/null 2>&1; then
      # 撤回我们的改动，恢复原样
      if [ -f "$CONF.jzm-prev" ]; then mv "$CONF.jzm-prev" "$CONF"; else rm -f "$CONF"; [ -n "$LINK" ] && rm -f "$LINK"; fi
      nginx -t 2>&1 | tail -3 >&2
      die "加上简桌面的站点后 Nginx 自检不通过，已撤回，其他网站不受影响"
    fi
    rm -f "$CONF.jzm-prev"
    if systemctl is-active --quiet nginx; then
      systemctl reload nginx                    # 平滑重载：不断开现有连接
    else
      systemctl enable --now nginx              # 只有原来没在运行（比如刚装上）才启动
    fi
  else
    rm -f "$CONF.jzm-prev"
  fi
fi

say "启动服务"
run systemctl daemon-reload
run systemctl enable "$SVC" >/dev/null 2>&1 || true
run systemctl restart "$SVC"

if [ "$DRY" != 1 ]; then
  say "健康检查"
  for i in $(seq 1 15); do
    if curl -fsS "http://127.0.0.1:$PORT/healthz" >/dev/null 2>&1; then
      journalctl -u "$SVC" -n 5 --no-pager -o cat | grep "tvos server on" | tail -1 || true
      if [ "$WEB" = none ]; then
        echo "✓ 服务已在本机 127.0.0.1:$PORT 启动"
        echo
        echo "这台服务器的网站由其他程序管理（宝塔 / 1Panel / Apache / Docker 等），为了不影响它们，我没有动。"
        echo "请在你的面板里为 $DOMAIN 新建一个网站，开启 HTTPS，并设置反向代理："
        echo "  目标地址：http://127.0.0.1:$PORT"
        echo "  建议关闭这个网站的访问日志（网址里带着家长的登录令牌）"
      elif [ -f "${JZM_CERT_ROOT:-/etc/letsencrypt/live}/$DOMAIN/fullchain.pem" ] \
          && curl -fsS --resolve "$DOMAIN:443:127.0.0.1" "https://$DOMAIN/healthz" >/dev/null 2>&1; then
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
