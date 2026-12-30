# PP电竞鼠 部署文档（宿主机 Nginx 统一入口网关）

> 适用：Ubuntu / Debian 云服务器，域名 `ppslxc.cn`。架构：宿主机 Nginx 独占 80/443 并终止 TLS，Web 容器只监听 `127.0.0.1:8080`，后端/MySQL/Redis 仅在 Compose 内网。
> 以下命令在 `/opt/game-companion` 执行。

---

## 一、部署前确认

- [ ] 域名 `ppslxc.cn` A 记录已指向服务器公网 IP，且已完成 ICP 备案
- [ ] 安全组/防火墙放行 80、443（ufw：`sudo ufw allow 'Nginx Full'`）
- [ ] 服务器可出网访问 `api.mch.weixin.qq.com`，系统时间已同步（`timedatectl`）
- [ ] 2C2G 服务器已加 2G swap
- [ ] 存量库已备份并执行 `server/src/main/resources/db/migration_web_launch.sql`
- [ ] `sys_config` 中没有旧的支付配置覆盖 `.env`（尤其 `platform.payment-mode`）：
  ```sql
  SELECT config_key, config_value FROM sys_config;
  -- 如存在旧值按需清理：
  DELETE FROM sys_config WHERE config_key IN
    ('platform.payment-mode','wx.pay.appid','wx.pay.mchid','wx.pay.apiv3key','wx.pay.key-content');
  ```
- [ ] 微信商户平台：已开通 Native 支付、H5 支付；H5 支付域名配置为 `ppslxc.cn`；AppID 已与商户号绑定
- [ ] 商户号验签模式为「平台证书」；若商户平台「账户中心 → API安全」只有「微信支付公钥」，当前代码未适配，需先改代码

---

## 二、服务器准备

```bash
# Docker
curl -fsSL https://get.docker.com | sudo sh
sudo systemctl enable --now docker

# 2C2G 加 swap
sudo fallocate -l 2G /swapfile && sudo chmod 600 /swapfile
sudo mkswap /swapfile && sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
sudo sysctl -w vm.swappiness=10

# 目录归属
sudo mkdir -p /opt/game-companion
sudo chown -R "$USER":"$USER" /opt/game-companion

# 宿主机 Nginx
sudo apt update && sudo apt install -y nginx
sudo systemctl enable --now nginx
sudo rm -f /etc/nginx/sites-enabled/default

# Docker Hub 镜像加速（拉取超时再执行）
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
sudo docker pull redis:7-alpine
```

---

## 三、代码与环境变量

```bash
cd /opt/game-companion
git clone https://github.com/duyuanfu/game-companion.git .   # 已有仓库则 git pull

cp .env.docker.example .env
chmod 600 .env
vi .env
```

`.env` 关键配置：

