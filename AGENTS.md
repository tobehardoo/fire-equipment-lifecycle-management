# AGENTS.md

本文件约束在本仓库中工作的 AI 编码代理，人工贡献者同样适用。

## 原则

- 动手前先读相关实现、`CONTEXT.md`（领域词汇）、`docs/adr/`（架构决策）与 `docs/` 下对应文档，确认影响范围；只改必要部分，不扩大范围、不过度设计，遵循既有架构与代码风格。
- 新增或修改代码补适量注释，说明「为什么」而非复述代码。

## 验证

- 行为变更须有对应测试并实际跑通；测试失败查根因，禁止删测试或降低验收标准。
- 未实际验证的工作不算完成；汇报时明确区分「已验证」与「未验证」（涉及数据库、OpenSandbox、MCP 或外部服务的未实测运行时行为，须标明「未运行时验证」）。
- 网页/前端验证默认走 `ego-browser` Skill：先加载该 Skill，再按其规范打开页面、取数据与截图，不直接用其他浏览器子代理。

## 文档与提交

- 接口、架构、配置变更同步更新 `docs/` 中对应文档；新需求与任务收尾在 `docs/YYYYMMDD/` 留一份当日方案，长期文档（架构、表设计、ADR、接口规范）留在 `docs/` 根目录或 `docs/adr/`。
- 每个独立任务单独提交一次 Git，提交信息写清改了什么；完成后简要汇报：改动内容、验证结果、Commit、遗留问题。

## 红线

- 未经授权不执行破坏性 Git 操作、不删除重要数据、不合并主分支、不部署生产。
- 密钥、账号、密码、`.env` 敏感配置与大体积安装介质/资源包一律不入库；本机环境私有脚本放仓库外。

## 项目约定

- **技术栈**：Spring Boot ERP 后端（`java-backend/`）、FastAPI + DeepAgents/LangGraph 智能体与 MCP 层（`src/`）、Vue 3 前端（后台 `admin-vben/`，对话端与大屏 `frontend/`）、OpenSandbox 执行环境。
- **数据库与权限**：统一使用 PostgreSQL，初始化与增量 SQL 维护在 `java-backend/src/main/resources/db/` 并通过 `DatabaseInitializer` 注册；涉及业务查询与变更须遵循 RBAC 与空间三级架构（区域—楼栋—点位）的数据隔离约束。
- **前端约定**：后台管理默认使用 `admin-vben/`（Vue Vben Admin v5），认证 Pinia store ID 保持 `vben-auth`（避免与复用旧模块 `@legacy-admin/stores/auth` 冲突），动态路由组件使用标准 `() => import(...)`。
- **并行协作**：多 agent 并行调度前先对齐 `docs/`、`CONTEXT.md` 与项目现状，避免重复或冲突方案。

## 常用命令

```bash
# Java 后端编译与测试
mvn -f java-backend/pom.xml -DskipTests compile
mvn -f java-backend/pom.xml test

# Python 单元测试
PYTHONPATH=src python -m unittest discover -s tests -p "test_*.py"

# 前端开发与构建（frontend/ 代理 admin-vben、agent、display）
cd frontend && npm run dev:admin      # 后台管理（Vben v5），http://127.0.0.1:4001/admin/
cd frontend && npm run build:admin    # 构建 Vben v5 后台
cd frontend && npm run dev:agent      # Agent 对话端，http://127.0.0.1:4100
cd frontend && npm run test:agent     # Agent vitest
cd frontend && npm run dev:display    # 大厅大屏，http://127.0.0.1:4200/display/
cd frontend && npm test && npm run build

# 启动全部本地服务
.\.venv\Scripts\python.exe .\start_web.py
```
