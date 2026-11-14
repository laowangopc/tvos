#!/usr/bin/env bash
# 简桌面服务端 · Docker 方式安装 / 升级（服务器上已有 Caddy 网关容器时使用，由 install.sh 自动选择）
#
# 和服务器上其他服务一样：服务跑在容器 jianzhuomian-tvos 里，接入网关所在的 Docker 网络，
# 不开放任何端口；网关 Caddy 按容器名转发，并自动申请 HTTPS 证书。
#
# 只动属于简桌面的东西：
#   · /opt/jianzhuomian 目录、jianzhuomian 用户、容器 jianzhuomian-tvos、定时备份
#   · 网关 Caddyfile 末尾一段带标记的配置（只增改这一段，前后内容原样不动）。改之前备份，
#     改完先校验再平滑重载；校验或重载失败就恢复原文件，其他站点不受影响
set -euo pipefail

BASE="${JZM_BASE:-/opt/jianzhuomian}"
DRY="${JZM_DRY_RUN:-0}"
APP="$BASE/app"
ENV_FILE="$BASE/.env"
USER_NAME=jianzhuomian
CNAME=jianzhuomian-tvos
LABEL=com.jianzhuomian.managed=1
IMAGE_TAG="jianzhuomian-tvos-runtime:$(sha256sum "$APP/deploy/runtime.Dockerfile" | cut -c1-12)"
CB="$APP/deploy/caddy_block.sh"

say() { echo "== $*"; }
die() { echo "✗ $*" >&2; exit 1; }
conf() { [ -f "$ENV_FILE" ] && sed -n "s/^$1=//p" "$ENV_FILE" | tail -1 | sed "s/^'\(.*\)'$/\1/; s/^\"\(.*\)\"$/\1/" || true; }
D() { if [ "$DRY" = 1 ]; then echo "[dry-run] docker $*" >&2; else docker "$@"; fi; }

[ "$DRY" = 1 ] || [ "$(id -u)" = 0 ] || die "请用 root 运行"

# ---------------------------------------------------------------- 找网关

GW="$(conf GATEWAY_CONTAINER)"
if [ -z "$GW" ]; then
  GW="$(docker ps --format '{{.Names}}\t{{.Image}}\t{{.Ports}}' 2>/dev/null | awk -F'\t' '$2 ~ /caddy/ && $3 ~ /:443->443/ {print $1; exit}')"
fi
[ -n "$GW" ] || die "没有找到占用 443 端口的 Caddy 网关容器"
CADDYFILE="$(docker inspect -f '{{range .Mounts}}{{if eq .Destination "/etc/caddy/Caddyfile"}}{{.Source}}{{end}}{{end}}' "$GW")"
[ -n "$CADDYFILE" ] && [ -f "$CADDYFILE" ] || die "网关 $GW 的 Caddyfile 不是从宿主机挂载的文件，无法安全修改"
# 网关的网络里选一个能出网的（internal 网络只用于后端互通）
NET="$(conf DOCKER_NETWORK)"
if [ -z "$NET" ]; then
  for n in $(docker inspect -f '{{range $k,$v := .NetworkSettings.Networks}}{{$k}} {{end}}' "$GW"); do
    [ "$(docker network inspect -f '{{.Internal}}' "$n")" = false ] && { NET="$n"; break; }
  done
fi
[ -n "$NET" ] || die "没有找到网关可用的 Docker 网络"
echo "网关：$GW  网络：$NET"
echo "Caddyfile：$CADDYFILE"

# ---------------------------------------------------------------- 用户、目录、配置

say "用户和目录"
id "$USER_NAME" >/dev/null 2>&1 || useradd --system --home-dir "$BASE" --shell /usr/sbin/nologin "$USER_NAME"
UID_GID="$(id -u "$USER_NAME"):$(id -g "$USER_NAME")"
mkdir -p "$BASE/data" "$BASE/secrets" "$BASE/dist"
chmod 755 "$BASE/dist"     # 发布的题库和升级包：公开内容，由发布工作流写入
chown -R "$USER_NAME:$USER_NAME" "$BASE/data" "$BASE/secrets"
chmod 700 "$BASE/data" "$BASE/secrets"
chown -R root:root "$APP"; chmod -R go-w,a+rX "$APP"

