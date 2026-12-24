# 云部署手册（全栈上云）

> **当前采用的是混合拓扑**（数据库与沙箱在阿里云、应用留本地），见 `hybrid/DEPLOY.md` 与 ADR 0008。
> 本手册描述的全栈上云方案保留为前端重构完成后的升级路径。

面向单台腾讯云轻量应用服务器（2 核 4G / 5M / 60G SSD，Ubuntu 24.04 LTS）的全栈部署说明。相关取舍记录在 `docs/adr/0007-单台2C4G轻量云主机全栈部署拓扑.md`。

## 1. 架构与端口

全部业务服务跑在同一台主机、同一个 Compose 项目内；OpenSandbox 服务端以宿主机进程单独托管。

| 组件 | 监听 | 是否对外 | 说明 |
|---|---|---|---|
| Nginx | `0.0.0.0:80` | **是（唯一入口）** | 静态前端 + 反向代理六个 API 前缀 |
| api（FastAPI） | 容器内 18000 | 否 | 对话、SSE、认证、历史；固定单 worker |
| java-backend | 容器内 18080 | 否 | 业务 REST API |
| mcp | 容器内 18081 | 否 | Java ERP 的 MCP 适配 |
| async-agent | 容器内 18082 | 否 | 异步子 Agent（LangGraph） |
| postgres | 容器内 5432 | 否 | 三库共用一个实例 |
| OpenSandbox | 宿主机 `127.0.0.1:18083` | 否 | systemd 托管，不进 Compose |

三个 database：`fire_safety_db`（业务）、`langgraph_db`（Store 与 Checkpointer）、`myagent_auth`（认证）。`fire_safety_db` 由 `POSTGRES_DB` 创建，另两个由 `init/00-databases.sql` 创建，仅在该数据目录首次初始化时执行一次。

**安全组只放行 22 与 80。** 若把 18000/18080/18081/18082/18083 任一端口暴露到公网，等于把代码执行面或未鉴权接口直接开放给扫描器。

## 2. 购买与初始配置

1. 腾讯云轻量应用服务器，镜像选 **Ubuntu 24.04 LTS**，套餐 2 核 4G（5M / 60G / 500GB 月流量）
2. 控制台 → 防火墙：放行 `22`（来源建议填你的出口 IP）、放行 `80`
3. 记录公网 IP

若后续绑定域名，境内节点需先完成 ICP 备案（7–20 个工作日）。在此之前只能用 `http://<公网IP>/` 访问，且无法启用 HTTPS——证书不能签发给 IP。

## 3. 首次部署

全程在本地仓库根目录执行。

### 3.1 初始化主机环境

```bash
scp deploy/install.sh root@<IP>:/tmp/
ssh root@<IP> 'bash /tmp/install.sh'
```

脚本做的事（幂等，可重复执行）：安装 Docker 与 compose 插件（走腾讯云内网源）、写入带日志上限的 `daemon.json`、创建 2G swap、设时区为 `Asia/Shanghai`、建 `/opt/firesafety`。

### 3.2 准备 .env

`.env` **只在首次部署时手工上传一次**，之后不随代码更新，避免覆盖线上修改过的值。

```bash
ssh root@<IP> 'mkdir -p /opt/firesafety/deploy'
scp deploy/.env.example root@<IP>:/opt/firesafety/deploy/.env
ssh root@<IP> 'chmod 600 /opt/firesafety/deploy/.env'
```

然后 `ssh root@<IP> 'vi /opt/firesafety/deploy/.env'` 填入：

- `POSTGRES_PASSWORD`（自行生成，可 `openssl rand -base64 24`）
- `FIRESAFETY_MCP_TOKEN`（生成独立随机密钥，只供应用容器内部使用）
- `OPEN_SANDBOX_API_KEY`（先在 3.4 生成）
- `PUBLIC_DISPLAY_SAMPLE_ENABLED` 默认 `false`；只有审定全部楼栋名称可公开后才能设为 `true`。模型场景发布功能完成前，不应把示例楼栋列表视作已发布内容。

