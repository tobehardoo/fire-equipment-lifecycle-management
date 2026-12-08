# 阶段 C2 端到端验收与性能压测报告

> 采样时间：2026-12-08  
> 拓扑环境：本地 Docker PostgreSQL (`fire-equipment-local-pg`, 隔离库 `c2_fire_safety` / `c2_auth` / `c2_langgraph`) + 本地 Java ERP (`18080`) / MCP (`18081`) / FastAPI (`18000`) / Vite Admin (`4001`) & Display (`4200`) + 阿里云 ECS (`8.134.88.61`, 2C2G) 托管 MinIO (`9000` 经 SSH 隧道映射至 `127.0.0.1:19000`) 与 OpenSandbox (`18083` 经 SSH 隧道映射至 `127.0.0.1:18083`)。

## 一、端到端验收结果（9/9 全部通过）

| 序号 | 验收项 | 覆盖范围 | 结果 |
| --- | --- | --- | --- |
| 1 | `tests/e2e_campus_scene_browser.cjs` | 合成园区模型导入、重名节点拦截、草稿隔离、持久化绑定、发布、匿名 SHA-256 校验、Edge 浏览选楼 | **PASS** |
| 2 | 云端 MinIO `.glb` 上传与 `/display/` 楼层下钻 | 上传离线生成的 `campus-demo.glb`、`floor-1f-demo.glb`、`floor-2f-demo.glb` 至云端 MinIO，校验 `scene_model_asset=4 / with_storage_object_key=4 / scene_model_blob=0`，发布楼栋与 `1F`/`3F` 楼层点位，匿名访问 `/display/` 完成楼栋 → `1F` → `3F` 下钻且无页面报错 | **PASS** |
| 3 | `tests/e2e_business_review.py` | 采购申请 → 审批 → 转采购单 → 入库建档 → 重复收货幂等 → 巡检待办三级预警与关闭 | **PASS** |
| 4 | `tests/e2e_facility_review.py`（含实际 MCP） | 消防设施故障停用、独立审批、部分恢复、证据冻结、计划停用重审/取消/执行、跨楼栋档案拒绝及 MCP 权限一致 | **PASS** |
| 5 | `tests/e2e_workbench_browser.cjs` | 采购/巡检/设施三大工作台浏览器交互与状态计数跳转 | **PASS** |
| 6 | `tests/e2e_scoped_purchase_browser.cjs` | 跨部门楼栋作用域（A 栋只读、B 栋审批）及服务端即时撤权与界面刷新 | **PASS** |
| 7 | `tests/e2e_mobile_inspection_browser.cjs` | 390px 窄屏触控视口、PNG 标签解码、巡检清单提交与历史留痕 | **PASS** |
| 8 | `tests/e2e_display_metrics_browser.cjs` | 大屏轮播、延迟指标、定时恢复、过期数据告警与总览 | **PASS** |
| 9 | `tests/benchmark_erp.py` | 仅含 `equipment.view` / `todo.view` / `dashboard.view` 的专用只读账号 300 请求 / 10 并发压测 | **PASS** |

## 二、ERP 只读接口性能基线（`tests/benchmark_erp.py`）

- **参数**：`--requests 300 --concurrency 10`（经 Vite 代理 `http://127.0.0.1:4001` → Java ERP `18080` + FastAPI 鉴权 `18000` + 本地 Docker PG）
- **总耗时**：`1.2827 s`，错误率：`0.0%`（300/300 成功）

| 接口路由 | 请求数 | 成功率 | QPS | P50 (ms) | P95 (ms) | P99 (ms) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| **综合汇总（3 路由合计）** | 300 | 100% | **233.884** | **39.814** | **60.924** | **70.897** |
| `/api/equipment-items/page?current=1&size=10` | 100 | 100% | 77.961 | 40.489 | 61.023 | 69.366 |
| `/api/todos/count` | 100 | 100% | 77.961 | 38.534 | 59.371 | 62.426 |
| `/api/compliance/risk-report?current=1&size=10` | 100 | 100% | 77.961 | 39.925 | 61.857 | 71.708 |

## 三、云端 ECS 资源水位（`8.134.88.61`, 2C2G / 40G）

| 指标 | 压测与 MinIO 写入后实测水位 | 备注 |
| --- | --- | --- |
| 内存 (`free -m`) | `862 MiB / 1736 MiB` 已用，`654 MiB` 可用 | Swap `0 / 2047 MiB`（零换页） |
| 磁盘 (`df -h /`) | `13G / 40G`（`35%` 已用，`25G` 可用） | `/opt/firesafety-minio/data` 占用 `372K` |
| 运行服务 | `firesafety-minio`（HTTP 200）、`opensandbox-server`（`127.0.0.1:18083`） | 均经 SSH 隧道供本地应用访问 |
