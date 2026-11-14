# 家长远程管理服务

一个文件的小后端（`app.py`，Python 标准库 + SQLite），负责在电视和家长手机之间传话：

- 电视（每日一练）每 15 秒同步一次：上报答题状态，取回家长的指令
- 家长扫电视上的二维码绑定，之后在手机网页上加时、让孩子现在答题、暂停、恢复

## 服务器上已有 Caddy 网关容器时（自动选择）

如果服务器的 80/443 端口由一个 Docker 里的 Caddy 网关占着、各个网站按容器名转发（比如 `store.example.com → weizhihub-store:3000`），部署会自动按同样的方式接入：

- 服务跑在容器 **`jianzhuomian-tvos`** 里，接入网关所在的 Docker 网络，**不开放任何端口**，外面只能经过网关访问；非 root 用户、只读文件系统、最多 300MB 内存和半个 CPU
- 在网关的 Caddyfile **末尾追加一段带标记的配置**（`# >>> jianzhuomian` 到 `# <<< jianzhuomian`），只增改这一段，前面的内容原样不动；网关自动为新域名申请 HTTPS 证书
- 改之前备份（`Caddyfile.bak-jianzhuomian-时间`，保留最近 5 份），先在网关里校验新配置，通过才写入并**平滑重载**；校验或重载失败就恢复原文件，其他站点不受影响
- 域名和网关里已有站点重名、已经有一个同名但不是我们创建的容器时，直接停止，什么都不改
- **网关关闭了管理接口（`admin off`）时**，新配置只能通过重启网关容器生效，网关后面的所有网站会中断几秒。这时默认什么都不改；运行部署工作流时勾选「**允许重启网关**」才会重启。重启后检查已有站点是否恢复响应，30 秒内没恢复就换回原配置再重启。平时升级只换代码、网关配置不变，不会重启网关
- 运行环境镜像（Python + 加密库）只在依赖变化时构建一次，平时升级只传代码。**优先在服务器上用国内镜像源构建**（基础镜像默认 `docker.m.daocloud.io`，pip 默认腾讯云镜像，可以在仓库 Variables 里用 `DOCKER_BASE_IMAGE`、`PIP_INDEX_URL` 改），几十秒就好；失败才在 GitHub 上构建后传过去（约 70MB，跨境很慢，实测超过 20 分钟）
- 第一次部署在工作流里填上域名即可，会自动生成基本配置（管理后台口令在服务器的 `/opt/jianzhuomian/.env` 里，`sudo grep ADMIN_TOKEN /opt/jianzhuomian/.env` 查看）。会员签发私钥、汇付等以后放好文件再运行 `sudo bash /opt/jianzhuomian/app/deploy/configure.sh`

**卸载**：删掉 Caddyfile 里两个标记之间的内容，运行 `docker exec <网关容器> caddy reload --config /etc/caddy/Caddyfile`，再 `docker rm -f jianzhuomian-tvos`。

想强制用下面的 systemd 方式，在 `/opt/jianzhuomian/.env` 里设 `RUNTIME=systemd`。

## 部署到国内服务器（推荐）

**不影响服务器上已有的服务**：部署只动属于简桌面的东西（`/opt/jianzhuomian` 目录、专用用户、一个 systemd 服务、一个 Nginx 站点文件、一个定时备份）。不删除、不修改已有的网站和配置，不重启别的服务（Nginx 只做平滑重载）。端口被占、域名和已有网站重名、现有 Nginx 配置本身有问题时，会停下来说明原因，什么都不改；加上我们的站点后 Nginx 自检不通过，会立刻撤回。服务限制最多用 300MB 内存、半个 CPU。

不用 Docker：国内服务器拉不到 Docker Hub 的镜像。这里只用 Ubuntu 自带软件源里的 Python、Nginx 和 certbot（国内云厂商都有本地镜像源），HTTPS 证书用 Let's Encrypt 免费申请、自动续期。

**你需要准备**
- 云服务器：1 核 1G 就够，系统选 **Ubuntu 22.04 或 24.04**
- 已备案的域名，加一条 A 记录解析到服务器 IP（比如 `tv.example.com`）
- 云服务器的安全组 / 防火墙放行 **22、80、443** 端口

