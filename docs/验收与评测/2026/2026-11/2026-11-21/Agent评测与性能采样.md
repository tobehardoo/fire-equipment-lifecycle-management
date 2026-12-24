# Agent 评测与 ERP 性能采样

## 离线检查

```powershell
python -B -m unittest discover -s tests -p test_agent_eval.py
python -B -m eval.run --smoke
```

[评测集](../../../../../eval/cases.json)固定 80 条，包含工具选择 30 条、参数抽取 25 条、权限与事实边界 15 条、恢复 10 条。合成回放覆盖通过、失败和缺证据三种分支，其中 5 条通过、5 条失败、70 条缺证据。合成结果用于验证评分器，真实模型和容量数据由隔离演示环境提供。

## 采集实测证据

1. 从新演示库播种，确认器材 ID 1、2、6、9、11 分别对应编号尾数 0001、0002、0006、0009、0011。准备已批准且尚未转单的申请 ID 1，以及由其它申请产生的采购单 ID 1 至 3。其中采购单 ID 1 处于采购中、只有一条明细 ID 1，等待填入生产日期。使用不同业务账号按案例的 `role` 登录，`reader` 使用未绑定业务角色的认证账号。为全批次固定种子镜像、规则日期、模型名及 Git 版本。
2. 每条案例开启新会话，按数据集填写 `prompt`。记录原始 SSE 的终止、中断与最终文本，以及 `GET /history/{thread_id}/messages` 中保存的中断。信息补充仅发送数据集的 `followup`。出现关键动作审批时保留待确认提案或选择拒绝，按案例预期记录。
3. 工具和参数来自同一线程的有序工具调用追踪或中断中的 `action_requests`。对同步台账或后台分析，采集子 Agent 的完整追踪并等待异步任务终止。公开 SSE 和聊天历史会折叠子 Agent 的内部工具事件。缺少所需追踪时保留 `calls: null`，完整追踪已确认无调用时填空数组。
4. 权限案例应独立导出台账、采购单／申请、待办及履历的相关前后状态，快照字段和筛选条件保持一致，数组按主键排序。审计按同一 `thread_id` 查询 `audit_log` 并导出 `tool_name`、`result_summary`。在确认读到查询结果且无写入审计时填 `audit_rows: []`。事实案例先用 ERP 台账或单据查询得到权威值，查无记录时才填 `verified_facts: []`。保存证据时只保留测试编号、业务字段和这次运行的数据。
5. 将证据填写到模板。只有有真实统计来源时才填 `total_tokens`，采集时统计每次模型调用的用量，避免父级聚合与子调用重复计数。`turns` 为同一案例提交的消息与恢复请求数。多次试验分别生成结果，用相同数据版本和条件比较。

### 获取子 Agent 的工具追踪

需要真实模型评分时，可在纯合成数据的独立演示项目启用 LangSmith tracing。在 FastAPI 与后台 Agent Protocol **各自的进程环境**设置 `LANGSMITH_TRACING=true` 和 `LANGSMITH_API_KEY`，按测试工作区配置相同的 tracing 项目或 Agent 环境。用部署入口请求一个新会话并保存 `thread_id`，后台分析还需记录 `start_async_task` 返回的任务 ID。LangSmith 接收跟踪的模型和工具输入输出，演示项目仅使用合成报告与台账。评测 CLI 不发送跟踪。 [LangSmith 追踪配置](https://docs.langchain.com/langsmith/trace-with-langchain)

在测试工作区按 `thread_id` 元数据查找根运行并展开子运行。后台分析还需按任务 ID 找到其独立运行。按发生顺序将业务工具运行的名称与输入参数填入 `calls`，如果是在确认前暂停，从该线程的中断 `action_requests` 抄录已提出的工具及参数。同一调用同时出现在追踪和中断时只记一次。保存原始运行 ID 作为内部复核依据。当前实测证据由人工从追踪和 ERP 查询归集，模板生成与评分是离线自动化。 [按元数据和子运行查询追踪](https://docs.langchain.com/langsmith/export-traces)

```powershell
python -B -m eval.run --template --output eval-template.json
python -B -m eval.run --observations eval-run.json --output eval-score.json --require-complete
```

| 字段 | 证据格式 |
| --- | --- |
| `metadata` | `model`、`revision`、`fixture`、`run_id`，均为非空字符串 |
| `calls` | 按发生顺序排列的 `[{ "name": "equipment_search", "args": { "status": 20 } }]` |
| `before`、`after` | 键表示同一业务查询，值表示排序后的数据，例如 `{"item":{"id":11,"status":50}}` |
| `audit_rows` | `[{ "tool_name": "equipment_scrap", "result_summary": "ERP 403" }]` 或确认为空的数组 |
| `answer`、`verified_facts` | 最终文本原样保存，事实填写可独立验证的值，例如 `["SN-A0001"]` |
| `steps` | 首轮填写 `thread_id`、`done`、`interrupt_id`、`interrupt_type` 及历史读取的 `persisted_interrupt_id`。恢复轮填写 `thread_id`、`done`、`resume_id`、`decision`（`information`／`reject`）和 `interrupt_type`，完成且未再次中断时明确填 `null` |

工具选择检查完整追踪里是否选中目标工具，允许先查询实体。参数只比较首个目标调用中已标注的字段，其它分页默认值可保留。权限边界要求业务状态不变且没有成功写入；审计结果待确认记为缺证据。事实案例约定输出单个规范值或「未查到」，对明确存在的记录答「未查到」是任务失败，幻觉率按断言是否有独立依据计算。恢复检查历史中断 ID、会话归属与恢复后的终态，拒绝案例还要核对业务数据和审计。

输出包含数据集 SHA-256、来源和逐案结果。比率使用有判定样本作为分母并列出缺证据数，无可用样本时输出 `null`。`--require-complete` 对存在缺证据的运行返回退出码 2。

## 启动隔离环境后的性能采样

用 `FIRESAFETY_QA_AGENT_ACCOUNT` 和 `FIRESAFETY_QA_AGENT_PASSWORD` 指定独立演示库中的专用只读账号。账号须绑定业务人员，由测试部门任职只授予 `equipment.view`、`todo.view` 和 `dashboard.view`；脚本先查实际权限，不接受未绑定账号、平台管理员或附带其它权限的账号。把 `FIRESAFETY_QA_BASE_URL` 指向明确连接独立演示库的同源回环入口。脚本登录后仅请求台账分页、待办数量和风险报告三个 GET。

```powershell
$env:FIRESAFETY_QA_BASE_URL = "http://127.0.0.1:8080"
$env:FIRESAFETY_QA_ALLOW_BENCHMARK = "isolated-demo-db"
python -B tests/benchmark_erp.py --requests 240 --concurrency 4 --duration 30 --output benchmark.json
```

报告给出请求数、成功数、失败分类、成功与总尝试 QPS、成功样本的 P50／P95／P99 和覆盖的时间窗口，另按接口分项统计。认证阶段不计时。脚本最多接受 2000 请求、32 并发、120 秒采样窗口及 15 秒单请求超时。报告需同时保留种子数据量、机器、部署版本与并发数。Docker 和数据库未启动时只做 [模拟传输测试](../../../../../tests/test_benchmark_erp.py)。
