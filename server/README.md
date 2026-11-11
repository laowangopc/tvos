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
| 手机 | `GET /b/<code>` | 扫码绑定，跳转到 `/p/<token>` |
| 手机 | `GET /api/p/<token>/status` | 电视状态和最近操作 |
| 手机 | `POST /api/p/<token>/cmd` | `{type, minutes?}`，type ∈ add_time / pause / pause_today / lock_now / resume |
| 手机 | `POST /api/p/<token>/leave` | 这部手机解除绑定 |

## 测试

`python3 -m unittest server/test_app.py`；电视端和服务端的联调在 `quiz/src/test/.../RemoteSyncTest.kt`（会启动真实的 `app.py`）。

## 已知限制

- 单进程 + SQLite，适合几千台电视以内；再大需要换数据库和多进程
- 电视靠轮询，指令最多延迟 15 秒
- 还没有自动收款：会员仍需人工签发证书