**第 1 步：给 GitHub 一把专用的 SSH 钥匙**（在你自己的电脑上）
```bash
ssh-keygen -t ed25519 -f jzm_deploy -N "" -C "github-deploy"     # 生成 jzm_deploy 和 jzm_deploy.pub
ssh-copy-id -i jzm_deploy.pub root@服务器IP                        # 把公钥加到服务器（会要你输一次服务器密码）
```
然后在 GitHub 仓库 → Settings → Secrets and variables → Actions → New repository secret 添加：
- `SERVER_HOST`：服务器 IP
- `SERVER_SSH_KEY`：`jzm_deploy` 文件的全部内容（私钥，包括 BEGIN/END 两行）

添加完把电脑上的 `jzm_deploy` 删掉或妥善保管。**私钥只放在 GitHub Secrets 里，不要发给任何人，也不要发到聊天里。**

**平时不是用 root 登录的**（腾讯云、阿里云的 Ubuntu 默认用户是 `ubuntu`，root 默认不能直接登录）：再加一个 Secret `SERVER_USER`，填你平时登录用的用户名，比如 `ubuntu`。部署时会自动通过 `sudo` 执行，这个用户需要免密 sudo（云厂商默认的 `ubuntu` 用户就是）。此时第 1 步的 `ssh-copy-id` 也要换成 `ubuntu@服务器IP`。

连接失败时，Actions 日志会打印所用钥匙的指纹；在服务器上运行 `ssh-keygen -lf ~/.ssh/authorized_keys` 对比，看有没有同一个指纹。

可选但建议：在服务器上运行 `cat /etc/ssh/ssh_host_ed25519_key.pub`，把输出填到 Secret `SERVER_HOST_KEY`。这样 GitHub 只会连真正的你的服务器。

**第 2 步：先检查服务器环境（只读）**

GitHub → Actions →「部署服务器」→ Run workflow，选「**检查服务器环境（只读，不做任何改动）**」。它会列出系统、内存、已占用的端口、已有的 Web 服务器和网站域名、证书工具、Python、Docker、其他正在运行的服务。不输出任何密码、密钥或配置内容，也不在服务器上留文件。

结果在这次运行的 Summary 页面。**把结果发给开发者确认**，再进行下一步。

**第 3 步：部署**

再运行一次「部署服务器」，选「**部署或升级**」。第一次会上传代码、只补装缺少的依赖（不升级已有软件），然后提示还没配置。

脚本会自动判断怎么接入网站：
- 系统自带的 Nginx 正在运行：在它上面加一个只对你的域名生效的站点
- 服务器用宝塔、1Panel、Apache、Docker 等管理网站：**不碰它们**，只把服务启动在本机 `127.0.0.1:18640`，最后告诉你在面板里给域名加反向代理（证书也在面板里申请）
- 干净的服务器：装一个 Nginx

**第 4 步：登录服务器做一次配置**
```bash
# 先在你的电脑上把密钥文件传到服务器（没有的可以先不传，之后补上再运行一次 configure.sh）
scp license-private.pem root@服务器IP:/opt/jianzhuomian/secrets/          # 会员签发私钥（tools/license.py genkey 生成）
scp huifu_private_key.txt huifu_public_key.txt root@服务器IP:/opt/jianzhuomian/secrets/   # 汇付密钥（可直接粘贴控台里的 Base64 串）

# 登录服务器
ssh root@服务器IP
bash /opt/jianzhuomian/app/deploy/configure.sh
```
它会问：域名、邮箱（证书到期提醒，可空）、试用天数；找到汇付密钥时再问系统号、产品号、项目号和月卡/年卡价格。然后申请 HTTPS 证书、启动服务，最后显示**管理后台口令**（只显示一次，请马上存好）。

**第 5 步：让电视连上来**

把仓库 `gradle.properties` 的 `remoteServer` 改成 `https://你的域名`，重新编译应用。

**以后升级**：服务端代码有改动时，再运行一次「部署服务器」。它会上传新代码、重启、检查服务是否正常，**新版本起不来会自动回滚**到上一个版本。配置和数据都不会被覆盖。

**改配置**：再运行一次 `configure.sh`（回车保留原值），或直接编辑 `/opt/jianzhuomian/.env` 后运行 `bash /opt/jianzhuomian/app/deploy/install.sh`。端口冲突时在 `.env` 里改 `APP_PORT`；想强制不碰 Web 服务器，设 `WEB_SERVER=none`。

