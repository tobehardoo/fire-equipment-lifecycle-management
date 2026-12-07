# 混合部署手册（本地 Docker PostgreSQL + 云端 OpenSandbox 与 MinIO）

面向阿里云 99 元/年 ECS（2 核 2G / 3M 固定带宽）。本地运行 PostgreSQL（Docker `fire-equipment-local-pg`）与 FastAPI、Java 后端、MCP、异步 Agent 及前端开发服务；云主机承载 OpenSandbox 与 MinIO 对象存储（通过 `start_web.py` 的 SSH 隧道按需转发 `18083` 与 `19000` -> `9000`）。决策记录见 `docs/adr/0008-hybrid-cloud-topology.md`，全栈上云的替代方案见 `../DEPLOY.md`。

## 1. 架构与端口

```
本地开发机                                阿里云 2C2G
┌─────────────────────────────┐          ┌──────────────────────────┐
│ Docker: fire-equipment-     │          │                          │
│         local-pg     :5432  │          │                          │
│ start_web.py                │          │                          │
│  ├─ FastAPI    :18000       │          │                          │
│  ├─ java       :18080 ──────┼─ SSH ───→ │ MinIO          :9000     │
│  ├─ mcp        :18081       │ (19000)  │   └─ 对象存储 firesafety-assets
│  ├─ async-agent:18082 ──────┼─ SSH ───→ │ OpenSandbox    :18083    │
│  └─ 前端 dev   :4001/4100/4200│ (18083)│   └─ 沙箱容器（按需创建）│
└─────────────────────────────┘          └──────────────────────────┘
```

| 组件 | 位置 | 监听 | 对外 | 说明 |
|---|---|---|---|---|
| postgres 容器 | 本地 Docker | 5432 | 否 | 三库：`fire_safety_db`、`langgraph_db`、`myagent_auth` |
| MinIO 容器 | 云（Docker） | 127.0.0.1:9000 / 9001 | **经 SSH 隧道转发至本地 19000** | 存储 `.glb`、图片与视频等大对象，桶名 `firesafety-assets` |
| OpenSandbox 服务端 | 云（宿主机进程） | 127.0.0.1:18083 | **经 SSH 隧道转发至本地 18083** | systemd 托管，按需创建沙箱容器 |
| 全部应用服务 | 本地 | — | 否 | 经本地 5432 与 SSH 隧道访问云端 9000/18083 |

## 2. 内存预算（为什么 2G 够了）

ADR 0007 否决 2G 机型的前提是全栈同机。混合拓扑把约 1.45G 的应用进程留在本地，
云侧常驻只有：OS 与 sshd 约 160M、dockerd 约 110M、PostgreSQL（已调参）约 250M、
OpenSandbox 服务端约 150M，合计约 670M；峰值再加单个沙箱容器 500–700M，约 1.35G，
在 2G + 2G swap 内安全。两个配套约束：

- **预热必须关闭**：本地 `.env` 设 `OPEN_SANDBOX_PREWARM_ENABLED=false`，
  否则常驻预热沙箱会把峰值变成常态。
- **并发沙箱只按一个用户估算**（单人演示场景）。多人同时触发代码执行会挤爆内存。

3M 带宽的影响：报告与图表文件为 KB–MB 级，经公网回传可接受；数据库查询增加
20–40ms 往返延迟，单条 MCP 工具调用链路多 2–3 次查询，演示无感知。

## 3. 云主机初始化

1. 阿里云轻量/ECS，镜像 Ubuntu 24.04 LTS
2. 控制台 → 防火墙，放行三条，**来源全部限制为你的出口 IP**（百度搜 IP 即得）：
   - `22/tcp`（SSH）
   - `5432/tcp`（Postgres）
   - `18083/tcp`（OpenSandbox）
3. 初始化环境并启动数据库：

```bash
scp deploy/hybrid/install.sh root@<IP>:/tmp/
ssh root@<IP> 'bash /tmp/install.sh'
scp -r deploy/hybrid root@<IP>:/opt/firesafety/deploy-hybrid
ssh root@<IP>
cd /opt/firesafety/deploy-hybrid
cp .env.example .env && vim .env        # 填强密码：openssl rand -base64 24
docker compose up -d
docker compose ps                        # healthy 即成
```

