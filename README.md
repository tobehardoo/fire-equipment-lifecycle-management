# 消防器材全生命周期管理系统

每台器材从采购入库起取得独立编号，记录点位、状态、巡检、维保和报废履历。后台为安全员、采购员和巡检员提供日常操作。Agent 可以查询台账、发起待确认操作，以及在后台生成合规分析产物。

后台同时管理火灾自动报警系统、回路与保护区域。安全团队可处理突发故障、计划停用、分区复验和结案归档，并按楼栋查看影响与审批状态。[消防设施停用与恢复验收](docs/FACILITY_OPERATIONS.md)

合规看板支持按点位、型号和风险下钻到器材。巡检员可在待办中上传 TXT 或含文本层的 PDF，查看有原文依据的草稿并确认提交。 [看板统计口径](docs/COMPLIANCE_DASHBOARD.md)

```mermaid
flowchart LR
    Admin[Vue 后台] --> ERP[Spring Boot ERP]
    Admin --> Auth[FastAPI 会话认证]
    ERP --> Auth
    User[Vue 对话] --> API[FastAPI + LangGraph]
    API --> Auth
    API --> MCP[ERP MCP]
    API --> Async[异步合规分析]
    Async --> MCP
    Async --> Sandbox[OpenSandbox]
    MCP --> ERP
    ERP --> PG[(PostgreSQL)]
    API --> PG
```

## 启动

需要 Java 17、Maven、Python 3.12、Node.js 24、PostgreSQL。完整启动还需模型和 ModelScope MCP 凭据，以及用于 Agent 执行的 OpenSandbox。按部署手册创建 `fire_safety_db`、`myagent_auth`、`langgraph_db`，将根目录 `.env.example` 复制为 `.env` 并填写连接配置。演示库可用 `FIRESAFETY_INIT_INSERT_SAMPLE_DATA=true` 初始化。

Windows 本地运行：

```powershell
uv venv --python 3.12 .venv
uv pip install --python .\.venv\Scripts\python.exe -r requirements.txt
npm --prefix frontend ci
.\.venv\Scripts\python.exe .\start_web.py
```

后台默认为 `http://127.0.0.1:4001/admin/`，Agent 默认为 `http://127.0.0.1:4100/`。使用同一主机名打开两个入口以共享会话。以 Docker Compose 运行见 [全栈部署](deploy/DEPLOY.md) 和 [混合部署](deploy/hybrid/DEPLOY.md)。

统一启动脚本默认给 Java 业务接口的会话校验留出 30 秒读取时间，以适应经 SSH 隧道访问的认证库。可通过 `FIRESAFETY_AUTH_READ_TIMEOUT_SECONDS` 覆盖。单独启动 Java 时默认使用 4 秒。

FastAPI 每个进程分别为认证库和业务库维护连接池，每池预建 1 条连接，最多 4 条。业务接口仍逐次读取会话和角色。连接借出时会检查是否仍可用，失效连接由池替换。

## 绑定业务角色

运维核验人员身份后，通过下列命令创建数字认证账号并绑定业务人员。命令会交互读取密码。已有账号执行相同命令时省略 `--create`，绑定后重新登录即可。演示数据中的业务用户名为 `admin`、`safety01`、`inspect01`、`buyer01`。将示例账号和业务用户名换成核验过的值。

```powershell
$env:PYTHONPATH = "src"
.\.venv\Scripts\python.exe -m api.bind_business_account 12345678 safety01 --create
```

Compose 环境在 `api` 服务内执行同一模块。已有入库记录如果缺可靠的生产日期，应对照设备铭牌人工核验，再用于报废日期判断。 [业务接口及日期规则](docs/ERP_WORKFLOWS.md)

## 验证与演示

```powershell
mvn -f java-backend/pom.xml test
$env:PYTHONPATH = "src"
$env:DEEPSEEK_API_KEY = "offline-test"
$env:DEEPSEEK_BASE_URL = "http://127.0.0.1:1"
$env:PYTHON_DOTENV_DISABLED = "1"
.\.venv\Scripts\python.exe -B -m unittest discover -s tests -p "test_*.py"
npm --prefix frontend test
npm --prefix frontend run build
```

三条演示主线是采购入库、主动巡检和人工审批。联调脚本、演示数据要求与验收步骤见 [验收手册](docs/ACCEPTANCE_RUNBOOK.md)。 [重构验收计划](docs/REBUILD_ACCEPTANCE_PLAN.md) · [业务授权设计](docs/adr/0011-authorize-business-writes.md)

Java 测试中的 PostgreSQL 用例使用 Testcontainers 创建临时数据库。Docker 引擎不可用时，这些用例会跳过，其余 Maven 测试继续执行。离线 Agent 评测检查样例和评分逻辑，真实模型指标需要单独采集。 [Agent 评测](docs/EVALUATION.md) · [法规资料和出处](docs/REGULATION_SEARCH.md)