`DEEPSEEK_*` 与 `MODELSCOPE_*` 可用作部署默认值。应用启动后，管理员可登录 Agent，在「API 设置」填写 DeepSeek API Key 和模型名称，并按需配置搜索、图表 MCP 的地址和魔搭令牌。设置页可独立测试连接，读取时只返回凭据是否已配置。部署管理员如果在页面更新配置，请将 `runtime` 卷内的 `agent-connection-settings.json` 与部署 `.env` 一样作为凭据文件保护。

### 3.3 构建并启动

```bash
./deploy/deploy.sh root@<IP>
```

脚本构建三个前端和 Java JAR，将应用和 `sandbox/` 打包上传，在远端校验 Compose 配置后构建并等待服务就绪。PostgreSQL 使用 TCP 探针，异步 Agent 等待 MCP 监听，Nginx 等待 FastAPI 探针成功。探针通过后仍需按第 3.5 节验证业务入口。

Nginx 按路径前缀分流。`/` 提供 Agent 应用，`/admin/` 提供后台管理应用（ADR 0009），`/display/` 提供匿名大厅大屏；`/api` 转到 Java 18080，`/auth`、`/chat`、`/agent-settings` 等转到 FastAPI 18000。大屏只请求 `/api/public-display/scene` 和 `/api/public-display/metrics`，上线前需按 [公开数据边界](../docs/前端与大屏/2026/2026-12/2026-12-13/大厅公开展示与数据投影.md) 检查。

异步 Agent 和 FastAPI 通过同一个 `runtime` 卷交付图表。打开或下载图表需要原会话所属账号的登录 Cookie。升级前生成且没有任务归属的图表会显示过期占位，可在原会话中重新生成。

首次构建在服务器上执行，Python 依赖安装约 8–15 分钟（走腾讯云 PyPI 镜像）。之后改代码只重建 `COPY src` 那一层，约 1–2 分钟。

### 3.4 安装 OpenSandbox 服务端

沙箱服务端在仓库之外，需要单独部署。它直接操作宿主机的 Docker daemon 创建沙箱容器，因此**以宿主机进程运行，不放进 Compose**。

**a. 构建沙箱运行镜像（必须在宿主机的 Docker 中构建）**

```bash
cd /opt/firesafety
docker build -t firesafety-sandbox:1 sandbox
```

镜像基于 `python:3.12` 并安装 Go、无头 JDK、Node.js，约 1.5G，首次构建 5–8 分钟。注意：在别处（例如本地电脑）构建同名镜像不会让这台主机的 Docker 看到它。

**b. 部署服务端**

服务端源码与你在本机 WSL 中使用的 `~/opensandbox/OpenSandbox` 相同，可从该目录复制或重新获取。

```bash
apt-get install -y git python3-venv
mkdir -p /opt/opensandbox
# 将 OpenSandbox 源码放到 /opt/opensandbox/OpenSandbox
cd /opt/opensandbox/OpenSandbox/server
python3 -m venv .venv
. .venv/bin/activate
pip install -e .
```

配置 `~/.sandbox.toml` 的 `[server]` 段，使其监听 `127.0.0.1:18083` 并设置与 `.env` 中 `OPEN_SANDBOX_API_KEY` 一致的凭据。可用以下命令检查当前配置：

```bash
grep -A5 '^\[server\]' ~/.sandbox.toml
```

**c. 交给 systemd 托管**

```bash
cat > /etc/systemd/system/opensandbox.service <<'UNIT'
[Unit]
Description=OpenSandbox Server
After=docker.service network-online.target
Requires=docker.service

[Service]
Type=simple
WorkingDirectory=/opt/opensandbox/OpenSandbox/server
Environment=PATH=/opt/opensandbox/OpenSandbox/server/.venv/bin:/usr/local/bin:/usr/bin:/bin
ExecStart=/opt/opensandbox/OpenSandbox/server/.venv/bin/opensandbox-server
Restart=on-failure
RestartSec=5s

[Install]
WantedBy=multi-user.target
UNIT

systemctl daemon-reload
systemctl enable --now opensandbox
systemctl status opensandbox --no-pager
```

**d. 验证**

```bash
ss -lntp | grep 18083        # 应只见 127.0.0.1:18083
docker images | grep firesafety-sandbox
```

然后在页面上发一句需要沙箱的诉求（例如让它列一下工作目录）。若返回"未配置 OPEN_SANDBOX_API_KEY"或连接超时，按第 7.6 节排查。

