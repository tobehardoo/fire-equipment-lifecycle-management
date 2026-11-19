# 混合部署手册（数据库 + 沙箱上云，应用留本地）

面向阿里云 99 元/年 ECS（2 核 2G / 3M 固定带宽）。本地保留 FastAPI、Java 后端、MCP、
异步 Agent 与前端开发服务；云主机只承载 PostgreSQL 与 OpenSandbox。决策记录见
`docs/adr/0008-hybrid-cloud-topology.md`，全栈上云的替代方案见 `../DEPLOY.md`。

## 1. 架构与端口

```
本地开发机                                阿里云 2C2G
┌─────────────────────────────┐          ┌──────────────────────────┐
│ start_web.py                │          │ postgres 容器  :5432 ←──┼── 三个库
│  ├─ FastAPI    :18000 ──────┼─ 公网 ──→ │                          │
│  ├─ java       :18080 ──────┼─ 公网 ──→ │ OpenSandbox    :18083 ←──┼── systemd 宿主机进程
│  ├─ mcp        :18081       │          │   └─ 沙箱容器（按需创建）│
│  ├─ async-agent:18082 ──────┼─ 公网 ──→ │                          │
│  └─ 前端 dev   :4000/4001   │          │                          │
└─────────────────────────────┘          └──────────────────────────┘
```

| 组件 | 位置 | 监听 | 对外 | 说明 |
|---|---|---|---|---|
| postgres 容器 | 云 | 5432 | **是（限来源 IP）** | 三库：`fire_safety_db`、`langgraph_db`、`myagent_auth` |
| OpenSandbox 服务端 | 云（宿主机进程） | 18083 | **是（限来源 IP + API key）** | systemd 托管，按需创建沙箱容器 |
| 全部应用服务 | 本地 | — | 否 | 经公网连云上的 5432 与 18083 |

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

自签证书已由 install.sh 生成在 `/opt/firesafety/certs/`，本地连接统一用
`sslmode=require`（加密传输、不验证证书身份）。要升级到 `verify-full` 需把
`server.crt` 复制回本地并在连接串里指定 `sslrootcert`，演示阶段无必要。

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
docker build -t myagent-sandbox:1 sandbox   # 需先上传 sandbox/ 目录
```

## 5. 本地接线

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
| 沙箱创建失败 | `journalctl -u opensandbox`；云上是否有 `myagent-sandbox:1` 镜像 |
| Java 起来但连的是 localhost | `.env` 是否在仓库根目录；start_web.py 是否有 `load_dotenv`（本次已加） |
| OOM / 卡顿 | `free -m` 看是否吃满；确认预热已关；`docker stats` 找大头 |