if [ ! -f "$ENV_FILE" ]; then
  # 第一次部署：工作流传了域名就自动生成最基本的配置；会员签发、汇付等以后用 configure.sh 补
  if [ -n "${JZM_DOMAIN:-}" ]; then
    [[ "$JZM_DOMAIN" =~ ^[A-Za-z0-9.-]+\.[A-Za-z]{2,}$ ]] || die "域名格式不对：$JZM_DOMAIN"
    umask 077
    cat > "$ENV_FILE" <<CONF
# 简桌面服务端配置。可以直接编辑，改完重新运行部署（或 bash $APP/deploy/install.sh）生效
DOMAIN=$JZM_DOMAIN
PUBLIC_URL=https://$JZM_DOMAIN
TRIAL_DAYS=7
ADMIN_TOKEN=$(python3 -c 'import secrets;print(secrets.token_urlsafe(24))')
#LICENSE_PRIVATE_KEY=$BASE/secrets/license-private.pem
CONF
    echo "✓ 已生成配置 $ENV_FILE（管理后台口令在里面：sudo grep ADMIN_TOKEN $ENV_FILE）"
  else
    echo
    echo "还没有配置。重新运行部署工作流并填上域名，或登录服务器运行一次："
    echo "  sudo bash $APP/deploy/configure.sh"
    exit 3
  fi
fi
chown root:"$USER_NAME" "$ENV_FILE"; chmod 640 "$ENV_FILE"
DOMAIN="$(conf DOMAIN)"
[ -n "$DOMAIN" ] || die "$ENV_FILE 里没有 DOMAIN"

# 域名不能和网关里已有的站点重名（我们自己那一段除外）
if bash "$CB" others "$CADDYFILE" | grep -qxF "$(echo "$DOMAIN" | tr 'A-Z' 'a-z')"; then
  die "网关里已经有站点在用 $DOMAIN。为了不影响它，已停止。请换一个子域名"
fi

# ---------------------------------------------------------------- 容器

say "运行环境镜像 $IMAGE_TAG"
docker image inspect "$IMAGE_TAG" >/dev/null 2>&1 || die "服务器上没有镜像 $IMAGE_TAG（部署工作流会先传上来；手动运行时请先跑一次工作流）"

say "容器 $CNAME"
if docker inspect "$CNAME" >/dev/null 2>&1; then
  [ "$(docker inspect -f '{{index .Config.Labels "com.jianzhuomian.managed"}}' "$CNAME")" = 1 ] \
    || die "已经有一个叫 $CNAME 的容器，但不是简桌面创建的。为了不影响它，已停止"
  D rm -f "$CNAME" >/dev/null
fi
D run -d --name "$CNAME" --label "$LABEL" \
  --restart unless-stopped \
  --network "$NET" \
  --user "$UID_GID" \
  --memory 300m --cpus 0.5 --pids-limit 100 \
  --read-only --tmpfs /tmp:size=16m \
  --cap-drop ALL --security-opt no-new-privileges \
  --log-opt max-size=10m --log-opt max-file=3 \
  -v "$APP:$APP:ro" \
  -v "$BASE/data:$BASE/data" \
  -v "$BASE/secrets:$BASE/secrets:ro" \
  -v "$ENV_FILE:$ENV_FILE:ro" \
  -v "$BASE/dist:$BASE/dist:ro" \
  -e TVOS_ENV_FILE="$ENV_FILE" -e HOST=0.0.0.0 -e PORT=8080 -e TVOS_DB="$BASE/data/tvos.db" -e TVOS_DIST="$BASE/dist" \
  -w "$APP" \
  "$IMAGE_TAG" python3 "$APP/app.py" >/dev/null

