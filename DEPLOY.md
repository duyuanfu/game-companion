# PP电竞鼠 Web + 后端 部署文档

> 适用场景：Ubuntu / Debian 云服务器（2C2G 或更高），Docker Compose 部署 `mysql + redis + server + web`。
> 仓库根目录执行，域名统一为 `ppslxc.cn`，`<服务器IP>` 请替换为实际值。

**HTTPS 两种部署模式，二选一：**

| 模式 | 说明 | 证书位置 | 启动命令 |
| :--- | :--- | :--- | :--- |
| **A. 容器内终止 TLS** | `web` 容器直接占用 80/443，适合单服务 | `docker/ssl/` | `docker-compose.yml + lowmem + https.yml` |
| **B. 宿主机 Nginx 网关（推荐）** | 宿主机 Nginx 占 80/443，`web` 只监听 `127.0.0.1:8080`，便于后续加服务 | `/opt/certs/ppslxc.cn/` | `docker-compose.yml + lowmem` |

下文第 3.1 节对应模式 A，第 3.2 节对应模式 B。**选定一种后，后文所有 `$DC` 命令都使用对应模式的 DC 定义，不要混用。**

---

## 一、部署前还需要处理的问题

### 1.1 已在本次代码中修复（拉取最新代码即可）

| 问题 | 影响 | 修复 |
| :--- | :--- | :--- |
| `AdminBootstrapRunner` 只要库里有任意管理员就跳过初始化 | 配置的 `BOOTSTRAP_ADMIN_PHONE` 没生效，登录提示密码错误；该手机号还能被注册成普通用户 | 改为按目标手机号幂等处理：已是管理员则跳过；存在普通账号则提升并重置密码；不存在则创建管理员 |
| 退款请求把 `notify_url` 指向 `/api/pay/notify` | 微信退款通知被支付回调接口按支付单解析，日志报错 | 新增 `POST /api/pay/refund-notify` 验签解密并记录退款结果；新增 `WX_PAY_REFUND_NOTIFY_URL`，留空则退款不上送回调地址 |
| `/api/chat/stream?token=...` 的 token 被 Nginx 写进访问日志 | 登录凭证泄露到日志文件 | 两个 Nginx 配置的 SSE location 增加 `access_log off` |
| 容器日志无上限 | 2C2G 小硬盘服务器日志可能写满磁盘 | Compose 四个服务统一加 `json-file` 日志轮转（10MB × 3） |

### 1.2 部署时必须人工确认的配置项

| 检查项 | 说明 |
| :--- | :--- |
| **数据库升级** | 存量库必须先执行 `server/src/main/resources/db/migration_web_launch.sql`（新增 `chat_room`、`chat_read_state`、`message_type`、唯一索引等），否则新后端启动后聊天/下单报错。全新库由 `init_schema.sql` 自动建表，无需迁移 |
| **数据库热配置会覆盖环境变量** | 管理员后台「热配置」写入 `sys_config` 的值优先级高于 `.env`。若旧库里存过 `platform.payment-mode=mock`，即使 `.env` 写 `wechat` 也不会真实扣款。上线前执行 `SELECT config_key, config_value FROM sys_config;` 确认，或清掉支付相关行：`DELETE FROM sys_config WHERE config_key IN ('platform.payment-mode','wx.pay.appid','wx.pay.mchid','wx.pay.apiv3key','wx.pay.key-content');` |
| **管理员账号** | 见第五节。创建成功后务必删除 `.env` 中的 `BOOTSTRAP_ADMIN_*` 并重启后端 |
| **域名三处一致** | 当前域名为 `https://ppslxc.cn`。`.env` 中 `WEB_BASE_URL`、`CORS_ALLOWED_ORIGINS`、`WX_PAY_NOTIFY_URL`、`WX_PAY_WEB_APP_URL`、`WX_PAY_REFUND_NOTIFY_URL` 以及证书域名必须一致（含协议）。若同时使用 `www.ppslxc.cn`，需在证书中包含该域名并统一 301 跳转到 `https://ppslxc.cn`，同时把它加入 `CORS_ALLOWED_ORIGINS` |
| **微信支付参数** | `WX_PAY_APP_ID` 必须是已开通 H5 支付的服务号/网站应用 AppID；商户平台需配置 H5 支付域名（= `WX_PAY_WEB_APP_URL`）；回调地址必须公网 HTTPS 可达；商户证书放到 `docker/certs/` 且属主 `10001:10001`、权限 `600` |
| **提现打款** | Web 端手机号注册用户没有微信 OpenID，审核提现时通道选「人工打款」；若要用「商家转账」，需配置 `WX_PAY_TRANSFER_SCENE_ID` 且用户有真实 OpenID |
| **HTTPS 证书** | 按所选模式放置：模式 A 放 `docker/ssl/`，模式 B 放 `/opt/certs/ppslxc.cn/`；`fullchain.pem` 必须包含中间证书；`privkey.pem` 权限 `600`；安全组/防火墙放行 80、443（Ubuntu 若启用 ufw 需 `sudo ufw allow 'Nginx Full'`） |
| **2C2G 内存** | 必须加 2G swap，先 `build` 再 `up -d`（不要 `up -d --build`），并使用 `docker-compose.lowmem.yml` |
| **宿主机 80/443 占用** | 若已有/计划用宿主机 Nginx，按 **3.2 统一入口网关** 部署：`.env` 设 `WEB_BIND_IP=127.0.0.1`、`WEB_HTTP_PORT=8080`，不要叠加 `docker-compose.https.yml` |