自签证书由 `install.sh` 生成在 `/opt/firesafety/certs/`。Compose 默认从部署目录的上一级
`certs/` 只读挂载证书，并在容器内为 PostgreSQL 用户准备权限为 `0600` 的私钥。已有证书放在
其他目录时，在云端 `.env` 用 `POSTGRES_CERT_DIR` 指定该目录的绝对路径。本地连接统一用
`sslmode=require`（加密传输、不验证证书身份）。要升级到 `verify-full` 需把
`server.crt` 复制回本地并在连接串里指定 `sslrootcert`，演示阶段无必要。

走 SSH 隧道时，在云端 `.env` 增加 `POSTGRES_PORT_BINDING=127.0.0.1:5432`，并在本机将
`15432` 转发至云端 `127.0.0.1:5432`。本地配置使用 `DB_HOST=127.0.0.1`、`DB_PORT=15432`、
`MYAGENT_AUTH_PG_HOST=127.0.0.1`、`MYAGENT_AUTH_PG_PORT=15432` 和 `PGSSLMODE=require`。
JDBC 地址改为 `jdbc:postgresql://127.0.0.1:15432/fire_safety_db?sslmode=require`。

## 4. OpenSandbox 服务端（云主机）

与全栈版步骤相同，唯一差异是**监听地址必须为 `0.0.0.0:18083`**（本地要经公网连入）：

```bash
apt-get install -y git python3-venv
mkdir -p /opt/opensandbox
# 将 OpenSandbox 源码放到 /opt/opensandbox/OpenSandbox（与本地 WSL 的 ~/opensandbox/OpenSandbox 相同）
cd /opt/opensandbox/OpenSandbox/server
python3 -m venv .venv && . .venv/bin/activate && pip install -e .
```

配置 `~/.sandbox.toml` 的 `[server]` 段：

```toml
[server]
host = "0.0.0.0"
port = 18083
api_key = "<与本地 .env 的 OPEN_SANDBOX_API_KEY 一致>"
```

systemd 单元沿用 `../DEPLOY.md` 的 `opensandbox.service` 原文，之后：

```bash
systemctl daemon-reload && systemctl enable --now opensandbox
ss -lntp | grep 18083          # 应见 0.0.0.0:18083
```

构建沙箱镜像（约 1.5G，首次 5–8 分钟，必须在云主机上构建）：

```bash
cd /opt/firesafety
docker build -t firesafety-sandbox:1 sandbox   # 需先上传 sandbox/ 目录
```

## 5. 本地接线

本地侧有两种运行方式，连接配置相同，任选其一。

### 5.1 开发模式：start_web.py

本地仓库根目录建 `.env`（模板见根目录 `.env.example`），然后照常 `python start_web.py`：

```ini
# 数据库（Python 侧：LangGraph 状态库 + 认证库）
DB_HOST=<云IP>
DB_SSLMODE=require
MYAGENT_AUTH_PG_HOST=<云IP>

# Java 业务库（start_web.py 经 load_dotenv 注入 os.environ，mvn 子进程继承）
SPRING_DATASOURCE_URL=jdbc:postgresql://<云IP>:5432/fire_safety_db?sslmode=require

# 沙箱
OPEN_SANDBOX_HOST=<云IP>
OPEN_SANDBOX_API_KEY=<与云上 ~/.sandbox.toml 一致>
OPEN_SANDBOX_PREWARM_ENABLED=false
```

Windows 原生开发也可以通过 SSH 隧道访问云端依赖。PostgreSQL 绑定与本地配置见第 3 节。
OpenSandbox Server 1.2.1 支持配置 `[docker] publish_host = "127.0.0.1"`。同时将
`[server] host` 设为 `127.0.0.1`，使服务端和动态沙箱端口均监听回环地址。