say "健康检查"
ok=0
for i in $(seq 1 20); do
  if docker exec "$CNAME" python3 -c "import urllib.request;urllib.request.urlopen('http://127.0.0.1:8080/healthz',timeout=2)" 2>/dev/null; then ok=1; break; fi
  sleep 1
done
if [ $ok != 1 ]; then
  echo "✗ 服务没有启动成功，最近的日志：" >&2
  docker logs --tail 30 "$CNAME" >&2 || true
  exit 1
fi
docker logs "$CNAME" 2>&1 | grep "tvos server on" | tail -1 || true
# 网关能不能按容器名找到我们
docker exec "$GW" wget -q -O /dev/null "http://$CNAME:8080/healthz" 2>/dev/null \
  || die "网关 $GW 访问不到 $CNAME（网络 $NET）"

# ---------------------------------------------------------------- 网关 Caddyfile：只管我们那一段

say "网关配置（$DOMAIN）"
NEW="$(mktemp)"; trap 'rm -f "$NEW" "$NEW.err"' EXIT
bash "$CB" render "$CADDYFILE" "$DOMAIN" "$CNAME:8080" > "$NEW"

if cmp -s "$NEW" "$CADDYFILE"; then
  echo "网关配置没有变化"
else
  # 先在网关容器里校验新配置（和正在用的放在同一个目录，相对路径的 import 也能正确解析）
  CHECK=/etc/caddy/.jzm-check.Caddyfile
  docker exec -i "$GW" sh -c "cat > $CHECK" < "$NEW" 2>/dev/null || {
    CHECK=/tmp/.jzm-check.Caddyfile              # 网关容器的 /etc/caddy 不可写时退而求其次
    docker exec -i "$GW" sh -c "cat > $CHECK" < "$NEW" || die "无法把新配置放进网关容器做校验，没有修改网关"
  }
  if ! docker exec "$GW" caddy validate --config "$CHECK" --adapter caddyfile >/dev/null 2>"$NEW.err"; then
    docker exec "$GW" rm -f "$CHECK" || true
    tail -5 "$NEW.err" >&2; rm -f "$NEW.err"
    die "新的网关配置校验没通过，没有修改网关，其他站点不受影响"
  fi
  docker exec "$GW" rm -f "$CHECK" || true
  rm -f "$NEW.err"
  # 网关有没有开管理接口：开了就平滑重载；关了（admin off）只能重启网关容器，要每次明确允许
  if docker exec "$GW" wget -q -O /dev/null http://127.0.0.1:2019/config/ 2>/dev/null; then
    MODE=reload
  elif [ "${JZM_ALLOW_GATEWAY_RESTART:-0}" = 1 ]; then
    MODE=restart
  else
    die "网关关闭了管理接口（admin off），新配置只能通过重启网关容器生效，这会让网关后面的所有网站中断几秒。
  没有修改网关。确认可以中断时，运行部署工作流并勾选「允许重启网关」"
  fi

  BACKUP="$CADDYFILE.bak-jianzhuomian-$(date +%Y%m%d%H%M%S)"
  cp -p "$CADDYFILE" "$BACKUP"
  # 用 cat > 覆盖内容而不是替换文件：网关是按文件挂载的，换了文件容器里看不到
  cat "$NEW" > "$CADDYFILE"

  if [ "$MODE" = reload ]; then
    if docker exec "$GW" caddy reload --config /etc/caddy/Caddyfile --adapter caddyfile >/dev/null 2>"$NEW.err"; then
      echo "✓ 网关已平滑重载（备份：$BACKUP）"
    else
      cat "$BACKUP" > "$CADDYFILE"
      tail -5 "$NEW.err" >&2
      die "网关重载失败，已恢复原配置（网关仍在使用原来的配置，其他站点不受影响）"
    fi
  else
    # 用来确认网关恢复服务的已有站点（取前 3 个真实域名）
    PROBES="$(bash "$CB" others "$BACKUP" | grep -E '^[a-z0-9.-]+\.[a-z]{2,}$' | head -3 | tr '\n' ' ')"
    gateway_up() {  # 网关容器在运行，而且已有站点能连上（任何 HTTP 状态码都算网关在工作）
      [ "$(docker inspect -f '{{.State.Running}} {{.State.Restarting}}' "$GW" 2>/dev/null)" = "true false" ] || return 1
      [ "${JZM_TEST_FAIL_AFTER_RESTART:-0}" = 1 ] && [ "${ROLLED_BACK:-0}" = 0 ] && return 1   # 仅测试用：模拟第一次重启后起不来
      [ -z "$PROBES" ] && return 0
      for d in $PROBES; do
        python3 - "$d" <<'PY' || return 1
import socket, ssl, sys
d = sys.argv[1]
ctx = ssl.create_default_context(); ctx.check_hostname = False; ctx.verify_mode = ssl.CERT_NONE
with socket.create_connection(("127.0.0.1", 443), timeout=5) as s, ctx.wrap_socket(s, server_hostname=d) as t:
    t.sendall(f"HEAD / HTTP/1.1\r\nHost: {d}\r\nConnection: close\r\n\r\n".encode())
    sys.exit(0 if t.recv(12).startswith(b"HTTP/") else 1)
PY
      done
    }
    wait_up() { for i in $(seq 1 30); do gateway_up && return 0; sleep 1; done; return 1; }
    echo "网关关闭了管理接口，按你的允许重启网关容器（已有站点会中断几秒）……"
    t0=$(date +%s)
    docker restart -t 10 "$GW" >/dev/null
    if wait_up; then
      echo "✓ 网关已重启，用时 $(( $(date +%s) - t0 )) 秒；已有站点恢复响应：${PROBES:-（无可检查的站点）}（备份：$BACKUP）"
    else
      echo "✗ 网关重启后没有恢复，正在换回原配置再重启……" >&2
      ROLLED_BACK=1
      cat "$BACKUP" > "$CADDYFILE"
      docker restart -t 10 "$GW" >/dev/null || true
      if wait_up; then
        die "已恢复原配置，网关和已有站点已恢复正常。新配置没有生效，请把这段日志发给开发者"
      else
        docker logs --tail 20 "$GW" >&2 || true
        die "已恢复原配置并重启，但网关仍未恢复响应，请立刻登录服务器检查：docker logs $GW"
      fi
    fi
  fi
  rm -f "$NEW.err"
  # 只保留最近 5 份我们产生的备份
  ls -1t "$CADDYFILE".bak-jianzhuomian-* 2>/dev/null | tail -n +6 | xargs -r rm -f
fi

# ---------------------------------------------------------------- 每日备份

CRON_DIR="${JZM_CRON_DIR:-/etc/cron.d}"
echo "37 3 * * * $USER_NAME /usr/bin/python3 $APP/deploy/backup.py $BASE/data/tvos.db" > "$CRON_DIR/jianzhuomian-backup"
chmod 644 "$CRON_DIR/jianzhuomian-backup"

[ "${JZM_EXTERNAL_CHECK:-1}" = 1 ] || { echo "✓ 部署完成（跳过外网检查）"; exit 0; }
say "从外网检查"
for i in $(seq 1 30); do
  if curl -fsS --max-time 5 "https://$DOMAIN/healthz" >/dev/null 2>&1; then
    echo "✓ 服务正常：https://$DOMAIN"
    exit 0
  fi
  sleep 2
done
echo "⚠ 服务已经在运行，但 https://$DOMAIN 暂时访问不到。"
echo "  网关第一次为新域名申请 HTTPS 证书可能要一两分钟；也请确认域名已解析到这台服务器、安全组放行了 80 和 443。"
echo "  可以过几分钟在浏览器打开 https://$DOMAIN/healthz 看看。"
