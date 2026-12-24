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
- **命名约定**：除标准入口（`README.md`、`AGENTS.md`、`CONTEXT.md`）外，`docs/` 下的文档统一使用中文文件名；架构决策记录保留编号前缀 `docs/adr/NNNN-中文主题.md`。
- **长期文档**：架构设计、表结构、接口规范、设计标准留在 `docs/` 根目录。接口、架构或配置变更时同步更新对应文档。
- **当日方案与阶段报告**：新需求设计、历史计划、评测报告与独立任务收尾方案归档至 `docs/YYYYMMDD/`，不散落到仓库根目录。
- **多代理协作**：并行调度子代理前先对齐 `CONTEXT.md`、`docs/adr/` 与现有实现，避免重复或冲突改动。

## 核心文档速查
- 领域词汇与业务口径：[CONTEXT.md](../CONTEXT.md)
- 项目总览与开发计划：[项目总览与运行链路.md](项目总览与运行链路.md)、[统一开发计划.md](统一开发计划.md)
- 业务工作流与设施运营：[收货巡检与到期待办.md](收货巡检与到期待办.md)、[企业功能验收规范.md](企业功能验收规范.md)、[消防设施停用与恢复.md](消防设施停用与恢复.md)
- 权限、法规与合规大屏：[业务授权与系统权限.md](业务授权与系统权限.md)、[合规看板与风险报表.md](合规看板与风险报表.md)、[消防法规检索.md](消防法规检索.md)、[大厅公开展示与数据投影.md](大厅公开展示与数据投影.md)、[三维模型资产与场景发布.md](三维模型资产与场景发布.md)
- 前端与页面规范：[后台页面设计与验收规格.md](后台页面设计与验收规格.md)、[前端设计规范.md](前端设计规范.md)、[大厅大屏三维联动交互方案.md](大厅大屏三维联动交互方案.md)
- 验收与评测：[系统验收手册.md](系统验收手册.md)、[Agent评测与性能采样.md](Agent评测与性能采样.md)、[现行规划验收记录.md](现行规划验收记录.md)
- 历史方案与阶段报告归档（`docs/YYYYMMDD/`）：
  - `20261203/`：[消防安全运营平台路线图.md](20261203/消防安全运营平台路线图.md)、[重构后验收与修复计划.md](20261203/重构后验收与修复计划.md)、[前端重构实施计划.md](20261203/前端重构实施计划.md)、[消防安全大屏与后台工作台建设计划.md](20261203/消防安全大屏与后台工作台建设计划.md)
  - `20261208/`：[阶段C1-Agent评测实测报告.md](20261208/阶段C1-Agent评测实测报告.md)、[阶段C1-评测评分明细.json](20261208/阶段C1-评测评分明细.json)、[阶段C2-端到端验收与性能压测报告.md](20261208/阶段C2-端到端验收与性能压测报告.md)、[阶段D1-三端设计审计与语义Token规范.md](20261208/阶段D1-三端设计审计与语义Token规范.md)
  - `20261214/`：[Agent模块深度审查报告.md](20261214/Agent模块深度审查报告.md)
- 关键架构决策（`docs/adr/`）：
  - `0003` 器材个体替代数量库存 / `0005` 不可逆操作强制审批 / `0006` 统一 PostgreSQL
  - `0011` 业务写操作授权 / `0013` 设施状态与审批分离 / `0014` 停用审批与证据包版本化
  - `0015` 部门任职授权模型 / `0016` 系统管理实时生效授权 / `0017` 公共大屏投影 / `0018` `admin-vben` 与片区导航
