# 消防器材系统验收手册

## 准备演示环境

1. 建一套使用独立 PostgreSQL 数据卷的演示环境。按[部署手册](../deploy/DEPLOY.md)构建两个前端和 Java 服务，第一次启动时设置 `INSERT_SAMPLE_DATA=true`。初始化后恢复为 `false`。到期档位的脚本断言使用当日初始化的种子数据。
2. 通过同源入口访问 Agent `/`、后台 `/admin/`、认证 `/auth` 和业务接口 `/api`。`FIRESAFETY_QA_BASE_URL` 默认是 `http://127.0.0.1`。如果演示代理另设端口，设置为对应的入口地址。业务写入脚本要求本机入口。
3. 在使用演示认证库配置的 Python 环境里，创建独立的数字认证账号并分别绑定业务人员 `admin`、`inspect01` 和 `buyer01`。演示 Agent 调拨时另准备一个绑定到 `safety01` 的安全员账号。业务人员的用户名用于绑定，登录使用创建的数字账号和对应密码。

```powershell
$env:PYTHONPATH = "src"
python -m api.bind_business_account 12345678 safety01 --create
```

将示例账号及用户名换成核验过的值。已有认证账号省略 `--create`。应用已容器化时，可在同一部署的 `api` 容器运行该命令。Cookie 登录需要在绑定后重新进行。Agent 只读回归另用经 `/auth/captcha` 和 `/auth/register` 注册的未绑定账号。

## 采购和巡检业务验收

在启动测试的终端设置 `FIRESAFETY_QA_ADMIN_ACCOUNT`、`FIRESAFETY_QA_INSPECTOR_ACCOUNT`、`FIRESAFETY_QA_PURCHASER_ACCOUNT` 及对应的 `_PASSWORD` 变量。通过本机入口确认服务连接的是可丢弃的演示库后运行下列命令。脚本会创建采购申请、采购单、两台器材及巡检记录。

```powershell
$env:FIRESAFETY_QA_ALLOW_WRITES = "isolated-demo-db"
python -B tests/e2e_business_review.py
```

- **采购入库。** 采购员发起两台采购申请，管理员批准，采购员转单并按采购明细登记实际生产日期。确认重复转单返回同一单，两个并发入库请求只成功一次，生成两个不同编号。打开台账核对采购单关联、生产日期、报废期限及「生成器材」「入库」履历，再将一台器材启用到点位。匿名审批应返回 HTTP 401，巡检员审批应返回 HTTP 403。
- **到期巡检。** 管理员执行一次到期扫描，后台待办应显示超期以及 `7`、`15`、`30` 天三个档位。再次扫描应保留原待办编号。巡检员在 `FE-2026-0001` 的待办行选择「记录巡检」，填「正常」并提交。确认该待办标记为已处理、记录了巡检员，台账出现「巡检」履历并推进下次日期。再次提交同一待办应被拒绝。

首次可用脚本记录 HTTP 和状态断言，再在新演示数据上用界面复演。脚本已处理的 `FE-2026-0001` 会推进日期，完整复跑要使用重新初始化的独立演示库。

## Agent 流式、产物与审批验收

部署环境需要可用的模型、MCP 和 OpenSandbox。为 Agent 专用账号设置 `FIRESAFETY_QA_AGENT_ACCOUNT`、`FIRESAFETY_QA_AGENT_PASSWORD`。同时提供不同的 `FIRESAFETY_QA_OTHER_ACCOUNT`、`FIRESAFETY_QA_OTHER_PASSWORD` 可验收两个账号之间的会话和异步任务隔离。脚本走真实 Cookie 会话，执行补充信息中断、嵌套中断恢复和合成数据图表任务。

```powershell
python -B tests/e2e_project_review.py
```

要展示 **Agent 提议 → 人工拒绝／放行 → 履历和审计**，使用已启用器材和绑定的安全员账号。请 Agent 把一台器材调拨到另一个点位，先在审批面板拒绝，核对点位和履历。用同一器材再提议调拨，本次批准，核对点位变更和恰好一条「调拨」履历。以会话编号在独立业务库的 `audit_log` 查询本次成功写入，核对发起人、审批人、工具、会话和工具调用。图表任务完成后打开结果链接，刷新会话后检查入口能否恢复。

这两份脚本需显式运行，不属于常规 `unittest discover`。记录验收日期、Git 提交、账号角色和 `PASS` 输出。项目的数据库、MCP 和 OpenSandbox 运行时验证以对应环境中的实际结果为准。

## 合规看板、法规与报告预填

- 在合规看板切换点位、型号和风险，记录快照日期与汇总数量。点击一条器材编号，核对下钻列表与台账详情。
- 向 Agent 提问收录的法规条文时，核对原发布机构、条款与出处。再询问语料库范围外的问题，检查是否返回资料不足。 [法规语料说明](../docs/REGULATION_SEARCH.md)
- 在一条巡检待办中选择「记录巡检」，上传明确标注当前器材编号和结论的报告。文件限 2 MB，PDF 限 12 页且需文本层，TXT 使用 UTF-8。提取时报告文字会发给配置的模型，预填接口仅返回草稿，不持久化文件。核对摘录并点击「采用草稿」，最后通过「提交巡检」写入业务记录。可选用错误编号或相互矛盾的结论验证空草稿。

```text
器材编号 FE-2026-0001
巡检结论：异常
压力表指针处于红区。
```

命令 `mvn -f java-backend/pom.xml test` 在可用 Docker 中还会运行临时 PostgreSQL 测试，覆盖并发收货、重复扫描和巡检待办闭合。评测集验收和实测说明见 [Agent 评测](EVALUATION.md)。