### 1.3 已知限制（上线后留意，不阻塞部署）

- **退款结果以同步应答为准**：发起退款返回 `SUCCESS` 或 `PROCESSING` 即把订单标记为已退款并冲正流水；若微信后续异步通知退款失败，只会在日志中告警，需要人工到商户平台核对处理。
- **SSE token 在 URL 查询串**：已关闭该路径访问日志；如外层还有其它代理/CDN，需同样关闭查询串日志或改用短时票据。
- **登录限流**：同一手机号 15 分钟内连续输错 5 次会锁定；测试时若被锁，用 8.6 的命令清理 `auth:login:*`。
- **微信支付公钥模式未适配**：当前依赖 WxJava 4.6.0 只支持「平台证书」验签。若商户平台「账户中心 → API安全」只有「微信支付公钥」而没有平台证书（新商户默认如此），支付回调会验签失败，需要升级 SDK 并增加公钥配置后再部署。

---

## 二、服务器准备

```bash
# 1. 安装 Docker（已安装可跳过，需 Docker 24+ 与 Compose v2）
curl -fsSL https://get.docker.com | sudo sh
sudo systemctl enable --now docker

# 2. 2C2G 必须加 swap
sudo fallocate -l 2G /swapfile
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
sudo sysctl -w vm.swappiness=10
free -h

# 3. 目录归属（避免 .env 权限不足）
sudo mkdir -p /opt/game-companion
sudo chown -R "$USER":"$USER" /opt/game-companion

# 4. 国内服务器配置 Docker Hub 镜像加速（拉取超时再执行）
sudo mkdir -p /etc/docker
sudo tee /etc/docker/daemon.json >/dev/null <<'EOF'
{
  "registry-mirrors": [
    "https://docker.1ms.run",
    "https://docker.m.daocloud.io",
    "https://dockerproxy.net"
  ]
}
EOF
sudo systemctl daemon-reload && sudo systemctl restart docker
sudo docker pull redis:7-alpine   # 验证能拉取
```

云厂商安全组放行入站 TCP 80、443（SSH 22 保持放行）。

域名与备案：

- 在域名解析（阿里云云解析）为 `ppslxc.cn` 添加 A 记录指向服务器公网 IP，并确认 `ping ppslxc.cn` / `dig +short ppslxc.cn` 返回该 IP
- 服务器在中国内地时域名必须已完成 ICP 备案，否则 80/443 会被云厂商拦截
- 微信 H5 支付要求支付域名已备案，并在商户平台「产品中心 → 开发配置 → H5支付」添加 `ppslxc.cn`
- 使用云服务器时确认服务器可出网访问 `api.mch.weixin.qq.com`（下单、退款、平台证书下载需要），且系统时间已同步（`timedatectl`）

---

## 三、获取代码与准备配置

```bash
cd /opt/game-companion
git clone https://github.com/<你的仓库>.git .    # 已有仓库则 git pull

# 1. 环境变量
cp .env.docker.example .env
chmod 600 .env
vi .env
```

`.env` 至少修改以下内容：

