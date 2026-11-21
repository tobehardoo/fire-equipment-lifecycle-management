# 合规看板与风险报表

在后台打开「合规看板」，选择型号或点位以限定统计范围。点击风险分类或临期档位查看相应器材，再点击器材编号打开履历。点位表显示各点位的器材总数，以及风险等级为超期、超龄未报废、点位缺失或临期的器材数量。

## 统计口径

- 统计日期由后台服务提供。风险分类复用台账规则，单台器材归入一个等级。
- 临期分为 0–7 天、8–15 天和 16–30 天，按最近一次尚未超期的应做处置统计。多类风险同时存在时，台账归类优先级仍适用。
- 全部汇总覆盖指定型号和点位范围。栏目筛选只影响明细分页。
- 看板呈现当前快照，历史趋势需采集多日快照后再统计。

## 接口

已登录用户可调用 `GET /api/compliance/risk-report`。参数沿用台账的 `modelId`、`locationId`、`riskLevel`、`current` 和 `size`。也可用 `dueWindow` 选取 `7`、`15` 或 `30` 天档位，使用时省略 `riskLevel`。页大小上限为 100。

响应包含统计日期 `asOf`、范围 `scope`、器材总数 `total`、风险分布 `riskCounts`、临期分布 `dueWindows`、点位统计 `locations` 和分页明细 `items`。输出报告时以汇总字段计数，以 `items.records` 引用器材编号。

异步合规巡检 Agent 的 `risk_report` 工具读取同一接口，参数名为 `model_id`、`location_id`、`risk_level`、`due_window`、`current` 和 `size`。
