# 单台 2C4G 轻量云主机承载全栈，沙箱服务端以宿主机进程外置

系统需要一台公网可达的运行环境，用于毕业设计演示与简历作品集链接。候选是阿里云 99 元 2C2G ECS 与腾讯云 188 元 2C4G 轻量应用服务器，选择后者，并因此重新划分部署边界。

## 规格由内存预算决定

持久化统一到 PostgreSQL 之后（见 ADR 0006：认证库、业务库、LangGraph 状态库分属同一实例的三个 database），栈内常驻内存估算为：操作系统与 sshd 约 160M、PostgreSQL 约 300M、Java 后端 590M（堆 384M）、FastAPI 与主 Agent 约 380M、MCP 服务约 130M、异步 Agent Protocol 约 350M、Nginx 25M、dockerd 与 containerd 约 110M，合计约 2.05G。

2G 机型下该数字已超过可用内存，OOM Killer 按 `oom_score` 选择目标，RSS 最大的 Java 进程会最先被终止，表现为"对话进行中后端消失"。4G 机型下同一组服务占用约 53%，叠加单个沙箱容器的 500–700M 峰值后不超过 72%，仍有余量。

188 元与 99 元的差额是 89 元，对应的是不必再做破坏性裁剪：Java 堆可以留在 384M 而非压到 256M，异步 Agent Protocol 可以常驻而不必按需启停。以上数值为估算，实测以部署后 `docker stats` 与 `free -m` 为准。

## 六条相关取舍

1. **应用全部容器化**。`docs/REBUILD_PLAN.md` 的 P4 验收标准要求"空机器 `docker compose up` 可用"，非容器化直接放弃该验收项。容器化同时消除了本地与云端的环境差异，这一点尤其重要——`start_web.py` 是纯开发态启动器（`mvn spring-boot:run`、`npm run dev`、`langgraph_cli dev`），生产环境无法复用。

2. **OpenSandbox 服务端不进 compose，以宿主机进程加 systemd 托管**。它需要直接操作宿主机的 Docker daemon 来创建沙箱容器；将其容器化必须挂载 `/var/run/docker.sock`，等同于赋予容器宿主机 root 权限。项目文档已将其定位为"独立准备的外部依赖，不由启动器托管"，保持该边界有利于故障定位。

3. **镜像在云端构建，不做镜像分发**。Python 侧依赖（deepagents、langchain、langgraph、langgraph-cli）构建出的镜像约 1.5G，经 5M 公网带宽分发需要数十分钟。云端构建只需上传数 MB 源码，`pip` 走入方向流量；分层缓存之后，日常改代码仅重建 `COPY src` 这一层。容器镜像服务（TCR）降级为多机部署时的可选项。

4. **前端由 Nginx 托管，不由 FastAPI 托管**。FastAPI 已具备挂载 `frontend/dist` 的能力，但把静态资源交给 Python 进程会挤占其单 worker 的处理能力，也失去 gzip 与缓存头控制。

5. **不启用域名与备案，暂以 IP 访问**。备案需要 7–20 个工作日，当前不构成阻塞。前端所有请求已使用相对路径（`/chat`、`/auth`、`/history`、`/async-tasks`、`/visualizations`、`/analysis`），Nginx 反向代理这六个前缀即可，将来接入域名与 HTTPS 无需重新构建前端。代价是当前只能以 HTTP 提供服务，因为证书无法签发至 IP 地址。

6. **固定单 worker 部署**。`src/api/agent_loader.py` 明确说明会话写操作的互斥仅在单进程内有效，因此 uvicorn 固定 `--workers 1`，不具备水平扩展能力。该限制与 ADR 0002 的千人以内定位相容。

## Considered Options

阿里云 99 元 2C2G ECS 具备不限流量与完整 VPC 能力，但内存不足以容纳全栈。腾讯云 99 元 2C2G 轻量在内存上同样不足，且缺少自定义 VPC、存在 300GB 月流量上限与超额计费，同价位无优势。双机拆分（应用机加数据库机）可降低单机压力，但引入跨机查询延迟与两套运维，且 99 元档限购一台，第二台需 188 元起步。改用托管数据库可省下 300M，但轻量应用服务器不支持自定义 VPC，无法内网接入同账号 RDS。

## Consequences

代价是每月约 15.7 元的固定支出，以及单机故障即全站不可用——没有冗余，答辩之前必须验证过快照恢复确实可用。

收益是"全栈同机"使沙箱服务只监听 `127.0.0.1:18083`，不需要暴露任何公网端口，也就不需要 Tailscale 组网、artifact 签名 URL 或跨公网传输检验报告这一整套跨机通信方案。沙箱是这个系统中唯一处理不可信输入的执行面（Agent 生成的代码、上传的 PDF），把它与业务进程置于同一台受控主机、且不开放入站端口，比分散到两台机器更易于论证其隔离边界。
