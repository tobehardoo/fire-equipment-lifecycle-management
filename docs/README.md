# 项目文档与常用命令索引

## 技术栈与目录映射
- `java-backend/`：Spring Boot ERP 后端，PostgreSQL 持久化，初始化与增量 SQL 位于 `java-backend/src/main/resources/db/` 并由 `com.firesafety.init.DatabaseInitializer` 注册。
- `src/`：FastAPI + DeepAgents / LangGraph 智能体与 MCP 层，集成 OpenSandbox 执行环境；Python 单元测试位于 `tests/`。
- `admin-vben/`：管理后台（Vue Vben Admin v5），认证 store ID 为 `vben-auth`。
- `frontend/`：Vue 3 工作区，承载 Agent 对话端（`@fe/agent`）、大厅大屏（`@fe/display`）并代理 `admin-vben` 脚本。

## 常用命令

```bash
# Java 后端编译与测试
mvn -f java-backend/pom.xml -DskipTests compile
mvn -f java-backend/pom.xml test

# Python 单元测试
PYTHONPATH=src python -m unittest discover -s tests -p "test_*.py"

# 前端开发服务（frontend/ 代理三端）
cd frontend && npm run dev:admin      # 后台管理（Vben v5），http://127.0.0.1:4001/admin/
cd frontend && npm run dev:agent      # Agent 对话端，http://127.0.0.1:4100
cd frontend && npm run dev:display    # 大厅大屏，http://127.0.0.1:4200/display/

# 前端测试、类型检查与构建
cd frontend && npm run test:admin     # 后台单测（含 admin-vben vitest）
cd frontend && npm run test:agent     # Agent 对话端 vitest
cd frontend && npm run test:display   # 大屏 vitest
cd frontend && npm run typecheck:admin
cd frontend && npm run typecheck:agent
cd frontend && npm run typecheck:display
cd frontend && npm run build:admin    # 构建 Vben v5 后台
cd frontend && npm test && npm run build

# 启动全部本地服务
.\.venv\Scripts\python.exe .\start_web.py
```

## 文档归档规范
- **长期文档**：架构设计、表结构、接口规范、设计标准留在 `docs/` 根目录；架构决策记录留在 `docs/adr/NNNN-*.md`。接口、架构或配置变更时同步更新对应文档。
- **当日方案**：新需求设计与独立任务收尾方案归档至 `docs/YYYYMMDD/`，不散落到仓库根目录。
- **多代理协作**：并行调度子代理前先对齐 `CONTEXT.md`、`docs/adr/` 与现有实现，避免重复或冲突改动。

## 核心文档速查
- 领域词汇与业务口径：[CONTEXT.md](../CONTEXT.md)
- 项目总览与开发计划：`docs/PROJECT_DOCUMENTATION.md`、`docs/DEVELOPMENT_PLAN.md`
- 业务工作流与设施运营：`docs/ERP_WORKFLOWS.md`、`docs/ENTERPRISE_WORKFLOWS.md`、`docs/FACILITY_OPERATIONS.md`
- 权限与合规大屏：`docs/SYSTEM_ACCESS.md`、`docs/COMPLIANCE_DASHBOARD.md`、`docs/PUBLIC_DISPLAY.md`
- 前端与页面规范：`docs/ADMIN_PAGE_SPEC.md`、`docs/FRONTEND_DESIGN_STANDARD.md`、`docs/DISPLAY_INTERACTIVE_DESIGN.md`
- 验收与评测：`docs/ACCEPTANCE_RUNBOOK.md`、`docs/EVALUATION.md`
- 关键架构决策（`docs/adr/`）：
  - `0003` 器材个体替代数量库存 / `0005` 不可逆操作强制审批 / `0006` 统一 PostgreSQL
  - `0011` 业务写操作授权 / `0013` 设施状态与审批分离 / `0014` 停用审批与证据包版本化
  - `0015` 部门任职授权模型 / `0016` 系统管理实时生效授权 / `0017` 公共大屏投影 / `0018` `admin-vben` 与片区导航
