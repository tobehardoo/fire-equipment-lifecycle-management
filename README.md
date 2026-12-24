# 消防器材全生命周期管理系统

面向园区与校园场景的**消防器材全生命周期合规管理与智能体态势平台**。系统围绕「**片区 — 楼栋 — 点位**」三级空间体系，打通器材从采购申请、审批下单、编号入库、点位配备、扫码巡检、缺陷整改、维保更换到报废处置的全流程闭环，并结合 **Vue Vben Admin v5** 管理后台、**2D 矢量态势大屏（融合智能助手与内嵌 ECharts）** 与 **LangGraph + MCP** 智能体平台，实现消防安全管理的规范化、可视化与智能化。

---

## 核心能力（当前现状）

### 1. 空间三级架构与动态区域视图
- 构建 `区域 (site_region) → 楼栋 (site_building) → 点位 (placement_location)` 三级空间模型。
- 后台侧边栏按区域（如 `东区`、`西区`）动态展开下级业务菜单（器材台账、点位配备、采购流程、巡检与整改、设施运行与停用、消防设施档案），支持在「空间架构管理」中维护区域与楼栋。

### 2. 器材全生命周期与四步采购工作台
- 每台器材自采购入库起获得唯一序列号，完整记录点位、状态机流转、巡检、维保与报废履历，内置乐观锁、幂等键与审计日志。
- **采购流程重构**：以「需求申请 → 审批 → 采购下单 → 分批入库」四步进度为主线，支持按楼栋/楼层筛选，并在保证资产可溯源的前提下支持**中途变更**（编辑待审/驳回申请、撤回已审批申请、未入库采购单改供应商或作废）。

### 3. 到期引擎、扫码巡检与合规看板
- **主动到期引擎**：按型号周期与 30 / 15 / 7 天三档时间窗自动扫描临期/超期风险并推送待办。
- **移动扫码与报告预填**：支持 390px 窄屏扫码巡检，支持上传 TXT 或含文本层 PDF 维保/巡检报告自动抽取草稿并人工确认提交。
- **图表下钻总览看板**：基于 Vben v5 与 ECharts 构建图表化总览看板，顶部提供按 RBAC 权限显隐的「**全生命周期工作台**」入口条（采购 → 台账 → 配备 → 巡检整改 → 维保 → 设施停用 → 设施档案），支持点击风险与配备柱状图直接下钻。

### 4. 消防设施运行与停用恢复
- 管理火灾自动报警系统、回路与保护区域拓扑；支持突发故障报修、计划停用多级审批、分区复验与证据包归档，详见 [消防设施停用与恢复验收](docs/业务与权限/2026/2026-11/2026-11-29/消防设施停用与恢复.md)。

### 5. 智能态势大屏与融合智能助手（`/display/`）
- 原独立智能助手前端（`@fe/agent` / `:4100`）已融合进公共大屏右侧抽屉（`AgentCopilotDrawer.vue`），大屏采用轻量 **2D 矢量态势图 + 楼层点位剖面 + 明暗主题切换**（不再依赖 3D 模型加载）。
- 支持**30 天合规趋势交互折线图**（`echarts/core`，按期率 / 配备缺口切换）、已绑定点位口径显式提示，以及智能助手**任务过程自动折叠、排队/打断控制、正文内嵌 ECharts 图表、会话归档与恢复**。

### 6. AI 智能体助手与受控沙箱（已并入 `/display/`）
- 基于 FastAPI + LangGraph + MCP 协议，自然语言检索台账风险、在途采购与法规依据（`GB 55036-2022` / `消防法`），发起需人机确认（HITL）的业务操作，并支持通过 OpenSandbox 异步生成值班简报。
- 后台「组织与系统管理 → **智能助手对话记录**」（仅管理员）支持跨用户筛选、查看工具调用详情、归档/恢复与彻底删除。

### 7. 部门任职 RBAC 与系统管理
- 基于「多角色 × 平级部门 × 多任职交集」的数据权限隔离模型（[ADR 0015](docs/adr/0015-按部门任职计算业务动作楼栋范围.md)；**片区 `region_id` 仅作组织与筛选，不是权限边界**），配套菜单树授权、数据字典、双库操作审计与 Agent 模型配置。