```bash
MYSQL_ROOT_PASSWORD=<强密码>
MYSQL_PASSWORD=<强密码>
REDIS_PASSWORD=<强密码>

# 模式 A（容器内终止 TLS）: WEB_BIND_IP=0.0.0.0 / WEB_HTTP_PORT=80 / WEB_HTTPS_PORT=443
# 模式 B（宿主机 Nginx 网关）: WEB_BIND_IP=127.0.0.1 / WEB_HTTP_PORT=8080（WEB_HTTPS_PORT 不用）
WEB_BIND_IP=0.0.0.0
WEB_HTTP_PORT=80
WEB_HTTPS_PORT=443

MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public
NPM_REGISTRY=https://registry.npmmirror.com

JAVA_OPTS="-Xms256m -Xmx512m -XX:MaxMetaspaceSize=256m -XX:+UseG1GC"

WEB_BASE_URL=https://ppslxc.cn
CORS_ALLOWED_ORIGINS=https://ppslxc.cn

PLATFORM_PAYMENT_MODE=wechat

# 首次创建管理员（创建成功后删除这三行）
BOOTSTRAP_ADMIN_PHONE=13800000000
BOOTSTRAP_ADMIN_PASSWORD=<至少8位的管理员密码>
BOOTSTRAP_ADMIN_NICKNAME=平台管理员

WX_PAY_APP_ID=<服务号/网站应用AppID>
WX_PAY_MCH_ID=<商户号>
WX_PAY_API_V3_KEY=<APIv3密钥>
WX_PAY_KEY_PATH=/opt/certs/apiclient_key.pem
WX_PAY_CERT_PATH=/opt/certs/apiclient_cert.pem
WX_PAY_NOTIFY_URL=https://ppslxc.cn/api/pay/notify
WX_PAY_REFUND_NOTIFY_URL=https://ppslxc.cn/api/pay/refund-notify
WX_PAY_WEB_APP_URL=https://ppslxc.cn
WX_PAY_TRANSFER_SCENE_ID=
```

注意：密码含 `$` 要写成 `$$`；含 `#` 或空格要用引号包住。

```bash
# 2. HTTPS 证书（模式 A 放 docker/ssl；模式 B 放 /opt/certs/ppslxc.cn，见 3.2）
#    模式 A:
mkdir -p docker/ssl
cp /path/to/fullchain.pem docker/ssl/fullchain.pem
cp /path/to/privkey.pem   docker/ssl/privkey.pem
chmod 600 docker/ssl/*.pem

# 3. 微信支付商户证书（不接支付可跳过）
cp /path/to/apiclient_key.pem  docker/certs/
cp /path/to/apiclient_cert.pem docker/certs/
sudo chown 10001:10001 docker/certs/*.pem
chmod 600 docker/certs/*.pem
```

定义后续命令使用的变量（按所选模式二选一）：

```bash
# 模式 A：容器内终止 TLS
DC="sudo docker compose -f docker-compose.yml -f docker-compose.lowmem.yml -f docker-compose.https.yml"

# 模式 B：宿主机 Nginx 网关（推荐）
# DC="sudo docker compose -f docker-compose.yml -f docker-compose.lowmem.yml"
```

---

### 3.1 模式 A：容器内终止 TLS（单服务，证书放 `docker/ssl/`）

**A. 部署阿里云免费证书（90 天）**

1. 阿里云控制台 → 数字证书管理服务 → SSL证书管理 → **个人测试证书（免费版）** → 创建证书，域名填 `ppslxc.cn`，验证方式选 DNS 自动验证，签发后下载 **Nginx** 格式。
2. 解压得到 `ppslxc.cn.pem`（完整证书链）与 `ppslxc.cn.key`（私钥），上传服务器后替换固定文件名：

```bash
cd /opt/game-companion
cp /tmp/ppslxc.cn.pem docker/ssl/fullchain.pem
cp /tmp/ppslxc.cn.key docker/ssl/privkey.pem
chmod 600 docker/ssl/*.pem

# 校验：证书链至少 2 段（服务器证书 + 中间证书）
grep -c "BEGIN CERTIFICATE" docker/ssl/fullchain.pem
openssl x509 -in docker/ssl/fullchain.pem -noout -subject -issuer -dates
# 校验证书与私钥匹配（两条 md5 输出应一致）
openssl x509 -in docker/ssl/fullchain.pem -noout -pubkey | openssl md5
openssl pkey -in docker/ssl/privkey.pem -pubout | openssl md5
```