```bash
ssh -NT -o ExitOnForwardFailure=yes \
    -L 127.0.0.1:15432:127.0.0.1:5432 \
    -L 127.0.0.1:18083:127.0.0.1:18083 <用户名>@<云IP>
```

本地 `.env` 使用 `OPEN_SANDBOX_HOST=127.0.0.1`、`OPEN_SANDBOX_PORT=18083` 和
`OPEN_SANDBOX_USE_SERVER_PROXY=true`，使沙箱命令和文件操作都经服务端代理。通过隧道访问
`http://127.0.0.1:18083/health` 后，再创建短期沙箱验证命令和文件操作。

### 5.2 打包模式：应用容器化（local.yml）

把 Java 与三个 Python 服务打包进 Docker 在本地运行，连接同一云端。凭据与地址
统一放在 `deploy/hybrid/.env`（模板 `.env.example`），填写 `CLOUD_HOST` 并生成独立的内部密钥 `FIRESAFETY_MCP_TOKEN`。

```bash
# 1. 构建 jar 并构建镜像（Python 依赖层有缓存，日常只重建 jar 与 COPY 层）
./deploy/hybrid/local-build.sh

# 2. 启动本地应用栈（java-backend、mcp、async-agent、api）
docker compose -f deploy/hybrid/local.yml --env-file deploy/hybrid/.env up -d

# 3. 状态与日志
docker compose -f deploy/hybrid/local.yml ps
docker compose -f deploy/hybrid/local.yml logs -f --tail 50 api
```

本地构建固定读取 `deploy/hybrid/.env`。Compose 会等待 MCP 监听后再启动异步 Agent，并用 HTTP 探针检查异步服务和 FastAPI 的就绪状态。

要点：

- **端口只发布到 127.0.0.1**：api 在 `127.0.0.1:18000`、java 在 `127.0.0.1:18080`。
  前端 vite dev server（宿主机进程）的代理目标不变，照常访问。
- **服务间走容器网络**：MCP→Java、api→MCP/async-agent 都是 compose 内部名
  （`java-backend`、`mcp`、`async-agent`），不经公网；只有数据库与沙箱两路出公网。
- **图表走共享卷**：async-agent 写入图表，api 从同一个 `runtime` 卷读取。用原会话账号登录后可打开或下载。
- **Java 镜像构建需要 jar 先就位**（`deploy/artifacts/app.jar`），由
  `local-build.sh` 负责；改 Java 代码后重跑该脚本，改 Python 代码后只需
  `docker compose -f deploy/hybrid/local.yml build python-base` 再 `up -d`。
- 开发态调试（断点、热重载）用 5.1；演示与验证"打包产物可用"用 5.2。两者
  连接同一云库，**不要同时启动**——同一用户会话双写会产生冲突。

链路自查（全部应通）：

```bash
psql "postgresql://firesafety:<密码>@<云IP>:5432/fire_safety_db?sslmode=require" -c "select 1"
curl http://<云IP>:18083/ -H "Authorization: Bearer <key>"   # 或按服务端实际鉴权方式
```

## 6. 备份与日常

备份沿用 `../DEPLOY.md` 第 5.1 节的 `pg_dumpall` 方案（在云主机 cron 执行，每周
scp 回本地一份）。日志查看：

```bash
ssh root@<IP> 'docker logs --tail 100 firesafety-hybrid-postgres-1'
ssh root@<IP> 'journalctl -u opensandbox -n 100'
```

## 7. 故障排查

| 症状 | 排查 |
|---|---|
| 本地连库超时 | 防火墙来源 IP 是否填了你当前的出口 IP（家庭宽带 IP 会变） |
| `sslmode=require` 报错 | 确认容器启动参数含 `ssl=on` 且证书挂载正常 |
| 沙箱创建失败 | `journalctl -u opensandbox`；云上是否有 `firesafety-sandbox:1` 镜像 |
| Java 起来但连的是 localhost | `.env` 是否在仓库根目录；start_web.py 是否有 `load_dotenv`（本次已加） |
| OOM / 卡顿 | `free -m` 看是否吃满；确认预热已关；`docker stats` 找大头 |
