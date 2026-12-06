# 前端重构实施计划

> 本文记录早期双应用重构批次，状态与目录结构以当前代码为准。后续三应用视觉重设计的目标和启动条件见[前端设计规范](FRONTEND_DESIGN_STANDARD.md)与[大厅大屏、后台整合计划](LOBBY_DISPLAY_AND_ADMIN_PLAN.md)。

> 原计划状态（历史记录）：待批准。依据 `docs/adr/0008`（一次性重写 + 通信层冻结）、`0009`（双应用拆分）、`0010`（登录返回角色）。
> 目标：让 P0 的"登录 → 查器材 → 发起申请 → 审批 → 下单"闭环可点，且 Agent 侧重写不阻塞它。

## 1. 边界

**做**：`apps/admin`（业务管理，Ant Design Vue）+ `apps/agent`（对话，重写 `App.vue`）+ `packages/shared`（API client、类型、`Result` 解包、design tokens）。结构层、信息架构层、视觉层三层重做。

**不做**：SSE 事件协议、`asyncTasks` 轮询契约、`/chat/*` 端点（ADR 0008 冻结）；收货入库（P1）；合规看板（P3，先占位菜单）；Java 侧 `UserRoleEnum` 的旧域残留修复（单独任务）。

## 2. 结构

```
frontend/
├─ package.json            # npm workspaces: apps/*, packages/*
├─ apps/
│  ├─ admin/               # base: /admin/，端口 4001
│  │  ├─ src/{views,components,hooks,router,stores}/
│  └─ agent/               # base: /，端口 4000
│     └─ src/{components,stores,composables,api}/
└─ packages/shared/
   ├─ styles/design-tokens.css   # 已产出
   └─ src/{http.ts, types.ts, result.ts}
```

旧 `frontend/src` 在 B6 阶段整体迁入 `apps/agent/src`，迁完删除。

## 3. 请求与寻址

| 前缀 | 目标 | 用途 |
|---|---|---|
| `/api` | Java 8080 | 业务 CRUD（**本次新增，当前缺失**） |
| `/auth` `/chat` `/history` `/async-tasks` `/visualizations` `/analysis` | FastAPI 18000 | 原样保留 |

线上：`/` → agent，`/admin/` → admin（Nginx 两个 location，vite `base` 与 router `base` 同步为 `/admin/`）。

## 4. 分批交付

| 批次 | 内容 | 验收 | 备注 |
|---|---|---|---|
| **B1 骨架** | workspaces、`/api` 代理、tokens 接入、两应用空壳路由 | `npm run build` 双应用通过；`/api/equipment-models/page` 经前端代理返回 200 | 不动旧 `src` |
| **B2 身份** | Python 侧 `/auth/login`+`/auth/me` 增补 `role`（第二只读连接查 `app_user`）；admin 登录页 + 路由守卫 + `useRole()` | 四个种子账号登录后 `role` 正确；未登录访问 `/admin/equipment` 被挡 | 跨库见 ADR 0010 |
| **B3 台账** | Java 侧 `EquipmentItemVO`；台账列表 + 筛选 + 分页 + 风险徽标 + 行内动作 + 履历抽屉 | 五种风险状态各一条可见；六态动作按状态机可用/禁用 | 唯一碰 Java 的前端批次 |
| **B4 采购** | 申请表单、申请列表、审批抽屉（通过/驳回）、转单 | 申请 10→20→40 全链路可点；驳回必填理由 | 只到 convert |
| **B5 待办** | `TodoVO`、待办列表、侧栏角标（`/api/todos/count`）、看板占位 | 角标数字与 `count` 接口一致 | 角标 60s 轮询 |
| **B6 Agent** | 拆成两批：**B6a**（已完成）把 SSE 八分支、流循环、消息净化、HITL 面板迁到 `apps/agent` 并配 41 条断言；**B6b**（已完成）新建 `apps/agent` 的 `chat` store + `useChatRuntime` composable + 真实聊天界面，接上这些模块 | B6a：`npm run test:agent` 全绿；B6b：六项断言全绿 + 流式/中断/轮询人工回归 | 不阻塞 P0 |
| **B7 收口** | 视觉统一、删旧 `frontend/src`、更新 `AGENTS.md` 命令与部署脚本 | 旧命令不再指向已删路径 | — |

时间盒：B1–B5 = 9 天（3+4+2），超时砍 P3 看板占位，不砍 B3/B4。B6 另计。

## 5. 字段级清单

### 器材台账

- **VO 追加**：`modelName`、`locationName`、`riskLevel`、`daysToDue`（`riskLevel` 由后端按 30/15/7 档位判定，与 `TodoScanScheduler` 共用规则，不在前端重算）
- **列**：`equipmentNo` / `modelName` / `locationName` / `status` / `nextInspectionAt` / `daysToDue` / `riskLevel`
- **筛选**：`keyword`、`modelId`、`locationId`、`status`
- **行内动作**：启用(20→30)、调拨(30)、送维保(30→40)、完成维保(40→30)、报批报废(30→50)、报废(50→60)
- **抽屉**：`GET /api/equipment-items/get/{id}` → 器材基本字段 + `lifecycle_event` 履历时间线