**服务器上的文件**
| 路径 | 内容 |
|---|---|
| `/opt/jianzhuomian/.env` | 配置（域名、后台口令、汇付参数、价格） |
| `/opt/jianzhuomian/secrets/` | 密钥文件 |
| `/opt/jianzhuomian/data/tvos.db` | 数据库（电视、绑定、订单、证书、激活码） |
| `/opt/jianzhuomian/data/backup/` | 每天 3:37 自动备份，保留 14 份 |

**常用命令**：`systemctl status jianzhuomian` 看状态，`journalctl -u jianzhuomian -f` 看日志，`systemctl restart jianzhuomian` 重启。

**关于备份**：自动备份和数据库在同一块硬盘上，只防误删和损坏，防不了硬盘故障，**请在云服务器控制台开启每天自动快照**。数据库丢了的后果：已经发到电视上的会员证书照常有效（证书在电视里），但订单记录、未使用的激活码、手机绑定会丢失，家长需要重新扫码绑定。

## 题库、适配档案、升级包的下载

服务器同时负责给电视提供这些文件（只读、公开内容）：

| 地址 | 内容 | 由谁发布 |
|---|---|---|
| `/dist/questions/index.json` 及同目录的题库文件 | 在线题库 | 「发布题库到服务器」工作流（题目变化合并到 main 时自动运行） |
| `/dist/device-profiles.json` | 各品牌电视的适配档案 | 同上 |
| `/dist/apk/update.json` 和三个 APK | 应用自动升级 | 「发布新版本」工作流 |
| `/l/<本机编号>` | 这台电视的会员证书 | 服务器自动签发 |

文件放在服务器的 `/opt/jianzhuomian/dist/`，每一部分整体替换，电视不会下载到一半新一半旧的内容。只提供 `.json` 和 `.apk`，不能访问目录以外的文件。

## 用 Docker 部署（境外服务器）

境外服务器能正常拉取 Docker 镜像时，也可以用 Docker：

```bash
cd server
cp .env.example .env      # 填域名；LICENSE_PUBLIC_KEY 填 gradle.properties 里的 licensePublicKey
docker compose up -d      # Caddy 会自动申请 HTTPS 证书
curl https://你的域名/healthz
```

注意：Docker 镜像没有实际构建测试过。

## 在线付款（汇付 · 统一收银台）

配置后，电视「家长会员」页会显示套餐；家长选好后电视显示付款二维码，用微信、支付宝或云闪付扫码，在汇付的收银台页面付款，几秒内自动开通，不需要人工操作。

**准备**（都在汇付斗拱控台）：
1. 确认已开通「统一收银台」产品，以及微信、支付宝的收款权限
2. 在统一收银台里创建一个项目，记下项目号
3. 在开发设置里拿到：系统号（huifu_id）、产品号（product_id）、你的 RSA 私钥、汇付的 RSA 公钥

**配置**：按 `.env.example` 里的说明填好 `HUIFU_*`、`LICENSE_PRIVATE_KEY` 和 `PLANS`，然后 `docker compose up -d`。启动日志里应显示「在线付款=开启」。

**流程**：电视下单 → 我们调汇付「H5/PC 预下单」拿到收银台链接 → 电视显示成二维码 → 家长扫码付款 → 汇付通知 `/api/pay/huifu/notify` → 验签、核对商户号和金额 → 签发证书（续费在原到期日上累加）→ 电视轮询拿到证书。通知丢失时，服务器会主动向汇付查单兜底。

**接口依据**（汇付开放平台文档，2026-10 版）：
- 预下单 `POST /v2/trade/hosting/payment/preorder`，查询 `POST /v2/trade/hosting/payment/queryorderinfo`
- 签名：对 `data` 按参数名排序后的 JSON 串做 SHA256WithRSA
- 异步通知：表单 POST，对 `resp_data` 原文验签，应答 `RECV_ORD_ID_<请求流水号>`
- 通知地址必须是 443 或 8000–9005 端口、不带参数（默认部署满足）

**上线前必须实测一笔**：代码按上面的文档实现，并用模拟的汇付（`fake_huifu.py`）测过签名、验签、金额核对、重复通知、伪造通知等情况，但没有连过真实的汇付。建议先加一个 1 分钱的测试套餐，真机付一笔，确认自动开通后再删掉。汇付有联调环境的话，可以把 `HUIFU_API_BASE` 指过去先测。

