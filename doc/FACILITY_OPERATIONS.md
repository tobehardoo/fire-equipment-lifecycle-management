# 消防设施停用与恢复验收

后台的「消防设施档案」维护火灾自动报警系统、回路、保护区域和覆盖关系。「设施运行与停用」展示未解除的影响来源、处置责任和审批进度。角色权限和楼栋范围沿用业务账号绑定规则。业务团队确认实际停用、处置和恢复，平台留存相应证据。[首版路线图](REBUILD_PLAN.md:3)

## 演示数据和入口

使用独立业务库和认证库启动应用，开启 `FIRESAFETY_INIT_INSERT_SAMPLE_DATA=true`。初始化器在已有器材表之后追加设施档案与处置表，再为演示点位建立两栋楼的档案。`FAC-ALARM-A` 中 `R1` 覆盖 `EAST` 和 `WEST`，`R2` 也覆盖 `EAST`。`FAC-ALARM-B` 用于验证跨楼栋权限。初始化只在设施档案为空时播种。

- 后台设施档案为 `/admin/facility-catalog`。
- 后台停用工作台为 `/admin/facility-operations`。
- 模拟事件与人员上报分别标记来源。安全员或管理员可以重放模拟故障，同一事件编号和相同内容返回原事项。

## 业务操作

1. 巡检员或安全员从工作台上报回路故障。安全员根据已登记覆盖关系确认实际影响。现场看板立即显示受影响区域，停用申请的审批进度单独展示。
2. 安全员提交临时措施、责任人和期限。审批记录绑定方案版本。计划停用获批后可在窗口内确认现场执行，增加范围或延长窗口时提交新版重审。新版执行前沿用已生效方案的责任人，也可单独撤销尚未执行的新版。已恢复的来源如需再次停用，另建事项。
3. 获批方案的处置人员按影响记录提交复验结论，可附一份 JPEG、PNG 或 PDF。不同账号的安全员确认恢复。对于 `EAST` 的两个影响来源，恢复 `R1` 后仍可看到 `R2`。`WEST` 只有 `R1` 时可独立恢复。
4. 影响全部解除且剩余修订已处理后结案。下载 ZIP 后查看 `manifest.json`、版本、历史范围和原始附件。重划区域或修改档案后，可再次下载同一结案版本。证据与附件读取同样校验楼栋权限，已登记设施的锚点保留原所属楼栋。

## 验收与评测

在与后台同源的本地入口执行验收脚本，账号需分别绑定 `ADMIN`、`SAFETY` 和 `INSPECTOR` 对应的业务角色。每个角色使用 `FIRESAFETY_QA_<ROLE>_ACCOUNT` 与 `FIRESAFETY_QA_<ROLE>_PASSWORD`。验收会写入独立演示库，详细配置方式与现有验收脚本一致。[系统验收手册](ACCEPTANCE_RUNBOOK.md)

```powershell
$env:FIRESAFETY_QA_ALLOW_WRITES = "isolated-demo-db"
$env:FIRESAFETY_QA_BASE_URL = "http://127.0.0.1:4001"
$env:FIRESAFETY_QA_MCP_URL = "http://127.0.0.1:18081/mcp"
$env:FIRESAFETY_FACILITY_QA_CAPTURE = "facility-fixtures.json"
.\.venv\Scripts\python.exe -B tests/e2e_facility_review.py
```

`FIRESAFETY_QA_MCP_URL` 启用真实本地 MCP 检查。`FIRESAFETY_FACILITY_QA_CAPTURE` 保存四个可重复评分的合成案例，包括审批未通过时的实际影响、重叠影响部分恢复、未来计划和资料不足。快照保留接口读到的证据与标注的预期答案。

```powershell
.\.venv\Scripts\python.exe -B -m eval.facility_compare --fixture facility-fixtures.json --manual-template facility-manual.json --run-agent --capture-agent facility-agent.json --output facility-report.json
```

`--run-agent` 使用配置的模型读取冻结的合成案例。人工操作者查阅同一批案例和证据，填写 `facility-manual.json` 中各题的 `answer` 和毫秒耗时 `elapsed_ms`。答案包含 `facts`、`evidence` 和布尔值 `insufficient`。填写完成后以 `--manual facility-manual.json --agent facility-agent.json` 重新评分。报告统计完全正确数、事实漏项、引用精确率和召回率及耗时中位数，未采集的观察保持缺测。

## 接口概览

| 接口 | 用途 |
|---|---|
| `/api/facilities` | 查设施档案、楼栋锚点和回路候选范围。管理员维护档案和覆盖关系。 |
| `/api/facility-cases` | 查询停用事项、范围、审批版本、复验和时间线。 |
| `/api/facility-cases/board` | 按楼栋或区域查看现场状态和未解除的影响来源。 |
| `/api/facility-cases/{id}/evidence` | 查询冻结的结案清单，`/export` 下载清单及附件。 |
| `facility_outage_board` 与 `facility_outage_detail` | Agent 的只读 MCP 查询，使用与后台一致的范围。 |