3. 启动或重载 Web 容器：

```bash
$DC up -d
$DC exec web nginx -t && $DC exec web nginx -s reload
```

4. 验证线上实际生效的证书：

```bash
openssl s_client -connect ppslxc.cn:443 -servername ppslxc.cn </dev/null 2>/dev/null \
  | openssl x509 -noout -subject -issuer -dates
curl -I https://ppslxc.cn/
```

> 阿里云免费个人测试证书限制：有效期 90 天、同一实名主体每年 20 张、仅单域名、**不支持自动续期/自动托管**，到期前必须重新申请并替换文件，否则浏览器会报证书过期。付费正式证书的自动托管主要面向阿里云 CDN/SLB/OSS 等云产品，自建 Docker Nginx 仍需脚本替换，因此推荐下面的自动续期方案。

**B. 一直生效（推荐）：acme.sh + Let's Encrypt + 阿里云 DNS 自动续期**

前置：在阿里云 RAM 控制台创建一个子账号，授予 `AliyunDNSFullAccess`（或仅 DNS 解析增删查权限），生成 AccessKey；域名 DNS 托管在阿里云云解析。

```bash
sudo -i
curl https://get.acme.sh | sh -s email=你的邮箱
source ~/.bashrc
acme.sh --set-default-ca --server letsencrypt

export Ali_Key="<RAM AccessKeyId>"
export Ali_Secret="<RAM AccessKeySecret>"

# DNS-01 验证签发，不依赖 80 端口，支持自动续期
acme.sh --issue --dns dns_ali -d ppslxc.cn --keylength ec-256

# 安装到部署目录，并注册续期后自动重载容器的命令
acme.sh --install-cert -d ppslxc.cn --ecc \
  --key-file /opt/game-companion/docker/ssl/privkey.pem \
  --fullchain-file /opt/game-companion/docker/ssl/fullchain.pem \
  --reloadcmd "chmod 600 /opt/game-companion/docker/ssl/*.pem && docker exec gc-web nginx -t && docker exec gc-web nginx -s reload"
```

说明与验证：

- `acme.sh` 会自动写入 root 的 crontab，每日检查，到期前自动续签并执行 `reloadcmd`（替换证书 + `nginx -t` + 热重载 `gc-web`，不中断服务）。
- 首次执行 `--install-cert` 时 `gc-web` 容器需已运行，否则 reloadcmd 会失败；先 `$DC up -d` 再执行即可。
- 测试续期：`acme.sh --renew -d ppslxc.cn --ecc --force`，然后再次用 `openssl s_client ... -dates` 确认到期时间已更新。
- 查看任务：`crontab -l | grep acme.sh`、`acme.sh --list`。
- AccessKey 会保存在 `/root/.acme.sh/account.conf`（仅 root 可读），不要提交到仓库；怀疑泄露时在阿里云轮换 AccessKey。
- 若域名 DNS 不在阿里云，改用对应服务商的 acme.sh DNS 插件（如 `dns_dp`、`dns_cf`）或把 DNS 托管迁到阿里云云解析。

### 3.2 模式 B：统一入口网关（宿主机 Nginx，多服务推荐）

适合后续要部署多个 HTTPS 服务（`api.ppslxc.cn`、管理后台等）。由宿主机 Nginx 独占 80/443 并终止 TLS，Web 容器只监听本机 `127.0.0.1:8080`，其他服务各自监听 `127.0.0.1:8081` 等内网端口，由宿主机 Nginx 按域名分发。**证书只维护一份，续期只 reload 宿主机 Nginx。**

**1. 安装宿主机 Nginx 并关闭默认站点**

```bash
sudo apt update && sudo apt install -y nginx
sudo systemctl enable --now nginx
sudo rm -f /etc/nginx/sites-enabled/default
# 如启用了 ufw
sudo ufw allow 'Nginx Full' || true
```

**2. 证书统一放到 `/opt/certs/ppslxc.cn/`**

```bash
sudo mkdir -p /opt/certs/ppslxc.cn
sudo chown root:root /opt/certs/ppslxc.cn
sudo chmod 750 /opt/certs/ppslxc.cn
```