`deploy/compose.yml` 中 `OPEN_SANDBOX_PREWARM_ENABLED=false`，即不常驻预热沙箱以省下约 500M 内存。沙箱按首次请求创建，第一次响应会多几秒。

### 3.5 验证

```bash
ssh root@<IP> 'cd /opt/firesafety/deploy && docker compose ps'
curl -sI http://<IP>/ | head -1          # 期望 200
```

准备好 3.6 节的演示数据或正式业务人员后，在部署目录为已核验的人员创建并绑定数字账号。浏览器打开 `http://<IP>/admin/` 登录，再从同一主机名访问 Agent，发一句只读查询，例如「列出所有点位」。

```bash
docker compose exec api python -m api.bind_business_account 12345678 safety01 --create
```

把示例账号及业务用户名换成实际值。升级现有部署时，在重新部署前将新的 `FIRESAFETY_MCP_TOKEN` 补到远端 `.env`。

### 3.6 载入演示数据

仅首次需要。把 `.env` 中 `INSERT_SAMPLE_DATA` 改为 `true`，重启 java-backend：

```bash
ssh root@<IP> 'cd /opt/firesafety/deploy && docker compose up -d java-backend'
```

确认数据写入后**立刻改回 `false`** 并再次重启，否则每次重启都会重复插入。

## 4. 日常更新

```bash
./deploy/deploy.sh root@<IP>
```

只改前端时可以加 `--skip-build` 复用已有 jar：`./deploy/deploy.sh root@<IP> --skip-build`（需 `frontend/apps/agent/dist`、`frontend/apps/admin/dist` 与 `deploy/artifacts/app.jar` 已存在）。

## 5. 回滚

镜像带 `TAG`，回滚即换回旧标签：

1. 在 `.env` 中把 `TAG` 改回上一个值（例如 `20261119`）
2. `docker compose up -d`（不要加 `--build`）

Java 与 Python 镜像都遵循 `firesafety-api:${TAG}` / `firesafety-java:${TAG}` 命名。若从未打过标签（一直是 `local`），回滚只能依赖代码回退后重新构建。

数据库结构变更需要单独处理：本项目的 Java 侧靠 `DatabaseInitializer` 建表，不提供向下迁移脚本，涉及删列或改类型的变更前必须先做 5.1 的备份。

### 5.1 备份与恢复

每日备份（加到 root 的 crontab）：

```bash
mkdir -p /opt/firesafety/backup
cat >> /etc/cron.daily/firesafety-backup <<'SH'
#!/bin/sh
set -e
ts=$(date +%F)
docker exec $(docker ps -qf name=postgres) \
  pg_dumpall -U firesafety > /opt/firesafety/backup/all-$ts.sql
# 保留 7 天
find /opt/firesafety/backup -name 'all-*.sql' -mtime +7 -delete
SH
chmod +x /etc/cron.daily/firesafety-backup
```

恢复：

```bash
docker exec -i $(docker ps -qf name=postgres) \
  psql -U firesafety -d postgres < /opt/firesafety/backup/all-2026-11-19.sql
```

每周从云端拉一份到本地，避免主机故障时两头落空：

```bash
scp root@<IP>:/opt/firesafety/backup/all-$(date +%F).sql ./
```

腾讯云控制台的快照不能替代逻辑备份（快照无法跨实例选择性恢复），两者都留着。

## 6. 日志与监控

所有容器已配置 `json-file` 上限 10m×3，全局 `daemon.json` 同样设了兜底。查看日志：

```bash
cd /opt/firesafety/deploy
docker compose logs -f --tail=100 api
docker compose logs --since 30m java-backend
```

监控用控制台自带的免费监控（CPU / 内存 / 磁盘 / 流量），不必自建 Prometheus。另建议加一条每日健康报告：

```bash
cat >> /etc/cron.daily/firesafety-health <<'SH'
#!/bin/sh
{ date; free -m; df -h /; docker system df; } | \
  mail -s "firesafety $(hostname)" 你的邮箱@example.com
SH
chmod +x /etc/cron.daily/firesafety-health
```

需要在主机上配置 MTA（`apt-get install -y msmtp-mta` 或改用 Server 酱等 webhook）。

## 7. 故障排查

### 7.1 页面 502

