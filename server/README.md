# 家长远程管理服务

一个文件的小后端（`app.py`，Python 标准库 + SQLite），负责在电视和家长手机之间传话：

- 电视（每日一练）每 15 秒同步一次：上报答题状态，取回家长的指令
- 家长扫电视上的二维码绑定，之后在手机网页上加时、让孩子现在答题、暂停、恢复

## 部署

需要：一台云服务器（1 核 1G 足够）、一个域名。**国内服务器的域名必须先完成 ICP 备案**，否则打不开；用香港等境外服务器不需要备案，但微信里打开可能较慢或有风险提示。

```bash
cd server
cp .env.example .env      # 填域名；LICENSE_PUBLIC_KEY 填 gradle.properties 里的 licensePublicKey
docker compose up -d      # Caddy 会自动申请 HTTPS 证书
curl https://你的域名/healthz
```

然后把地址填进仓库的 `gradle.properties`：`remoteServer=https://你的域名`，重新编译应用。

备份：数据库只有一个文件，`docker compose cp app:/data/tvos.db ./backup.db`。丢了也不要紧——家长重新扫码绑定即可，会员资格在证书里，不在这个库里。

不用 Docker 也可以：`PORT=8080 PUBLIC_URL=https://你的域名 python3 app.py`，前面放任意支持 HTTPS 的反向代理。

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

`python3 -m unittest server/test_app.py server/test_pay.py`；电视端和服务端的联调在 `quiz/src/test/.../RemoteSyncTest.kt`（会启动真实的 `app.py`）。

## 已知限制

- 单进程 + SQLite，适合几千台电视以内；再大需要换数据库和多进程
- 电视靠轮询，指令最多延迟 15 秒
- 会员签发私钥放在服务器上：服务器被攻破 = 可以伪造会员。请只开放 80/443 端口，及时更新系统
