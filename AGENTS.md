# AGENTS.md

本文件约束在本仓库中工作的 AI 编码代理，人工贡献者同样适用。

## 项目概览

消防器材全生命周期管理系统覆盖器材采购、巡检、维保、报废，以及消防设施停用与恢复。技术栈：Vue 3 前端、FastAPI 对话 API、DeepAgents/LangGraph Agent、Spring Boot ERP 后端、MCP 适配层、OpenSandbox 执行环境。

改动前建议先读：

- `CONTEXT.md`：领域词汇表，命名以它为准
- `docs/adr/`：已生效的架构决策，改这些地方前先看当时的取舍
- `doc/REBUILD_PLAN.md`：阶段计划与各阶段验收标准
- `doc/LOBBY_DISPLAY_AND_ADMIN_PLAN.md`：当前大厅大屏、模型管理与后台整合的实施顺序
- `doc/FRONTEND_DESIGN_STANDARD.md`：功能验收完成后的前端重设计目标；届时先读项目局部 skill `.agents/skills/apple-design/SKILL.md`。首次检出若缺少该文件，执行 `git submodule update --init .agents/skills/apple-design`

## 开发规范

- 修改代码前，先了解相关实现及影响范围，禁止无关修改和过度设计。
- 遵循项目已有架构、代码风格和开发规范。
- 每个独立的开发任务完成并通过必要验证后，创建对应的 Git Commit。
- 涉及行为变更时，编写或更新相关测试，交付前完成必要验证。
- 发现测试失败，必须定位原因，不得通过删除测试或降低验收标准掩盖问题。
- 复杂任务遵循已批准的设计和实施计划，不得擅自扩大开发范围。
- 修改涉及接口、架构或配置时，同步更新相关文档。
- 未经授权，不得执行破坏性 Git 操作、删除重要数据、合并主分支或部署生产环境。
- 任务完成后，简要报告修改内容、测试结果、Git Commit 和遗留问题。
- 未实际完成或验证的工作，不得宣称已经完成。

## 常用命令

```bash
# Java 后端编译
mvn -f java-backend/pom.xml -DskipTests compile

# Python 单元测试
PYTHONPATH=src python -m unittest discover -s tests -p "test_*.py"

# 前端测试与构建（三应用 monorepo）
cd frontend && npm test && npm run build

# 前端工作区（frontend/ 为 monorepo 根；大屏接口见 doc/PUBLIC_DISPLAY.md）
cd frontend && npm run dev:admin      # 后台管理，http://127.0.0.1:4001/admin/
cd frontend && npm run build:admin    # 构建到 apps/admin/dist
cd frontend && npm run typecheck:admin
cd frontend && npm run dev:agent      # Agent 应用，端口 4100（根路径）
cd frontend && npm run test:agent     # Agent 侧 vitest（SSE/流/中断/轮询/store）
cd frontend && npm run typecheck:agent
cd frontend && npm run dev:display    # 大厅大屏，http://127.0.0.1:4200/display/
cd frontend && npm run typecheck:display

# 启动全部本地服务（需项目虚拟环境）
.\.venv\Scripts\python.exe .\start_web.py
```

## 验证边界

- 单元测试与编译可通过命令自行验证；涉及数据库、OpenSandbox、MCP 的运行时行为必须在报告中标明「未运行时验证」，不得当作已验证。
