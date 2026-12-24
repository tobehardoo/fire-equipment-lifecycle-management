# 智能体合规简报评测与优化记录（2026-12-24）

> 本文档整理自本轮真实链路实测（PostgreSQL + Java ERP `:18080` + MCP `:18081` + Async Agent `:18082` + FastAPI `:18000` + `display` `:4200`），供毕业设计第 5 章「系统测试与评估」直接引用。

## 1. 测试场景与问题集
| 用例编号 | 类型 | 测试提示词 | 关键验证点 |
| :--- | :--- | :--- | :--- |
| `T01` | 同步只读 | `1号楼3层目前有多少台超期器材？` | 直查返回准确编号（`DEMO-3F-001`、`FE-2026-0002`、`DEMO-3F-002`），不误启异步任务 |
| `T02` | 异步简报 | `生成今日消防值班简报` | 盘点在册总量、到期/超期、巡检履历、配备缺口、设施停用与在途采购 |
| `T03` | 边界查询 | `查询99号楼的灭火器` | 明确返回无匹配，不编造台账数据 |
| `T04` | 法规召回 | `灭火器报废年限及定期维护保养法规依据` | 召回 `GB 55036-2022`（`10.0.8` / `10.0.7`）与 `消防法` 第十六条第二/三项 |
| `T05` | 写前确认 | `起草1号楼3层走廊缺失灭火器的采购申请` | 触发 HITL 中断确认，不未经审批写入数据库 |

## 2. 优化前后量化对比（`T02` 今日消防值班简报）
| 指标 | 优化前 | 优化后（提交 `d9ac237` / `5d7f277` / `893e957`） | 改进手段 |
| :--- | :--- | :--- | :--- |
| **执行结果** | 失败 / 超时截断 | **成功并投递会话（`status=success, delivered=true`）** | `optional_tools` 优雅降级 + 修正 `REPORT_REQUEST_NEGATION_PATTERN` + 默认内嵌简报不强制落盘 |
| **单次工具调用次数** | 49 次（触顶失败） | **12 次**（下降 **75.5%**） | 写入取数收敛纪律（禁循环单查、禁翻历史文件、禁 `pip install` 绘图脚本） |
| **端到端耗时** | 超时未完成 | 异步轮询 **27.5s**（真实浏览器端约 **36s**） | 收敛工具轮次并提高 `GRAPH_RECURSION_LIMIT=200` |
| **可视化交付** | 依赖外部 `charts-mcp`，离线即失败 | 正文原生渲染 **ECharts（`echarts/core`）**，深浅主题自适应 | 新增 `InlineChart.vue` + 严格 JSON 结构校验与安全回退代码块 |
| **前端包体积** | `index-*.js` ~1.2 MB | **636.44 kB**（gzip **220.27 kB**） | `InlineChart.vue` 改为 `echarts/core` 按需引入 |

## 3. 自动化测试基线
- **Python 全量单测**（`PYTHONPATH=src python -m unittest discover -s tests -p "test_*.py"`）：**338 passed, 2 skipped, 0 failed**。
- **大屏与智能助手前端单测**（`npm --prefix frontend run test:display`）：**11 test files / 94 tests passed**。
- **类型检查**：`typecheck:display` 与 `admin-vben/apps/web-antd` `vue-tsc --noEmit` 均为 **0 error**。

## 4. 数据口径说明（论文撰写需显式区分）
- **大屏 `已绑定点位` 口径**（`PublicDisplayService.metrics()`）：仅统计已绑定有效点位（`placement_location.deleted=0`）且未报废（`status <> 60`）的器材。
- **MCP `全园在册` 口径**（`risk_report`）：包含未绑定点位的在库/待入库器材（`noloc`），因此 `46` 台高于大屏 `41` 台属统计维度差异，前端已标注「已绑定」并悬停提示。