若已按 3.1 把证书装在 `docker/ssl/`，复制到统一目录并设置权限：

```bash
sudo cp docker/ssl/fullchain.pem /opt/certs/ppslxc.cn/fullchain.pem
sudo cp docker/ssl/privkey.pem   /opt/certs/ppslxc.cn/privkey.pem
sudo chown root:root /opt/certs/ppslxc.cn/*.pem
sudo chmod 644 /opt/certs/ppslxc.cn/fullchain.pem
sudo chmod 600 /opt/certs/ppslxc.cn/privkey.pem
```

使用 acme.sh 时把安装路径改到该目录，并让续期后重载宿主机 Nginx：

```bash
sudo -i
acme.sh --install-cert -d ppslxc.cn --ecc \
  --key-file /opt/certs/ppslxc.cn/privkey.pem \
  --fullchain-file /opt/certs/ppslxc.cn/fullchain.pem \
  --reloadcmd "chmod 600 /opt/certs/ppslxc.cn/*.pem && nginx -t && systemctl reload nginx"
```

（首次申请命令同 3.1 B；如果之前已执行过 `--install-cert`，再次执行会覆盖为新的路径与 reload 命令。）

**3. Web 容器改为只监听本机 8080（不再使用 HTTPS 覆盖文件）**

```bash
cd /opt/game-companion

# 先停掉旧的“容器内终止 TLS”编排（保留数据卷，不要加 -v）
sudo docker compose -f docker-compose.yml -f docker-compose.lowmem.yml -f docker-compose.https.yml down

# .env 中设置
# WEB_BIND_IP=127.0.0.1
# WEB_HTTP_PORT=8080
vi .env

DC="sudo docker compose -f docker-compose.yml -f docker-compose.lowmem.yml"
$DC build
$DC up -d
```

> 新开终端后需要重新定义 `DC`（见 8.1），否则会退回到带 https 覆盖文件的默认定义。

此时 `ss -lntp | grep 8080` 应只看到 `127.0.0.1:8080`，公网无法直接访问 8080。

> **存量数据库注意**：如果数据库是旧的、尚未执行迁移，先执行第四节迁移再完整启动，避免新后端在缺表状态下启动报错；迁移后如已启动过 server，需 `$DC restart server`。

**4. 配置宿主机 Nginx 站点**

仓库已提供模板 `docker/host-nginx/ppslxc.cn.conf`：

```bash
sudo cp docker/host-nginx/ppslxc.cn.conf /etc/nginx/sites-available/ppslxc.cn.conf
sudo ln -sf /etc/nginx/sites-available/ppslxc.cn.conf /etc/nginx/sites-enabled/ppslxc.cn.conf
sudo nginx -t && sudo systemctl reload nginx
```

模板要点（不要省略）：

- `X-Forwarded-Proto https`、`X-Forwarded-Port 443`、`Host $http_host`：后端依赖它们生成正确的上传文件 URL 并判断同源，缺了会导致上传地址错误或 POST 403
- `/api/chat/stream` 单独关闭 `proxy_buffering`、超时 3600s、`access_log off`
- `client_max_body_size 25m` 与后端上传上限一致

**5. 验证**

```bash
ss -lntp | grep -E ':(80|443|8080)\b'
curl -s https://ppslxc.cn/api/health
openssl s_client -connect ppslxc.cn:443 -servername ppslxc.cn </dev/null 2>/dev/null \
  | openssl x509 -noout -issuer -dates
```

**6. 后续新增服务**

- 新服务只监听 `127.0.0.1:<端口>`，不发布到公网
- 在 `/etc/nginx/sites-available/` 新增 `server` 块，`proxy_pass http://127.0.0.1:<端口>`
- 子域名证书：用 acme.sh DNS-01 追加通配符 `-d ppslxc.cn -d '*.ppslxc.cn'`，示例见模板文件底部注释
- 证书续期后只需 reload 宿主机 Nginx，所有站点同时生效

> 切换为宿主机网关后，不要再执行带 `-f docker-compose.https.yml` 的启动命令，否则 web 容器会尝试重新占用 80/443 与宿主机 Nginx 冲突。

## 四、数据库初始化与升级

### 4.1 全新服务器（数据卷为空）

