#!/usr/bin/env bash
# 简桌面服务端 · 服务器环境检查（只读）
#
# 只查看、不修改：不装软件、不写文件、不重启任何服务。
# 也不输出密码、密钥、配置文件内容（只输出网站的域名和端口，用来避免和已有网站冲突）。
#
# 运行：GitHub → Actions →「部署服务器」→ 选「检查服务器环境」；或在服务器上 bash survey.sh
set -u
export LC_ALL=C

has() { command -v "$1" >/dev/null 2>&1; }
sec() { echo; echo "===== $* ====="; }
t() { timeout 10 "$@" 2>&1; }

sec "系统"
. /etc/os-release 2>/dev/null && echo "系统: $PRETTY_NAME"
echo "内核: $(uname -r)  架构: $(uname -m)"
echo "CPU: $(nproc) 核"
free -m 2>/dev/null | awk 'NR==2{print "内存: 共 "$2"MB，可用 "$7"MB"}'
df -h / 2>/dev/null | awk 'NR==2{print "硬盘 /: 共 "$2"，剩余 "$4}'
echo "当前用户: $(id -un)"
[ -f /proc/net/if_inet6 ] && echo "IPv6: 开启" || echo "IPv6: 关闭"

sec "正在监听的端口"
if has ss; then
  t ss -ltnpH | awk '{split($4,a,":"); port=a[length(a)]; proc=$6; gsub(/users:\(\("/,"",proc); gsub(/".*/,"",proc); print port"\t"proc}' | sort -n -u | awk -F'\t' '{printf "  %-6s %s\n", $1, $2}'
else
  echo "（没有 ss 命令）"
fi

sec "Web 服务器"
for b in nginx openresty apache2 httpd caddy traefik; do
  p="$(command -v $b 2>/dev/null)"
  [ -n "$p" ] && echo "$b: $p  $($b -v 2>&1 | head -1)"
done
for p in /www/server/nginx/sbin/nginx /usr/local/nginx/sbin/nginx /usr/local/openresty/nginx/sbin/nginx /opt/1panel; do
  [ -e "$p" ] && echo "发现: $p"
done
[ -d /www/server/panel ] && echo "发现宝塔面板（/www/server/panel）"
[ -d /opt/1panel ] && echo "发现 1Panel（/opt/1panel）"
if has systemctl; then
  for s in nginx apache2 httpd caddy openresty bt; do
    st="$(systemctl is-active "$s" 2>/dev/null)"
    [ "$st" = active ] && echo "服务 $s: 运行中（开机自启: $(systemctl is-enabled "$s" 2>/dev/null)）"
  done
fi
ps -eo comm,args 2>/dev/null | awk '$1 ~ /^(nginx|openresty)$/ && /master process/ {print "nginx 主进程: "$0}' | head -3

sec "Nginx 已有站点（只列域名和端口）"
for NG in nginx /www/server/nginx/sbin/nginx /usr/local/nginx/sbin/nginx /usr/local/openresty/nginx/sbin/nginx; do
  if has "$NG" || [ -x "$NG" ]; then
    echo "[$NG]"
    if t "$NG" -t >/dev/null 2>&1; then echo "  配置自检: 通过"; else echo "  配置自检: 不通过（或权限不足）"; fi
    out="$(t "$NG" -T 2>/dev/null | awk '
      /^# configuration file / {f=$4; sub(/:$/,"",f)}
      $1=="server_name" {gsub(/;/,""); $1=""; print "  server_name" $0 "    ← " f}
      $1=="listen" {gsub(/;/,""); $1=""; print "  listen" $0}
    ' | awk '!seen[$0]++' | head -80)"
    if [ -n "$out" ]; then
      echo "$out"
    else
      # 自检不通过时 nginx -T 什么都不输出：直接从配置文件里找
      echo "  （从配置文件读取）"
      for d in /etc/nginx /www/server/nginx/conf /www/server/panel/vhost/nginx /usr/local/nginx/conf /usr/local/openresty/nginx/conf; do
        [ -d "$d" ] && grep -rHE '^[[:space:]]*(server_name|listen)[[:space:]]' "$d" 2>/dev/null \
          | grep -v '/snippets/' | sed -E 's/^([^:]+):[[:space:]]*/  \1: /; s/;.*//' | head -60
      done
    fi
  fi
done

sec "HTTPS 证书工具"
has certbot && { echo "certbot: $(certbot --version 2>&1)"; t certbot certificates 2>/dev/null | awk '/Certificate Name|Domains|Expiry/' | head -30; }
[ -d "$HOME/.acme.sh" ] && echo "发现 acme.sh（$HOME/.acme.sh）"
[ -d /etc/letsencrypt/live ] && echo "已有证书目录: $(ls /etc/letsencrypt/live 2>/dev/null | grep -v README | tr '\n' ' ')"

sec "Python"
for py in python3 /usr/bin/python3; do
  if has "$py"; then
    echo "$py: $($py --version 2>&1)"
    $py -c "import cryptography;print('cryptography', cryptography.__version__)" 2>/dev/null || echo "cryptography: 没有安装"
    $py -c "import sqlite3;print('sqlite', sqlite3.sqlite_version)" 2>/dev/null
    break
  fi
done