---

## 界面预览

### 智能态势大屏（暗色模式：2D 矢量沙盘 + 30 天合规趋势 + 口径显式提示）
![智能态势大屏暗色模式](docs/images/display-dark.png)

### 智能态势大屏（浅色模式 + 融合智能助手抽屉与值班简报）
![智能态势大屏浅色模式与智能助手抽屉](docs/images/display-agent-light.png)

### 管理后台总览看板（Vben v5 + 全生命周期工作台入口条 + ECharts 下钻）
![管理后台总览看板](docs/images/admin-overview.png)

### 管理后台：智能助手对话记录审计（跨用户查看 / 归档恢复 / 彻底删除）
![智能助手对话记录审计页](docs/images/admin-agent-conversations.png)

---

## 系统架构

```mermaid
flowchart LR
    Admin["后台管理 admin-vben (:4001)"] --> ERP["Spring Boot ERP (:18080)"]
    Admin --> Auth["FastAPI 对话与认证 (:18000)"]
    Display["智能态势大屏（含助手抽屉） (:4200)"] --> ERP
    Display --> Auth
    ERP --> Auth
    Auth --> MCP["Java ERP MCP (:18081)"]
    Auth --> Async["LangGraph Async Agent (:18082)"]
    Async --> MCP
    Async --> Sandbox["OpenSandbox (:18083)"]
    MCP --> ERP
    ERP --> PG[("PostgreSQL (:5432)")]
    ERP --> MinIO[("MinIO 对象存储 (:19000)")]
    Auth --> PG
```

### 仓库结构

| 目录 | 说明 |
| :--- | :--- |
| `admin-vben/` | 新一代企业后台管理端（基于官方 Vue Vben Admin v5 `@vben/web-antd`） |
| `frontend/` | Vue 3 工作区，包含融合智能助手的智能态势大屏（`@fe/display`）、共享包（`@shared`）及供 `admin-vben` 复用的少量 `@legacy-admin` 模块（已退役 `@fe/agent`、`@fe/scene3d` 与旧独立后台壳层） |
| `java-backend/` | Spring Boot 3 核心 ERP 业务后端，含器材、采购、巡检、设施、空间及 RBAC 模块与 SQL 脚本 |
| `src/` | Python 后端层：FastAPI 认证/对话网关（`api/`）、LangGraph 智能体（`agent/`）及 ERP MCP 适配服务（`mcp_server/`） |
| `eval/` | 80 条 Agent 能力评测集与评分运行器 |
| `deploy/` | 全栈与混合云 Docker Compose 部署手册及编排文件 |
| `docs/` | 架构决策（`adr/`）、接口与口径规范、验收手册与开发计划 |

---

## 快速启动（Windows 本地开发）

### 环境依赖
- **Java 17** + **Maven**
- **Python 3.12**（推荐使用 `uv` 管理 `.venv`）
- **Node.js 24** + **npm** + **pnpm**（`admin-vben/` 使用 `pnpm`）
- **PostgreSQL**（本地 Docker 容器 `fire-equipment-local-pg`）

### 1. 初始化依赖与环境变量

```powershell
# 1) 创建虚拟环境并安装 Python 依赖
uv venv --python 3.12 .venv
uv pip install --python .\.venv\Scripts\python.exe -r requirements.txt

# 2) 安装前端与 Vben 后台依赖
npm --prefix frontend ci
pnpm --dir admin-vben install

# 3) 配置环境变量（按本地 PG 与模型凭据填写 .env）
Copy-Item .env.example .env
```

### 2. 启动中间件与全部服务

```powershell
# 启动本地 PostgreSQL 容器
docker start fire-equipment-local-pg

# 一键启动全部本地服务（日志自动分文件落盘至 logs/，末尾固定展示核心端口）
.\.venv\Scripts\python.exe .\start_web.py
```

> 如需在控制台实时查看子服务完整日志，可追加 `--verbose` 参数。云端 OpenSandbox 与 MinIO 会在 `.env` 启用 `HYBRID_SSH_ENABLED=true` 时由 `start_web.py` 自动建立并守护 SSH 隧道。