无需手工操作，首次启动 MySQL 会自动执行 `init_schema.sql` 建表并写入 24 个游戏品类。

### 4.2 已有数据库（必须执行）

先确认旧容器在运行（`sudo docker ps`），然后备份并迁移：

```bash
# 备份
$DC exec -T mysql sh -c \
  'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --databases game_companion' \
  > backup_$(date +%F_%H%M).sql

# 执行增量迁移（幂等，可重复执行；遇到重复数据会中止并报错）
$DC exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" game_companion' \
  < server/src/main/resources/db/migration_web_launch.sql

# 核对迁移结果
$DC exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" game_companion -e "SHOW TABLES; SELECT config_key,config_value FROM sys_config;"'
```

应能看到 `chat_room`、`chat_read_state` 两张新表。若 `sys_config` 里有旧的支付配置，按 1.2 节处理。

> 如果新后端已经先启动，迁移完成后执行 `$DC restart server`；或先只启动数据库 `$DC up -d mysql redis`，迁移后再 `$DC up -d`。

---

## 五、构建与启动

```bash
cd /opt/game-companion

# 1. 校验配置
$DC config -q

# 2. 先构建（此时数据库/后端未启动，避免 2C2G 内存打满）
$DC build

# 3. 再启动
$DC up -d

# 4. 查看状态与日志（等待 mysql、server 健康检查通过）
$DC ps
$DC logs -f server
```

启动日志中应看到：
- `✅ [WxPayService] 微信支付商户服务已加载`（配置了微信支付时）
- `【管理员引导】已创建首个管理员 ...` 或 `已将手机号 138****0000 对应账号提升为管理员并重置密码`

> 如果之前已经用旧版本启动过，`$DC up -d` 会自动用新镜像重建 server/web；构建完成后不要加 `--build`。

---

## 六、管理员账号

### 6.1 正常初始化

在 `.env` 设置 `BOOTSTRAP_ADMIN_PHONE` / `BOOTSTRAP_ADMIN_PASSWORD` 后重启后端：

```bash
$DC up -d --no-build server
$DC logs --tail=100 server | grep 管理员引导
```

新逻辑（本次已修复）：
- 该手机号不存在 → 创建管理员；
- 该手机号是普通用户（例如之前误注册的 `13800000000`）→ 提升为管理员并重置为配置的密码；
- 该手机号已经是管理员 → 跳过，不会覆盖后来修改过的密码。

### 6.2 找回 / 重建管理员

```bash
# 查看当前管理员
$DC exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" game_companion -e "SELECT id,phone,nickname,role,status FROM sys_user WHERE role=9;"'
```

- 若旧管理员手机号已不可用：先降级再按 6.1 重新引导：

```bash
$DC exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" game_companion -e "UPDATE sys_user SET role=1 WHERE role=9;"'
$DC up -d --no-build server
```

- 若目标手机号已经是管理员但忘记密码：先把它降级为普通用户，再重新引导重置：

```bash
$DC exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" game_companion -e "UPDATE sys_user SET role=1 WHERE phone=13800000000;"'
$DC up -d --no-build server
```

> 如果已按 6.3 删除了 `.env` 中的 `BOOTSTRAP_ADMIN_*`，重置前需要重新加回 `BOOTSTRAP_ADMIN_PHONE` 和 `BOOTSTRAP_ADMIN_PASSWORD`；若提示被登录限流锁定，先执行 8.6 清理 `auth:login:*`。

### 6.3 初始化完成后（必做）

1. 从 `.env` 删除 `BOOTSTRAP_ADMIN_PHONE`、`BOOTSTRAP_ADMIN_PASSWORD`、`BOOTSTRAP_ADMIN_NICKNAME`；
2. 重启后端：`$DC up -d --no-build server`；
3. 用管理员账号登录 `https://ppslxc.cn/login`，确认自动跳转到 `/admin`。

---

## 七、上线验收清单

```bash
# 1. 健康检查（应返回 code=200, name=PP电竞鼠）
curl -s https://ppslxc.cn/api/health

# 2. 前端页面可打开
curl -I https://ppslxc.cn/

# 3. HTTP 自动跳转 HTTPS
curl -I http://ppslxc.cn/
```

浏览器逐项验证：

