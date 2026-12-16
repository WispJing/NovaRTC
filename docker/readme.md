### 启动
```bash
docker compose up -d
```

### 桌面前端更新服务（Nginx）

在本目录执行 `docker compose up -d web-updates`，仅启动更新源。默认只读挂载同级前端仓库的 `../../NovaRTCWeb/web-distribution`，与 `yarn web:deploy` 共用目录；建议先用宿主发布账户创建该目录，保证该账户可写、容器可读。不要挂载项目根目录或密钥目录。

默认监听所有网卡 TCP 7011，仅允许可信局域网访问。可在本目录 `.env` 中设置 `WEB_UPDATES_BIND_IP=192.168.24.177`、`WEB_UPDATES_PORT=7011`、`WEB_UPDATES_DIR=...`（宿主机实际发布根目录，直接包含 `windows/`）。修改后重新执行启动命令。若端口已被占用，先停止冲突服务或更换端口并同步客户端配置。

首次发布前 `/windows/stable/latest.json` 返回 404 属正常现象。发布后从其他机器读取清单和 `/windows/stable/releases/1/web.zip`（替换实际序号），确认目录和写请求不可用。更新资源无需重启；变更 Nginx 配置后执行 `docker compose up -d --force-recreate web-updates`。

### 停止
```bash
docker compose down
```

### 变更 RocketMQ 配置后重建

```bash
docker compose up -d --force-recreate namesrv broker dashboard
```

### 重启单个服务

```bash
docker compose restart redis
```
