# 服务器部署（Linux）

包内已包含构建好的前端（`frontend/dist`、`admin-ui/dist`），服务器**不需要 Node**。

## 1. 上传与解压

```bash
sudo mkdir -p /opt && cd /opt
sudo unzip qqmusic-relay-0.1.0-20261207.zip -d qqmusic-relay
cd /opt/qqmusic-relay
```

## 2. 虚拟环境与依赖

```bash
python3.12 -m venv .venv
.venv/bin/pip install -r requirements.txt
```

## 3. 首次启动

```bash
# 可选：固定密钥与初始管理员密码
export RELAY_SECRET="$(openssl rand -hex 32)"
export RELAY_ADMIN_PASSWORD="your-strong-password"
export RELAY_PORT=10890

.venv/bin/python run.py
```

首次启动会生成：

- `data/relay.db`（SQLite）
- `data/secret.key`
- `data/initial_admin.txt`（管理员账号 / 密码 / 个人 Token）
- `data/initial_global_token.txt`（全局 API Token）

登录管理台后请改密码、轮换 Token，并删除这两个文件。

## 4. systemd

```bash
sudo useradd -r -s /usr/sbin/nologin qqrelay || true
sudo chown -R qqrelay:qqrelay /opt/qqmusic-relay
sudo cp deploy/qqmusic-relay.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now qqmusic-relay
sudo systemctl status qqmusic-relay
```

> `deploy/qqmusic-relay.service` 默认 `WorkingDirectory=/opt/qqmusic-relay`、`User=qqrelay`，按实际路径/用户调整。

## 5. 反向代理（可选）

```nginx
location / {
    proxy_pass http://127.0.0.1:10890;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    client_max_body_size 20m;
}
```

## 6. 访问与自检

- 前台：`http://<服务器>:10890/`
- 文档：`/docs`，管理台：`/admin/`，Swagger：`/api-docs`
- 自检：

```bash
.venv/bin/python tests/selftest.py
.venv/bin/python scripts/smoke.py --token <token> --admin-password <密码>
```

## 7. 备份与升级

```bash
# 备份（data/backups，保留最近 10 份）
.venv/bin/python scripts/backup.py

# 升级：解压新包覆盖（保留 data/），重启服务
sudo systemctl restart qqmusic-relay
```

`data/` 是唯一需要持久化的目录（含凭证，注意权限与备份）。