- [ ] 手机号注册新用户 → 登录成功；退出后密码登录成功
- [ ] 管理员登录 → 进入 `/admin` 大盘，审核/提现/订单/通知/设置页面可打开
- [ ] 陪练师入驻：提交申请（上传截图/录音）→ 管理员审核通过 → 陪练师工作台可上线
- [ ] 新增/编辑技能：游戏下拉选择正常，金额输入限制 2 位小数、范围 0.01–100000
- [ ] 下单 → 支付：
  - 先可用 `PLATFORM_PAYMENT_MODE=mock` 跑通全流程（不会真实扣款）；修改 `.env` 后需 `$DC up -d --no-build server` 生效，且要确认 `sys_config` 中没有 `platform.payment-mode` 旧值覆盖（否则以数据库为准）
  - 切回 `wechat` 后用真实 1 分/小额订单测试：手机浏览器走 H5 收银台，PC 走扫码；支付后订单自动变「已付款待接单」
  - 撤单退款后，商户平台能看到退款记录，订单变「已退款」
- [ ] 聊天：双方可收发消息；未读红点/已读数正常；断网恢复后消息自动刷新（SSE 或轮询）
- [ ] 管理员设置页保存后，刷新仍生效；`sys_config` 中 `platform.payment-mode` 为 `wechat`

---

## 八、日常运维

### 8.1 常用命令

```bash
# 按所选模式二选一：
# 模式 A：容器内终止 TLS
DC="sudo docker compose -f docker-compose.yml -f docker-compose.lowmem.yml -f docker-compose.https.yml"
# 模式 B：宿主机 Nginx 网关（推荐）
# DC="sudo docker compose -f docker-compose.yml -f docker-compose.lowmem.yml"

$DC ps
$DC logs -f server          # 后端日志
$DC logs -f web             # Nginx 日志
$DC restart server          # 只重启后端
$DC down                    # 停止（保留数据）

# 模式 A 重载 Web 容器 Nginx：
$DC exec web nginx -t && $DC exec web nginx -s reload
# 模式 B 重载宿主机 Nginx：
sudo nginx -t && sudo systemctl reload nginx
```

### 8.2 更新代码

```bash
cd /opt/game-companion
git pull
# 如涉及表结构变更，先备份并执行迁移（同 4.2）
$DC build
$DC up -d
```

### 8.3 备份

```bash
# MySQL
$DC exec -T mysql sh -c \
  'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction game_companion' \
  > backup_$(date +%F).sql

# 上传文件（头像、截图、音频）
sudo docker run --rm -v game-companion_uploads:/data -v "$PWD":/backup alpine \
  tar czf /backup/uploads_$(date +%F).tar.gz -C /data .

# 另请单独安全备份（不要提交到 Git）：.env、docker/certs/、docker/ssl/ 或 /opt/certs/ppslxc.cn/
```

### 8.4 证书续期

使用 acme.sh 自动续期时无需手工操作（模式 A 见 3.1 B，模式 B 见 3.2 第 2 步），可随时手动触发并验证：

```bash
sudo /root/.acme.sh/acme.sh --renew -d ppslxc.cn --ecc --force
openssl s_client -connect ppslxc.cn:443 -servername ppslxc.cn </dev/null 2>/dev/null \
  | openssl x509 -noout -dates
```

手动替换（阿里云免费证书 90 天到期重申后）：

```bash
# 模式 A：证书放 docker/ssl，重载 web 容器
cp /path/to/ppslxc.cn.pem docker/ssl/fullchain.pem
cp /path/to/ppslxc.cn.key docker/ssl/privkey.pem
chmod 600 docker/ssl/*.pem
$DC exec web nginx -t && $DC exec web nginx -s reload

# 模式 B：证书放 /opt/certs/ppslxc.cn，重载宿主机 Nginx
sudo cp /path/to/ppslxc.cn.pem /opt/certs/ppslxc.cn/fullchain.pem
sudo cp /path/to/ppslxc.cn.key /opt/certs/ppslxc.cn/privkey.pem
sudo chmod 644 /opt/certs/ppslxc.cn/fullchain.pem
sudo chmod 600 /opt/certs/ppslxc.cn/privkey.pem
sudo nginx -t && sudo systemctl reload nginx
```

### 8.5 回滚

```bash
git log --oneline -5
git checkout <上一个可用提交>
$DC build && $DC up -d
```