### 采购申请

- **表单**：`modelId`(必)、`quantity`(≥1)、`reason`(1 补库 / 2 新增点位 / 3 报废替换)、`targetLocationId`(选)、`remark`
- **列**：`requestNo` / `modelName` / `quantity` / `reasonText` / `targetLocationName` / `status` / `applicantName` / `createTime`
- **动作**：通过(10→20)、驳回(10→30，理由必填 ≤500)、转单(20→40)

### 待办

- **VO 追加**：`equipmentNo`、`modelName`、`locationName`
- **列**：`equipmentNo` / `modelName` / `locationName` / `todoType`(INSPECTION/MAINTENANCE/SCRAP) / `dueDate` / `alertWindow` / `priority` / `status`
- **动作**：处理（`POST /api/todos/{id}/handle`）

## 6. 六项回归断言

| # | 行为 | 粒度 | 先做 |
|---|---|---|---|
| 1 | 中断恢复 / HITL 审批 | 组件级：`interrupt` 到达 → 面板出现 → 输入锁定 → 决策后恢复 | ✅ |
| 2 | SSE 八分支 | 纯函数级：`processSseEvent` 逐 type | ✅ |
| 3 | 异步轮询状态机 | store 级：`calling→done/failed`、失败重试、上限 240 次 | 随 B6 |
| 4 | 会话切换与恢复 | store 级：`restoreSessionState` 还原消息与进行中的工具 | 随 B6 |
| 5 | 鉴权过期 | 组件级：401 → 清状态 → 跳登录 | 随 B6 |
| 6 | 消息净化 | 纯函数已有覆盖，补组件级 | 最后 |

**SSE 八分支断言清单**（B6 前写、重写后不改）：
`token` 累加到当前消息 · `tool_start` 新增卡片 `calling` · `tool_args` 写入入参 · `tool_result` 写入结果 · `tool_end` 置 `done`/`failed` · `interrupt` 弹出审批面板并锁定输入 · `done` 结束流并刷新会话 · `error` 显示错误不吞异常。
附加边界：未知 `type` 忽略不抛错 · 空 `data` 行跳过 · 多行 `data:` 拼接 · 非法 JSON 不中断流。

## 7. 角色矩阵

| 动作 | 管理员 | 安全员 | 巡检员 | 采购员 |
|---|---|---|---|---|
| 查看台账 / 待办 / 看板 | ✅ | ✅ | ✅ | ✅ |
| 启用 / 调拨 / 维保 | ✅ | ✅ | — | — |
| 报批报废 / 报废 | ✅ | ✅ | — | — |
| 巡检提交 | ✅ | — | ✅ | — |
| 发起采购申请 | ✅ | ✅ | ✅ | ✅ |
| 审批（通过 / 驳回） | ✅ | ✅ | — | — |
| 转单 | ✅ | — | — | ✅ |
| 收货（P1） | ✅ | — | — | ✅ |
| 型号 / 点位 / 人员管理 | ✅ | — | — | — |

P0 的动作级禁用只覆盖四个不可逆动作：报废、审批、转单、收货。

## 8. P0 验收剧本

1. 安全员登录（`safety_officer`）→ 进入器材台账，看到 12 台种子器材
2. 筛选 `riskLevel=临期` → 命中剩 8 天那台
3. 新建采购申请（报废替换，指定型号与点位）→ 状态 10
4. 管理员登录 → 审批页 → 抽屉确认为"报废替换" → 通过 → 状态 20
5. 采购员登录 → 转单 → 生成采购单号
6. 校验：申请状态 40、采购单存在、**器材台账未被改动**（申请不改器材状态）
7. 反向校验：巡检员登录 → 审批菜单不可见；直接访问 `/admin/approvals` 被守卫拦下

## 9. 风险

| 风险 | 触发点 | 处置 |
|---|---|---|
| `/admin/` base 配错导致白屏 | B1、B7 | B1 就用 `/admin/` 构建一次并静态预览 |
| Python 跨库连接不可用 | B2 | 退回 `app_user` 只读查询失败时 `role` 缺省为 `inspector`，并打日志告警（不静默） |
| B3 让前端批次伸进 Java | B3 | 只加 VO + 两条 join SQL，不动 Service 逻辑；`mvn test` 必须绿 |
| 新旧前端并存导致命令混乱 | B1–B7 | B1 起在 `AGENTS.md` 增加新命令，B7 删除旧命令 |
| 9 天超时 | B1–B5 | 砍 B5 看板占位与 UI 细节，保 B3/B4 |

## 10. 遗留（不在本计划内）

- `UserRoleEnum` 仍是旧域 `admin/purchase/warehouse/sales`，与 `app_user.role` 不一致
- `PurchaseRequest.reason` 无枚举类，值域只在 `schema.sql` 注释
- 收货（receive）端点已就绪但 P0 不做
- 合规看板（P3）只有菜单占位
