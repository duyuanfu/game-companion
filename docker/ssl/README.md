# HTTPS 证书目录

放置域名证书，供 `docker-compose.https.yml` 挂载到 Web 容器：

- `fullchain.pem`：完整证书链（服务器证书 + 中间证书）
- `privkey.pem`：私钥

```bash
sudo mkdir -p docker/ssl
sudo cp /path/to/fullchain.pem docker/ssl/fullchain.pem
sudo cp /path/to/privkey.pem docker/ssl/privkey.pem
sudo chmod 600 docker/ssl/*.pem
```

要求：

- 证书域名必须与 `.env` 中的 `WEB_BASE_URL`、`CORS_ALLOWED_ORIGINS`、`WX_PAY_NOTIFY_URL` 一致
- 证书未过期，且包含完整中间证书链
- 该目录下的证书文件已被 `.gitignore` 忽略，禁止提交

## 阿里云免费证书（90 天，手动续期）

1. 阿里云控制台 → 数字证书管理服务 → SSL证书管理 → 个人测试证书（免费版）→ 创建证书，域名填 `ppslxc.cn`，DNS 自动验证，签发后下载 Nginx 格式。
2. 解压得到 `ppslxc.cn.pem`（完整证书链）和 `ppslxc.cn.key`（私钥），改名为固定文件名：

```bash
cd /opt/game-companion
cp /tmp/ppslxc.cn.pem docker/ssl/fullchain.pem
cp /tmp/ppslxc.cn.key docker/ssl/privkey.pem
chmod 600 docker/ssl/*.pem

# 校验：证书链至少 2 段，且证书与私钥匹配（两条 md5 输出应一致）
grep -c "BEGIN CERTIFICATE" docker/ssl/fullchain.pem
openssl x509 -in docker/ssl/fullchain.pem -noout -subject -issuer -dates
openssl x509 -in docker/ssl/fullchain.pem -noout -pubkey | openssl md5
openssl pkey -in docker/ssl/privkey.pem -pubout | openssl md5
```

3. 重载 Web 容器：

```bash
sudo docker compose -f docker-compose.yml -f docker-compose.https.yml up -d
sudo docker compose -f docker-compose.yml -f docker-compose.https.yml exec web nginx -t && sudo docker compose -f docker-compose.yml -f docker-compose.https.yml exec web nginx -s reload
```

阿里云免费个人测试证书有效期 90 天、每实名主体每年 20 张、仅单域名，**不支持自动续期和自动托管**，每 3 个月需手动重申并替换。

## 自动续期（推荐）：acme.sh + Let's Encrypt + 阿里云 DNS

```bash
sudo -i
curl https://get.acme.sh | sh -s email=你的邮箱
source ~/.bashrc
acme.sh --set-default-ca --server letsencrypt

# 阿里云 RAM 子账号需有 DNS 权限（AliyunDNSFullAccess）
export Ali_Key="<AccessKeyId>"
export Ali_Secret="<AccessKeySecret>"

acme.sh --issue --dns dns_ali -d ppslxc.cn --keylength ec-384

acme.sh --install-cert -d ppslxc.cn --ecc \
  --key-file /opt/game-companion/docker/ssl/privkey.pem \
  --fullchain-file /opt/game-companion/docker/ssl/fullchain.pem \
  --reloadcmd "chmod 600 /opt/game-companion/docker/ssl/*.pem && docker exec gc-web nginx -t && docker exec gc-web nginx -s reload"
```

`acme.sh` 会自动写入 root 的 crontab 每日检查，到期前自动续签并执行 reloadcmd，无需人工介入。测试续期：`acme.sh --renew -d ppslxc.cn --ecc --force`。