sec "Docker"
if has docker; then
  echo "$(docker --version 2>&1)"
  t docker ps --format '  {{.Names}}  {{.Image}}  {{.Ports}}' 2>/dev/null | head -30
else
  echo "（没有 Docker）"
fi

sec "监听地址（只看谁对外开放、谁只在本机）"
has ss && t ss -ltnH | awk '{print $4}' | sort -u | awk '
  { a=$0; p=a; sub(/.*:/,"",p); h=a; sub(/:[0-9]+$/,"",h)
    if (h ~ /^(127\.|\[::1\])/) l="仅本机"; else if (h ~ /^(0\.0\.0\.0|\*|\[::\])$/) l="所有网卡"; else l=h
    printf "  %-6s %s\n", p, l }' | sort -n -u | head -60

sec "Docker 里占用 80/443 的网关"
if has docker; then
  for c in $(docker ps --format '{{.Names}}' 2>/dev/null); do
    ports="$(docker port "$c" 2>/dev/null | grep -E ':(80|443)$' | head -1)"
    [ -z "$ports" ] && continue
    echo "[$c] 镜像 $(docker inspect -f '{{.Config.Image}}' "$c" 2>/dev/null)"
    echo "  网络: $(docker inspect -f '{{range $k,$v := .NetworkSettings.Networks}}{{$k}}(网关 {{$v.Gateway}}) {{end}}' "$c" 2>/dev/null)"
    echo "  extra_hosts: $(docker inspect -f '{{.HostConfig.ExtraHosts}}' "$c" 2>/dev/null)"
    echo "  compose 项目: $(docker inspect -f '{{index .Config.Labels "com.docker.compose.project"}}  目录: {{index .Config.Labels "com.docker.compose.project.working_dir"}}' "$c" 2>/dev/null)"
    echo "  挂载:"
    docker inspect -f '{{range .Mounts}}    {{.Source}} -> {{.Destination}}{{"\n"}}{{end}}' "$c" 2>/dev/null | grep -v '^\s*$' | head -12
    # Caddy 配置：只列站点地址、反向代理目标和 import，不输出其他内容（避免泄露密码哈希、令牌等）
    for f in /etc/caddy/Caddyfile /config/Caddyfile /srv/Caddyfile; do
      if docker exec "$c" test -f "$f" 2>/dev/null; then
        echo "  Caddy 配置 $f（只列站点和转发目标）:"
        docker exec "$c" cat "$f" 2>/dev/null | sed 's/#.*//' | awk '
          /^[^ \t].*\{[ \t]*$/ { line=$0; sub(/[ \t]*\{[ \t]*$/,"",line); print "    站点: " line; next }
          $1=="reverse_proxy" { $1=""; print "      → 转发到:" $0; next }
          $1=="import" { print "      import " $2 }' | head -60
        echo "  全局设置（只列设置名和 admin 那一行）:"
        docker exec "$c" cat "$f" 2>/dev/null | sed 's/#.*//' | awk '
          NR==1 && !/^[[:space:]]*\{[[:space:]]*$/ && !/^[[:space:]]*$/ { exit }
          /^\{[[:space:]]*$/ { g=1; next }
          g && /^\}/ { exit }
          g && NF { if ($1=="admin") print "    " $0; else print "    " $1 }' | head -20
        echo "  管理接口: $(docker exec "$c" sh -c 'wget -q -O /dev/null http://127.0.0.1:2019/config/ 2>&1 && echo 127.0.0.1:2019 可用 || echo 127.0.0.1:2019 不可用')"
        echo "  容器启动命令: $(docker inspect -f '{{json .Config.Cmd}} {{json .Config.Entrypoint}}' "$c")"
        echo "  环境变量名: $(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$c" | cut -d= -f1 | tr '\n' ' ')"
        echo "  重启策略: $(docker inspect -f '{{.HostConfig.RestartPolicy.Name}}' "$c")"
        break
      fi
    done
  done
fi
for pid in $(pgrep -x caddy 2>/dev/null | head -3); do
  echo "宿主机上的 caddy 进程 $pid: $(tr '\0' ' ' < /proc/$pid/cmdline 2>/dev/null | cut -c1-160)  所属容器: $(cat /proc/$pid/cgroup 2>/dev/null | grep -o 'docker-[0-9a-f]\{12\}' | head -1)"
done

sec "其他正在运行的服务"
has systemctl && systemctl list-units --type=service --state=running --no-legend --plain 2>/dev/null \
  | awk '{print $1}' | grep -Ev '^(systemd-|dbus|cron|ssh|sshd|rsyslog|getty|serial-getty|polkit|udisks|unattended|snapd|networkd|multipathd|chrony|ntp|irqbalance|accounts-daemon|qemu-guest|cloud-|aliyun|AliYun|tat_agent|YDService|YDLive|barad|stargate|hostguard|uniagent)' | head -40

sec "防火墙"
has ufw && echo "ufw: $(ufw status 2>/dev/null | head -1)"
has firewall-cmd && echo "firewalld: $(firewall-cmd --state 2>&1)"

sec "简桌面"
[ -d /opt/jianzhuomian ] && echo "已有 /opt/jianzhuomian：$(ls /opt/jianzhuomian | tr '\n' ' ')" || echo "还没有安装"
id jianzhuomian >/dev/null 2>&1 && echo "已有用户 jianzhuomian"

echo
echo "检查完成，没有做任何修改。"