**本地演示**（不需要商户）：`python3 server/fake_huifu.py`，按提示用 curl 模拟付款。

**还没做**：退款（在汇付控台手动退，证书不会自动作废）、发票、对账报表。

## 试用、激活码和管理后台

- **免费试用**：`TRIAL_DAYS`（默认 7）。电视「家长会员」页会出现「免费试用」，每台电视一次，只给从没开通过的电视。恢复出厂设置后本机编号会变，可以再领一次，这点防不住
- **激活码**：在管理后台批量生成（12 位），家长在电视「家长会员 → 输入激活码」兑换，时间在原到期日上累加。适合淘宝、社群、送礼等先卖码的渠道。每台电视每小时最多试 10 次
- **管理后台**：配置 `ADMIN_TOKEN` 后访问 `https://你的域名/admin`。能看：电视总数、活跃、会员数、守护被关的数量、订单和收入；能做：按本机编号查电视、人工加会员天数（补偿、换电视时转移剩余时间）、生成激活码。口令连续错 20 次会锁 10 分钟

## 安全设计

- **电视身份**：本机编号 + 设备密钥（由系统设备标识算出，重装应用不变）。第一次同步时登记，之后密钥不对一律拒绝
- **家长身份**：绑定时生成的随机长链接（192 位），服务器只存哈希。转发链接 = 分享管理权；电视上可以一键解除所有绑定
- **绑定二维码**：10 分钟有效、只能用一次
- **会员**：电视同步时带上会员证书，服务器用公钥验证；查看状态免费，发指令需要证书里有 `remote` 权益
- **指令**：白名单 + 范围检查，电视端再检查一次；30 分钟没送达自动作废；每台电视每分钟最多 20 条
- **隐私**：只存答题状态（是否在答题、剩余时间、今日对错数），不存孩子在看什么；访问日志关闭（网址里有家长令牌）

## 接口

| 谁 | 接口 | 说明 |
|---|---|---|
| 电视 | `POST /api/tv/sync` | `{device, secret, status, acks, license?}` → `{poll, parents, commands}` |
| 电视 | `POST /api/tv/pair` | 申请绑定二维码 → `{code, url, expires_in}` |
| 电视 | `POST /api/tv/pair_status` | 二维码是否已被扫 |
| 电视 | `POST /api/tv/unbind_all` | 解除所有手机 |
| 电视 | `POST /api/tv/plans` | 是否支持在线付款、套餐列表 |
| 电视 | `POST /api/tv/order` | `{plan, license?}` → `{order, code_url, amount}`，`code_url` 是收银台链接 |
| 电视 | `POST /api/tv/order_status` | `{order}` → `{paid, license?}` |
| 电视 | `POST /api/tv/trial` | 领取免费试用 → `{license, days}` |
| 电视 | `POST /api/tv/redeem` | `{code}` 兑换激活码 → `{license, days}` |
| 汇付 | `POST /api/pay/huifu/notify` | 支付结果通知（验签） |
| 后台 | `GET /api/admin/summary`、`/orders`；`POST /api/admin/device`、`/grant`、`/codes` | 需要 `Authorization: Bearer <ADMIN_TOKEN>` |
| 手机 | `GET /b/<code>` | 扫码绑定，跳转到 `/p/<token>` |
| 手机 | `GET /api/p/<token>/status` | 电视状态和最近操作 |
| 手机 | `POST /api/p/<token>/cmd` | `{type, minutes?}`，type ∈ add_time / pause / pause_today / lock_now / resume |
| 手机 | `POST /api/p/<token>/leave` | 这部手机解除绑定 |

## 测试

`python3 -m unittest server/test_app.py server/test_pay.py`（在 Python 3.10 + cryptography 3.4.8，即 Ubuntu 22.04 自带的版本上也测过）；电视端和服务端的联调在 `quiz/src/test/.../RemoteSyncTest.kt`（会启动真实的 `app.py`）。

## 已知限制

- 单进程 + SQLite，适合几千台电视以内；再大需要换数据库和多进程
- 电视靠轮询，指令最多延迟 15 秒
- 会员签发私钥放在服务器上：服务器被攻破 = 可以伪造会员。请只开放 80/443 端口，及时更新系统