```bash
MYSQL_ROOT_PASSWORD=<强密码>
MYSQL_PASSWORD=<强密码>
REDIS_PASSWORD=<强密码>

# 宿主机 Nginx 网关：Web 只监听本机 8080
WEB_BIND_IP=127.0.0.1
WEB_HTTP_PORT=8080

MAVEN_MIRROR_URL=https://maven.aliyun.com/repository/public
NPM_REGISTRY=https://registry.npmmirror.com
JAVA_OPTS="-Xms256m -Xmx512m -XX:MaxMetaspaceSize=256m -XX:+UseG1GC"

WEB_BASE_URL=https://ppslxc.cn
CORS_ALLOWED_ORIGINS=https://ppslxc.cn
PLATFORM_PAYMENT_MODE=wechat

# 首次创建管理员，成功后删除这三行并重启 server
BOOTSTRAP_ADMIN_PHONE=13800000000
BOOTSTRAP_ADMIN_PASSWORD=<至少8位密码>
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

微信支付商户证书（不接支付可跳过）：

```bash
mkdir -p docker/certs
cp /path/to/apiclient_key.pem  docker/certs/
cp /path/to/apiclient_cert.pem docker/certs/
sudo chown 10001:10001 docker/certs/*.pem
chmod 600 docker/certs/*.pem
```

---

## 四、HTTPS 证书（统一放 `/opt/certs/ppslxc.cn/`）

```bash
sudo mkdir -p /opt/certs/ppslxc.cn
sudo chown root:root /opt/certs/ppslxc.cn
sudo chmod 750 /opt/certs/ppslxc.cn
```

**方式 1：阿里云免费证书（90 天，需手动续期）**

1. 阿里云控制台 → 数字证书管理服务 → 个人测试证书（免费版）→ 创建证书，域名 `ppslxc.cn`，DNS 自动验证，签发后下载 Nginx 格式。
2. 上传并替换：

```bash
sudo cp /tmp/ppslxc.cn.pem /opt/certs/ppslxc.cn/fullchain.pem
sudo cp /tmp/ppslxc.cn.key /opt/certs/ppslxc.cn/privkey.pem
sudo chmod 644 /opt/certs/ppslxc.cn/fullchain.pem
sudo chmod 600 /opt/certs/ppslxc.cn/privkey.pem

# 校验：证书链至少 2 段
grep -c "BEGIN CERTIFICATE" /opt/certs/ppslxc.cn/fullchain.pem
# 校验证书与私钥匹配（两条 md5 一致）
openssl x509 -in /opt/certs/ppslxc.cn/fullchain.pem -noout -pubkey | openssl md5
openssl pkey -in /opt/certs/ppslxc.cn/privkey.pem -pubout | openssl md5
```

> 免费证书有效期 90 天、每实名主体每年 20 张、仅单域名，不支持自动续期，到期前需重新申请并替换。

**方式 2：acme.sh 自动续期（推荐，长期生效）**

前置：阿里云 RAM 子账号授予 `AliyunDNSFullAccess`，域名 DNS 托管在阿里云云解析。

```bash
sudo -i
curl https://get.acme.sh | sh -s email=你的邮箱
source ~/.bashrc
acme.sh --set-default-ca --server letsencrypt

export Ali_Key="<RAM AccessKeyId>"
export Ali_Secret="<RAM AccessKeySecret>"

acme.sh --issue --dns dns_ali -d ppslxc.cn --keylength ec-256

acme.sh --install-cert -d ppslxc.cn --ecc \
  --key-file /opt/certs/ppslxc.cn/privkey.pem \
  --fullchain-file /opt/certs/ppslxc.cn/fullchain.pem \
  --reloadcmd "chmod 600 /opt/certs/ppslxc.cn/*.pem && nginx -t && systemctl reload nginx"
```

- acme.sh 自动写入 root crontab，每日检查、到期前自动续签并重载宿主机 Nginx。
- 测试续期：`acme.sh --renew -d ppslxc.cn --ecc --force`，再执行 `openssl s_client -connect ppslxc.cn:443 -servername ppslxc.cn </dev/null 2>/dev/null | openssl x509 -noout -dates` 确认到期时间。
- AccessKey 保存在 `/root/.acme.sh/account.conf`，不要提交到仓库。

---

## 五、配置宿主机 Nginx 网关

仓库模板：`docker/host-nginx/ppslxc.cn.conf`（HTTP 301 跳转 HTTPS、TLS、SSE 关闭缓冲、`X-Forwarded-*`、25MB 上传限制）。

```bash
sudo cp docker/host-nginx/ppslxc.cn.conf /etc/nginx/sites-available/ppslxc.cn.conf
sudo ln -sf /etc/nginx/sites-available/ppslxc.cn.conf /etc/nginx/sites-enabled/ppslxc.cn.conf
sudo nginx -t && sudo systemctl reload nginx
```

模板关键点（不要删）：

- `X-Forwarded-Proto https`、`X-Forwarded-Port 443`、`Host $http_host`
- `/api/chat/stream` 关闭 `proxy_buffering`、超时 3600s、`access_log off`
- `client_max_body_size 25m`

后续新增服务：只监听 `127.0.0.1:<端口>`，在 `/etc/nginx/sites-available/` 增加 `server` 块反代即可；子域名证书用 acme.sh 追加 `-d ppslxc.cn -d '*.ppslxc.cn'`，示例见模板底部注释。

---

## 六、数据库

**全新服务器**：无需操作，MySQL 首次启动自动执行 `init_schema.sql`。

**已有数据库**：

```bash
# 备份
sudo docker compose -f docker-compose.yml exec -T mysql sh -c \
  'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --databases game_companion' \
  > backup_$(date +%F_%H%M).sql

# 执行迁移（幂等，可重复执行）
sudo docker compose -f docker-compose.yml exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" game_companion' \
  < server/src/main/resources/db/migration_web_launch.sql
```

---

## 七、构建与启动

```bash
cd /opt/game-companion

# 若之前是“容器内终止 TLS”部署，先停掉旧编排（不要加 -v）
sudo docker compose -f docker-compose.yml -f docker-compose.https.yml down

# 校验配置 → 先构建 → 再启动
sudo docker compose -f docker-compose.yml config -q
sudo docker compose -f docker-compose.yml build
sudo docker compose -f docker-compose.yml up -d
sudo docker compose -f docker-compose.yml ps
sudo docker compose -f docker-compose.yml logs -f server
```

启动日志应看到：
- `✅ [WxPayService] 微信支付商户服务已加载`（配置了支付时）
- `【管理员引导】已创建首个管理员 ...` 或 `已将手机号 ... 提升为管理员并重置密码`

验收：

```bash
ss -lntp | grep -E ':(80|443|8080)\b'    # 80/443 为 nginx，8080 只监听 127.0.0.1
curl -s https://ppslxc.cn/api/health
curl -I https://ppslxc.cn/
curl -I http://ppslxc.cn/                 # 应 301 到 https
openssl s_client -connect ppslxc.cn:443 -servername ppslxc.cn </dev/null 2>/dev/null \
  | openssl x509 -noout -subject -issuer -dates
```

---

## 八、管理员账号

```bash
sudo docker compose -f docker-compose.yml logs --tail=100 server | grep 管理员引导
```

新逻辑：
- 手机号不存在 → 创建管理员；
- 手机号是普通用户（如之前误注册的 `13800000000`）→ 提升为管理员并重置为配置密码；
- 手机号已是管理员 → 跳过，不覆盖已有密码。

初始化成功后：删除 `.env` 中 `BOOTSTRAP_ADMIN_*` 三行 → `sudo docker compose -f docker-compose.yml up -d --no-build server` → 登录 `https://ppslxc.cn/login` 确认进入 `/admin`。

找回/重建管理员：

```bash
# 查看管理员
sudo docker compose -f docker-compose.yml exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" game_companion -e "SELECT id,phone,nickname,role,status FROM sys_user WHERE role=9;"'

# 降级后重新引导（需 .env 中有 BOOTSTRAP_ADMIN_PHONE / PASSWORD）
sudo docker compose -f docker-compose.yml exec -T mysql sh -c \
  'exec mysql -uroot -p"$MYSQL_ROOT_PASSWORD" game_companion -e "UPDATE sys_user SET role=1 WHERE phone=13800000000;"'
sudo docker compose -f docker-compose.yml up -d --no-build server
```

---

## 九、上线验收

- [ ] 手机号注册、密码登录正常
- [ ] 管理员登录进入 `/admin`，审核/提现/订单/通知/设置页面可打开
- [ ] 陪练师入驻、上传截图/录音、审核通过、技能增删改正常
- [ ] 下单支付：手机浏览器 H5 收银台、PC 扫码；支付后订单变「已付款待接单」
- [ ] 待接单撤单退款：订单变「已退款」，商户平台有退款记录
- [ ] 聊天收发、未读红点正常，SSE 断线后可轮询刷新
- [ ] 上传文件 URL 为 `https://ppslxc.cn/api/file/download/...` 且可访问

---

## 十、日常运维

```bash
sudo docker compose -f docker-compose.yml ps
sudo docker compose -f docker-compose.yml logs -f server
sudo docker compose -f docker-compose.yml restart server
sudo docker compose -f docker-compose.yml down                       # 停止（保留数据）
sudo nginx -t && sudo systemctl reload nginx

# 更新代码
git pull
sudo docker compose -f docker-compose.yml build && sudo docker compose -f docker-compose.yml up -d

# 备份 MySQL
sudo docker compose -f docker-compose.yml exec -T mysql sh -c \
  'exec mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction game_companion' \
  > backup_$(date +%F).sql

# 备份上传文件
sudo docker run --rm -v game-companion_uploads:/data -v "$PWD":/backup alpine \
  tar czf /backup/uploads_$(date +%F).tar.gz -C /data .

# 清理登录限流
sudo docker compose -f docker-compose.yml exec redis sh -c 'redis-cli -a "$REDIS_PASSWORD" --no-auth-warning --scan --pattern "auth:login:*" | xargs -r redis-cli -a "$REDIS_PASSWORD" --no-auth-warning del'
```

另请单独备份：`.env`、`docker/certs/`、`/opt/certs/ppslxc.cn/`。

---

## 十一、常见故障

| 现象 | 原因 | 处理 |
| :--- | :--- | :--- |
| 80/443 `bind: address already in use` | 容器内终止 TLS 的旧编排仍在运行 | 执行 `docker compose ... -f docker-compose.https.yml down`，只保留宿主机 Nginx |
| 502 | 宿主机 Nginx 未指向 `127.0.0.1:8080` 或 web 容器未启动 | `curl -I http://127.0.0.1:8080/`、`sudo docker compose -f docker-compose.yml ps`、`sudo nginx -t` |
| 注册/登录 403 | `CORS_ALLOWED_ORIGINS` 不含 `https://ppslxc.cn`，或代理缺 `X-Forwarded-Port/Proto` | 修改 `.env` 后 `sudo docker compose -f docker-compose.yml up -d --no-build server`，使用模板 Nginx 配置 |
| 上传地址错误 | 代理未传 `X-Forwarded-*` | 使用 `docker/host-nginx/ppslxc.cn.conf` |
| 证书过期 | 阿里云免费证书未重申 / acme.sh 未续期 | 按第四节替换；`crontab -l \| grep acme`、`acme.sh --list` |
| `Table 'chat_room' doesn't exist` | 存量库未迁移 | 执行第六节迁移后 `sudo docker compose -f docker-compose.yml restart server` |
| 登录密码错误/被限流 | 账号密码不符或连续输错 5 次 | 按第八节重置；按第十节清理 `auth:login:*` |
| 支付报「商户参数不完整」 | `.env` 缺参数或被 `sys_config` 覆盖 | 检查 `.env` 与 `sys_config`，重启 server，确认日志 `WxPayService` 已加载 |
| 支付回调验签失败/「无可用的平台证书」 | 商户号为微信支付公钥模式 | 当前代码未适配，需升级 SDK 后再收款 |
| H5 支付下单失败 | AppID 未开通 H5 支付或域名未在商户平台配置 | 商户平台配置 `ppslxc.cn` 为 H5 支付域名 |
| `docker compose up` 卡住/SSH 断开 | 2C2G 内存不足 | 加 swap；先 `build` 再 `up -d`（已内置低内存 MySQL 配置与 JVM 参数） |
| 拉取镜像超时 | Docker Hub 不可达 | 配置第二节镜像加速 |