### 核心端口速查

| 服务 | 默认地址 / 端口 | 说明 |
| :--- | :--- | :--- |
| **后台管理 (Admin)** | `http://127.0.0.1:4001/admin/` | Vue Vben Admin v5 管理端（含智能助手对话记录审计） |
| **智能态势大屏 (Display)** | `http://127.0.0.1:4200/display/` | 2D 矢量态势大屏 + 融合智能助手抽屉（原 `:4100` 已合并） |
| **FastAPI 对话与认证** | `127.0.0.1:18000` | Cookie 会话认证、对话流与配置接口 |
| **Java ERP 业务后端** | `127.0.0.1:18080` | 核心业务 REST API 与定时任务 |
| **Java ERP MCP 服务** | `127.0.0.1:18081/mcp` | 供智能体调用的 Streamable HTTP MCP |
| **Async Agent Protocol** | `127.0.0.1:18082` | LangGraph 异步子 Agent 执行引擎 |
| **PostgreSQL** | `127.0.0.1:5432` | 业务库 `fire_safety_db` / 认证库 `myagent_auth` / `langgraph_db` |

### 3. 绑定业务账号

演示环境默认内置业务用户 `admin`、`safety01`、`inspect01`、`buyer01`，可通过以下命令创建认证账号并绑定业务角色：

```powershell
$env:PYTHONPATH = "src"
.\.venv\Scripts\python.exe -m api.bind_business_account 12345678 safety01 --create
```

---

## 验证与测试

```powershell
# Java 后端编译与单元测试（Docker 可用时自动执行 Testcontainers PG 用例）
mvn -f java-backend/pom.xml test

# Python 离线单元测试
$env:PYTHONPATH = "src"
$env:PYTHON_DOTENV_DISABLED = "1"
.\.venv\Scripts\python.exe -B -m unittest discover -s tests -p "test_*.py"

# 前端测试与全量构建
cd frontend
npm test
npm run build
```

---

## 未来规划（Roadmap）

在当前已交付的全生命周期闭环与混合云基线之上，项目后续将沿以下方向持续演进：

1. **区域级数据隔离与 Vben v5 全面原生化**
   - 将所有区域菜单下挂载的业务视图（器材台账、点位配备、巡检整改、设施运行）全面深化为区域/楼栋上下文透传过滤，并逐步将复用的 `@legacy-admin` 视图完全原生重构为 Vben v5 组件。
2. **物联网监测与移动现场能力增强**
   - 接入水压/烟感/智能消火栓等 IoT 实时遥测告警，与现有「消防设施停用/故障」审批流联动；扩展移动端离线扫码巡检与现场拍照直传 MinIO 能力。
3. **智能体主动运维与自动化简报**
   - 从「被动问答」升级为「定时合规洞察」：结合到期扫描与巡检缺陷趋势，由异步 Agent 自动生成周度/月度消防合规报告与采购补货建议。
4. **工程化与生产安全加固**
   - 收敛本地开发便捷登录开关（生产环境强制禁用快捷密码与示例数据注入），完善 GitHub Actions 自动化构建与多环境容器化一键发布流水线。

---

## 相关文档

- [协作规范 (AGENTS.md)](AGENTS.md) · [领域词汇表 (CONTEXT.md)](CONTEXT.md)
- [业务接口与日期规则](docs/业务与权限/2026/2026-11/2026-11-21/收货巡检与到期待办.md) · [合规看板口径](docs/业务与权限/2026/2026-11/2026-11-21/合规看板与风险报表.md)
- [消防设施停用与恢复](docs/业务与权限/2026/2026-11/2026-11-29/消防设施停用与恢复.md) · [大厅大屏接口](docs/前端与大屏/2026/2026-12/2026-12-13/大厅公开展示与数据投影.md)
- [Agent 评测体系](docs/验收与评测/2026/2026-11/2026-11-21/Agent评测与性能采样.md) · [验收手册](docs/验收与评测/2026/2026-11/2026-11-21/系统验收手册.md)
- [全栈 Docker 部署](deploy/DEPLOY.md) · [混合云部署](deploy/hybrid/DEPLOY.md)