### 8.6 清理登录限流

```bash
$DC exec redis sh -c 'redis-cli -a "$REDIS_PASSWORD" --no-auth-warning --scan --pattern "auth:login:*" | xargs -r redis-cli -a "$REDIS_PASSWORD" --no-auth-warning del'
```

---

## 九、常见故障速查

| 现象 | 原因 | 处理 |
| :--- | :--- | :--- |
| `curl http://127.0.0.1/api/health` 成功但浏览器 502 | 宿主机 Nginx 抢占了 80/443，或指向了别的后端 | 停掉宿主机 Nginx，或按 3.2 让宿主机反代到 `127.0.0.1:8080` 并正确传 `X-Forwarded-*` |
| 启动报 `bind: address already in use`（80/443） | 同时使用了模式 A 和模式 B，容器与宿主机 Nginx 抢端口 | `ss -lntp \| grep -E ':(80\|443)'` 查占用；只保留一种模式，模式 B 必须停掉 https 覆盖并重载宿主机 Nginx |
| 模式 B 下浏览器 502 / 上传地址错误 | 宿主机 Nginx 未转发到 8080，或缺少 `X-Forwarded-Proto/Port/Host` | `curl -I http://127.0.0.1:8080/` 应通；使用 `docker/host-nginx/ppslxc.cn.conf` 模板并 `nginx -t` 后 reload |
| 浏览器报证书过期 / `ERR_CERT_DATE_INVALID` | 阿里云免费证书 90 天到期未重申，或 acme.sh 续期任务未生效 | 按 8.4 检查线上证书到期时间；`crontab -l \| grep acme`、`acme.sh --list` 确认续期任务 |
| 注册/登录 POST 返回 403 | `CORS_ALLOWED_ORIGINS` 未包含浏览器地址栏 Origin，或代理没传 `X-Forwarded-Port/Proto` | 把实际 Origin 加入 `.env` 的 `CORS_ALLOWED_ORIGINS` 并重启 server；检查 Nginx 配置是否最新 |
| 日志 `系统已存在管理员，跳过初始化` | 旧版引导逻辑 | 已修复；拉取新代码后按第六节处理 |
| 登录提示密码错误 | 账号密码不匹配 / 被限流 | 按 6.2 重置；按 8.6 清限流；确认 `sys_user.status=1` |
| `docker compose up` 卡住、SSH 断开 | 2C2G 构建时内存耗尽 | 加 swap；先 `build` 再 `up -d`；使用 lowmem 覆盖；必要时本地构建后 `docker save/load` |
| 拉取镜像超时 | Docker Hub 不可达 | 配置 `registry-mirrors` 或 Docker 代理，见第二节 |
| 支付报「商户号未配置」/「商户参数不完整」 | `.env` 微信参数为空，或被 `sys_config` 空值/旧值覆盖 | 检查 `.env` 与 `sys_config`，重启 server；日志确认 `WxPayService` 已加载 |
| 支付回调验签失败 / 报「无可用的平台证书」 | 商户号是新申请的，只开通了「微信支付公钥」模式，当前 SDK 未适配 | 到商户平台「账户中心 → API安全」确认；若只有微信支付公钥，需先升级代码适配后再收款 |
| H5 支付下单失败 | AppID 未开通 H5 支付，或 H5 域名未在商户平台配置 | 商户平台配置 H5 支付域名并确保与 `WX_PAY_WEB_APP_URL` 一致 |
| 上传文件 404 | `uploads` 卷丢失或 Nginx 未代理 `/api/` | 检查 `docker volume ls` 与 `nginx.conf` 的 `/api/` 代理 |
| 聊天不实时 | SSE 被中间代理缓冲 | 确认 `/api/chat/stream` 已设置 `proxy_buffering off`；前端仍有 5 秒轮询兜底 |
| 启动报 `Table 'chat_room' doesn't exist` | 存量库未执行迁移 | 执行 4.2 迁移脚本后重启 server |

---

## 十、与旧部署文档的关系

- 更详细的设计说明、镜像加速、离线导入见 `README.md` 第 5 节；HTTPS 证书与统一入口网关以本文 3.1 / 3.2 节为准。
- 本文档补充了本次修复项、存量库迁移顺序、管理员找回与上线验收步骤；两者冲突时以本文档为准。