```bash
docker compose ps          # api 是否 Up
docker compose logs --tail=80 api
```

`api` 起不来最常见的原因是 PostgreSQL 连不上或密钥缺失。`config.py` 使用 `load_dotenv(override=True)`，若容器内意外存在 `.env` 文件，它会覆盖 Compose 注入的变量——本项目镜像已用 `.dockerignore` 排除该文件，若你手工改过镜像需重新确认。

### 7.2 容器反复重启（疑似 OOM）

```bash
docker inspect -f '{{.State.OOMKilled}}' $(docker ps -aqf name=java-backend)
dmesg | grep -i -E 'killed process|out of memory'
```

若确认是内存，先看 `docker stats --no-stream`。Java 是最大消费者，可临时把 `JAVA_TOOL_OPTIONS` 的 `-Xmx` 降到 320m；根本解法是确认没有重复启动多个 Compose 项目实例。

### 7.3 磁盘写满

```bash
df -h /
docker system df
du -sh /var/lib/docker/containers/* | sort -h | tail
```

按顺序清理：`docker image prune -f`、旧的 `backup/all-*.sql`、`docker builder prune -f`。**不要**直接删 `pgdata` 卷。

### 7.4 数据库连接失败

```bash
docker exec -it $(docker ps -qf name=postgres) psql -U firesafety -d fire_safety_db -c '\l'
```

若 `langgraph_db` 或 `myagent_auth` 不存在，说明 `init/00-databases.sql` 没有执行——它只在数据目录为空时运行一次。手工补建：

```bash
docker exec -it $(docker ps -qf name=postgres) psql -U firesafety -d postgres \
  -c 'CREATE DATABASE langgraph_db;' -c 'CREATE DATABASE myagent_auth;'
```

### 7.5 SSE 不流式 / 卡住不返回

检查 Nginx 是否真的关掉了缓冲。本仓库的 `deploy/nginx/default.conf` 对六个 API 前缀设置了 `proxy_buffering off` 与 `X-Accel-Buffering no`。若你改动过配置，用

```bash
curl -N -X POST http://<IP>/chat/stream -H 'Content-Type: application/json' -d '{...}'
```

观察是否逐块返回。若一次性返回全部内容，说明缓冲仍开着。

另注意：`api` 必须单 worker，多 worker 会让会话写操作互斥失效（`agent_loader.py` 的注释已说明）。

### 7.6 沙箱不可用

```bash
systemctl status opensandbox --no-pager
ss -lntp | grep 18083
docker images | grep firesafety-sandbox
docker compose exec api sh -c 'getent hosts host.docker.internal'
```

四个常见原因：

1. 服务端没起 → `journalctl -u opensandbox -n 100`
2. 镜像不存在 → 回到 3.4a 在**本机** Docker 构建
3. 容器解析不到宿主机 → 确认 Compose 里有 `host.docker.internal:host-gateway` 映射（已配置）
4. `.env` 里的 `OPEN_SANDBOX_API_KEY` 与服务端 `~/.sandbox.toml` 不一致

### 7.7 登录后立即掉线

认证会话存在 `myagent_auth` 库。若该库被重建，之前签发的会话全部失效，重新注册或登录即可。cookie 是 HttpOnly + SameSite，用 IP 访问时不要混用 `http://IP` 与 `http://IP:80`（浏览器视为不同源）。

## 8. 已知限制

- **单机无冗余**：主机故障即全站不可用。答辩前请确认快照恢复流程真的走过一遍。
- **单 worker**：`agent_loader.py` 限制会话写操作互斥仅在单进程内有效，不能靠加 worker 扩容。
- **仅 HTTP**：未备案意味着没有域名，也就没有可信证书。SSE 在 HTTP 下工作正常，但浏览器会标记"不安全"。
- **OpenSandbox 镜像需在宿主机重建**：更换主机后必须重新 `docker build`，不能从别处拷贝镜像文件以外的捷径。
- **无 Java 健康检查端点**：项目未引入 actuator，Compose 只按容器进程状态判断，不探测业务可用性。
- **5M 带宽上限**：报告类文件下载受出方向带宽限制，5MB 的文件约需 13 秒。轻量套餐另有 500GB/月流量上限，超额按 0.8 元/GB 计费。
