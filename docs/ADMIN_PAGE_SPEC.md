# 后台管理系统（`admin-vben`）全页面详细设计与验收规格

> **状态**：已评审定稿（2026-12-13），作为 [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md) **阶段 E** 的唯一页面级实施与验收依据。  
> **范围**：仅覆盖后台管理系统（`admin-vben/apps/web-antd` 及其复用的 `@legacy-admin` 组件、对应 Java ERP / FastAPI 接口）。Agent 对话端评测重跑与大厅 3D 大屏及「三维模型资产」留待后续阶段。  
> **术语基准**：严格遵循 [CONTEXT.md](../CONTEXT.md) 与 [ADR 0015](adr/0015-authorize-actions-through-department-assignments.md)。

---

## 一、全局规范与设计基线

### 1.1 术语统一与禁用词纠偏

空间层级统一为：**机构 → 片区（Region） → 楼栋（Building） → 楼层（Floor） → 区域 / 点位（`placement_location`）**。

| 历史/错误用词 | 规范用词 | 说明 |
| --- | --- | --- |
| 区域 / 园区（指 `site_region` 时） | **片区** | 代码与 API 沿用 `Region` / `region_id`，界面与文档一律称「片区」，与设施的「保护区域」「影响区域」及点位内的「区域（`area`）」区分 |
| 临期 | **到期** | 距下次应做处置 ≤ 预警阈值 |
| 逾期 | **超期** | 已过截止日未处置 |
| 未落位 | **点位缺失** | 在用器材无有效点位 |
| 应检任务 / 工单 / 告警 | **待办** / **合规风险** | 待办只有「待处理」「已处理」，无「忽略」 |
| 收货 | **入库** | 采购单实体化为器材个体 |
| 维保周期（型号配置中） | **检验周期**（或注明「定期维保间隔」） | 避免与 `CONTEXT.md` 禁用词冲突 |
| 设施事件 / 打开事件 | **停用事项 / 故障事项** | 与 `CONTEXT.md` 和 `FACILITY_OPERATIONS.md` 对齐 |

### 1.2 统一业务页面骨架

所有原生业务页面（器材台账、采购流程、巡检与整改、设施运行与停用、点位配备、消防设施档案）遵循同一套 Vben v5 骨架：

1. **页面容器**：`<Page auto-content-height>`（`@vben/common-ui`）。
2. **顶部筛选区**：
   - 片区菜单下自动锁定当前 `route.meta.regionId/regionCode`（只读徽标展示，不可切换）；隐藏全局路由下允许选「全部片区」或具体片区。
   - 二级联动筛选：**楼栋 → 楼层**（切换片区路由时自动清空楼栋/楼层/分页回第 1 页），配合关键词输入、业务状态筛选与「查询 / 重置」按钮（重置清空表单并同步清理 URL 下钻 query）。
3. **阶段统计卡**：点击卡片直接切换阶段筛选，不再另起重复的阶段 Tab 条。
4. **主数据区**：Ant Design Vue `<a-table>`，分页列表一律使用**服务端分页**；风险等级与状态必须同时提供**语义色 + 文字标签**（不单靠颜色区分）。
5. **右侧详情抽屉（`<a-drawer>`）**：点击行或「详情/处理」打开；展示完整属性、履历时间线与当前允许的单条操作表单；操作按钮严格按 `canAt(permission, locationId)`（或后端 `allowedActions ∩ 权限`）渲染。
6. **新建/编辑弹窗（`<a-modal>`）**：创建或编辑主单据使用弹窗，前端校验必填与长度上限（与后端一致）。
7. **不可逆操作保护**：报废、驳回采购申请、取消采购单、取消停用、转报批报废等不可逆动作必须二次确认并填写原因。

### 1.3 统一后端片区过滤与权限边界

- **片区不是权限边界**：权限与数据隔离仍严格按「部门任职 × 楼栋」（`BusinessDataScope`）执行。
- **公共解析器（E3）**：后端新增统一辅助组件（如 `SpatialScopeResolver`），将可选查询参数 `regionId` / `building` / `floor` 解析为点位 ID 集合，并与 `BusinessDataScope.current().locationIds()` 取交集：
  - 交集为空时直接返回空页/空列表（不退化为全量）。
  - 所有参数均可选、向后兼容，不传时保持原有行为。
- **必修正安全漏洞**：`SpatialController.tree` 不得因 `@BusinessSelfRead` 跳过 `BusinessDataScope` 注入；必须按当前登录用户的有效任职楼栋过滤返回的片区、楼栋与点位树，受限账号只能看到自己有权限楼栋所在的片区菜单。

### 1.4 暗黑模式与共享样式基线

- **原生 Vben 页面**：使用 Vben 主题语义类（`bg-card`、`text-foreground`、`text-muted-foreground`、`border-border`）与 Ant Design Vue 令牌；禁止裸写无 `dark:` 变体的 `text-gray-500`、`borderColor: '#fff'` 或硬编码浅色背景；ECharts 图表监听 Vben 暗黑主题切换并更新主题/文字/边框色。
- **保留的 Legacy 页面**：在 `admin-vben` 入口引入统一的暗黑变量覆盖层，同时匹配 `html.dark` 与 `:root[data-theme="dark"]`，覆盖 `--color-surface`、`--color-bg-page`、`--color-ink-1..4`、`--color-line`、`--color-brand-soft` 与 `--vben-*` 回退值，消除所有 `color-mix(..., #fff)` 白底硬编码。

### 1.5 全部页面通用 6 条验收底线

每个后台页面交付前必须同时满足以下 6 条底线及各自章节的业务验收项：

1. **权限与楼栋隔离**：受限账号仅见授权楼栋数据；无权操作前端不显示按钮，直接调后端接口返回 403。
2. **片区过滤与分页准确**：切换不同片区菜单不串数据；服务端分页总数、当前页条数与筛选条件一致。
3. **明暗双主题可读**：在浅色与暗黑模式下均无白块刺眼、文字低对比或边框丢失。
4. **三态完备**：加载中、空数据、接口报错均有明确提示，报错支持手动重试，且快速切换筛选/行时防竞态（旧请求不覆盖新结果）。
5. **单元测试**：原生页面的纯逻辑（范围计算、阶段推导、筛选构造、权限判定等）抽离为独立 `.ts` 模块并配 Vitest 单元测试。
6. **端到端覆盖**：核心业务链路至少被一个 `tests/e2e_*.cjs` 或 `tests/e2e_*.py` 自动化脚本覆盖。

---

## 二、全量后台页面总览表

| 编号 | 页面名称 | 路由路径 | 菜单归属 | 现状 | 阶段 E 处置 | 优先级 |
| --- | --- | --- | --- | --- | --- | --- |
| 0 | 登录页与后台外壳 | `/auth/login`、`BasicLayout` | 全局 | Native Vben（含模板残留） | 清理模板残留 + 顶栏器材快搜 | **必须（E1）** |
| 1 | 总览看板 | `/dashboard` | 顶级（默认首页） | Native Vben（有口径缺陷） | 审查重设计（全片区联动 + 我的待办） | **必须（E3/E4）** |
| 2 | 器材台账 | `/region/:code/equipment`、`/equipment` | 片区子菜单 + 全局直链 | Legacy 挂载 | 原生重构 + 删旧视图 | **必须（E4）** |
| 3 | 采购流程 | `/region/:code/purchase`、`/purchase-workbench` | 片区子菜单 + 全局直链 | Native Vben（缺闭环项） | 审查重设计（服务端分页/拒收/缺口草稿） | **必须（E4）** |
| 4 | 巡检与整改 | `/region/:code/inspection`、`/inspection-workbench` | 片区子菜单 + 全局直链 | Legacy 挂载 | 原生重构 + 删旧视图 | **必须（E5）** |
| 5 | 扫码巡检 | `/mobile-inspection` | 独立无壳路由 | Legacy 挂载（套后台壳） | 改为无壳独立路由 + 缺陷修复 | **必须（E5）** |
| 6 | 设施运行与停用 | `/region/:code/facility-operations`、`/facility-operations` | 片区子菜单 + 全局直链 | Legacy 挂载 | 原生重构（双 Tab + 抽屉）+ 删旧视图 | **必须（E6）** |
| 7 | 点位配备 | `/region/:code/coverage`、`/coverage` | 片区子菜单 + 全局直链 | Legacy 挂载 | 轻量原生重构 + 删旧视图 | 建议（E7） |
| 8 | 消防设施档案 | `/region/:code/facility-catalog`、`/facility-catalog` | 片区子菜单 + 全局直链 | Legacy 挂载 | 轻量原生重构 + 删旧视图 | 建议（E7） |
| 9 | 空间架构管理 | `/spatial-management` | 基础与场景配置 | Native Vben（缺位 CRUD） | 审查重设计（补点位管理 + 术语改「片区」） | **必须（E2/E3）** |
| 10 | 台账导入与巡检设置 | `/equipment-setup` | 基础与场景配置 | Legacy 挂载 | 保留复用 + 暗黑兼容 + 权限修复 | **必须（E8）** |
| 11 | 三维模型资产 | `/scene-models` | 基础与场景配置 | Legacy 挂载 | **仅记录现状，阶段 E 不改** | 暂缓 |
| 12 | 部门管理 | `/org-departments` | 组织与系统管理 | Legacy 挂载 | 保留复用 + 暗黑兼容 + 楼栋源对齐 | **必须（E8）** |
| 13 | 角色权限 | `/org-roles` | 组织与系统管理 | Legacy 挂载 | 保留复用 + 暗黑兼容 + 权限树补全 | **必须（E8）** |
| 14 | 用户管理 | `/org-users` | 组织与系统管理 | Legacy 挂载 | 保留复用 + 暗黑兼容 | **必须（E8）** |
| 15 | 系统配置与审计 | `/business-administration` | 组织与系统管理 | Legacy 挂载 | 保留复用 + 下线无效菜单 Tab + 暗黑兼容 | **必须（E8）** |

---

## 三、逐页详细设计、现状审查与验收标准

---

### 页面 0：登录页与后台外壳（`login.vue` / `basic.vue` / `core.ts` / `guard.ts`）

- **现状审查结论**：
  - `login.vue:22,32` 硬编码默认填入 `admin/admin`。
  - `core.ts:59-93` 仍挂载无后端支持的 `/auth/register`、`/auth/forget-password`、`/auth/code-login`、`/auth/qrcode-login`。
  - `basic.vue:25-123,231-232` 残留假通知（点击跳 `/workspace` 404）、Vben 文档/GitHub 外链、`ann.vben@gmail.com`、`tag-text="Pro"` 与点即 404 的 `Profile`。
  - `SpatialController.tree` 未注入 `BusinessDataScope`，侧栏片区菜单无楼栋隔离。
  - `guard.ts:99` 首次鉴权后不刷新授权。
- **目标设计**：
  - **登录页**：默认空表单；仅当 `import.meta.env.VITE_DEV_AUTOFILL === 'true'` 时在本地开发环境提供一键填充或默认填充；删除 4 条无后端认证路由与对应模板文件。
  - **顶栏与用户菜单**：移除假通知、Vben 外链、`Pro` 标签与 `Profile`；用户菜单仅展示真实姓名、账号与当前角色摘要 + 「退出登录」。
  - **顶栏跨片区器材快速搜索**：顶栏新增「按器材编号/序列号快搜」输入框，调用 `GET /api/equipment-items/page?keyword=...&size=10`（自动受 `BusinessDataScope` 约束）；下拉展示编号、型号、所属片区/楼栋/点位与风险标签；选中后直接打开全局复用的**器材详情抽屉**，抽屉头部提供「前往所属片区台账」跳转按钮。
  - **动态片区菜单**：`GET /api/spatial/tree` 修复 `BusinessDataScope` 隔离，仅返回当前用户有权限楼栋所在的启用片区；空间架构变更片区后提供方法重建/刷新动态路由菜单。
- **关键接口与权限**：`POST /auth/login`、`GET /auth/me`、`POST /auth/logout`、`GET /api/access/me`、`GET /api/spatial/tree`、`GET /api/equipment-items/page`。
- **专项验收标准**：
  1. 未登录访问任意业务路由均跳 `/auth/login`，登录后默认落到 `/dashboard`。
  2. 直接访问 `/auth/register` 等旧模板路径返回 404；顶栏无任何 Vben 示例文本/死链。
  3. 仅授权 A 栋的账号登录后，侧栏只显示 A 栋所属片区；顶栏搜索 B 栋器材编号无结果。
  4. 生产构建包中不包含硬编码 `admin` 密码默认值。

---

### 页面 1：总览看板（`#/views/firesafety/overview/index.vue`）— 已原生，审查重设计

- **定位与目标角色**：所有角色登录后的统一首页（`authority: ['dashboard.view']`），承担全机构/单片区合规态势总览与按角色分发「我的待办」入口。
- **现状审查结论**：
  - **严重口径缺陷**：切换顶部片区后，前 3 张 KPI 卡、风险分布图、到期窗口图、30 天趋势图均未按片区过滤，仍显示全机构数据。
  - **下钻缺陷**：全机构模式点击风险扇区/到期柱子强行跳 `regions[0]`；0–7 / 8–15 / 16–30 天柱子下钻全部丢失档位只传 `riskLevel=soon`。
  - **缺少角色待办入口**；ECharts 暗黑模式存在硬编码 `#fff` 边框与固定浅色；术语多处违规（未落位、临期、应检任务、逾期整改、异常台数）。
- **重设计布局结构**：
  1. **顶栏**：片区分段切换（全机构 + 当前账号可见的启用片区）+ 数据范围说明 + 刷新按钮。
  2. **「我的待办」角色动作行**（新增）：仅渲染当前账号拥有对应权限的卡片，零项时弱化展示，点击直达对应页面与阶段：
     - 巡检员（`todo.view`/`inspection.submit`）：待巡检待办数 → 巡检与整改（待巡检）。
     - 安全员（`request.approve` / `remediation.assign|review` / `facility.verify|approve`）：待审批采购申请、待分派/待复核整改、待核实/待审批设施停用。
     - 采购员（`request.convert` / `order.receive`）：待转单采购申请、待入库采购单。
  3. **4 张 KPI 卡**：正常在用器材、高风险器材（超期 + 超龄 + 点位缺失）、7 天内到期（副标 30 天到期合计）、点位配备达标率与总缺口台数。
  4. **中部双 Tab ECharts**：① 点位配备达标对比柱状图（Top 12 点位，点击下钻对应片区点位配备 `?locationId=`）；② 近 30 天合规趋势折线图（应检待办 / 按期完成 / 配备缺口 / 超期未结整改）。
  5. **底部三列图表卡**：① 器材合规风险分布环形图（点击下钻台账 `?riskLevel=`）；② 到期处置窗口柱状图（0–7 / 8–15 / 16–30 天，点击下钻台账 `?riskLevel=soon&dueWindow=7|15|30`）；③ 重点风险点位 Top 6 横向柱图（点击下钻台账 `?locationId=`）。
- **前后端 API 与片区规则**：
  - `GET /api/compliance/risk-report`、`GET /api/compliance/coverage`、`GET /api/compliance/trends` 均接入 E3 公共可选 `regionId` 参数。
  - 新增/复用轻量计数汇总（`GET /api/todos/count`、采购/整改/设施阶段计数）驱动「我的待办」行。
  - 下钻路由规则：选定单片区时跳 `/region/{code}/...`；全机构模式下有 `locationId` 时按该点位所属片区跳 `/region/{locRegionCode}/...`，无 `locationId` 时跳全局路由 `/equipment?...`。
- **关键前端点**：ECharts 实例监听 Vben 暗黑状态重绘；`AbortController` 取消过时刷新请求；空数据时显示标准空态占位而非空白画布。
- **专项验收标准**：
  1. 切换片区 A / 片区 B / 全机构时，4 张 KPI 卡与 5 张图表数据全部随片区同步变化，且各片区之和与全机构口径一致。
  2. 分别以巡检员、安全员、采购员登录，顶部「我的待办」只展示各自权限相关项且点击直达正确阶段。
  3. 点击 0–7 天柱子下钻到台账后，台账按 `dueWindow=7` 精确筛选；全机构下点击风险扇区不再错误跳到 `regions[0]`。

---

### 页面 2：器材台账（`#/views/firesafety/equipment/index.vue`）— 待原生化

- **定位与目标角色**：器材个体全生命周期管理主台账；浏览需 `equipment.view`，启用/调拨/维保需 `equipment.dispose`（安全员），报批报废/确认报废需 `equipment.scrap`（安全员）。
- **现状审查结论**：
  - 未读取 `route.meta.regionId/regionCode`；后端 `/api/equipment-items/page` 不支持 `regionId/building/floor/dueWindow/includeUnassigned`。
  - **后端权限 Bug**：`EquipmentItemServiceImpl.markPendingScrap` 走 `requireScopedItem` 未做在库采购单目标点位回退，受限安全员点「报批报废」报 403。
  - **前端 Bug**：筛选栏点位下拉错绑 `destinationLocations`（巡检员为空）；「重置」清不掉 URL query；`daysToDue === 0` 错显「已超 0 天」；详情抽屉用 `<a href>` 跳页整页刷新。
- **目标布局与交互**：
  1. **筛选区**：当前片区锁定徽标 + 楼栋/楼层二级联动 + 关键词（编号/序列号）+ 器材型号 + 生命周期阶段（6 态）+ 合规风险 + 到期窗口（7/15/30 天）+ **「含在库待启用」开关**（默认关闭，开启后合并展示当前权限范围内 `locationId == null` 且状态为「在库」的待启用器材）+ 查询/重置。
  2. **阶段统计卡**：全部 / 在库 / 在用 / 维保中 / 待报废 / 高风险（点击联动筛选）。
  3. **服务端分页表格**：列包含器材编号、型号、所属楼栋与点位、生命周期阶段、下次检验日与剩余天数（`0` 天显示「今日到期」，`< 0` 显示「已超 N 天」）、合规风险标签（高风险行左侧醒目色条）、操作列（详情 + 快捷主动作）。
  4. **右侧详情抽屉**：基本信息卡（含 `inspectionHold` 异常停用提示条）、二维码预览与「去扫码巡检」（Router 导航至 `/mobile-inspection?equipmentNo=`）、关联整改单入口、**状态机处置区**（按 `allowedActions ∩ canAt(perm, locId)` 展示动作按钮）、生命周期履历时间线。
  5. **处置弹窗**：
     - `启用`（在库 20 → 在用 30）：必选目标点位（按 `canAt('equipment.dispose', locId)` 与当前片区过滤；全局路由下按所有授权点位过滤）。
     - `调拨`（在用 30 → 在用 30）：必选新目标点位（排除当前点位）+ 调拨说明。
     - `送维保`（在用 30 → 维保中 40） / `完成维保`（维保中 40 → 在用 30）：维保类型、执行单位、费用、备注。
     - `报批报废`（20/30/40 → 待报废 50） / `确认报废`（待报废 50 → 已报废 60，终态不可逆）：二次确认 + 必填报废原因。
- **后端配合（E3）**：
  - `GET /api/equipment-items/page` 增加可选参数 `regionId`、`building`、`floor`、`dueWindow`、`includeUnassigned`（受限账号开启 `includeUnassigned=true` 时仍严格校验关联采购单目标点位在授权范围内）。
  - 修复 `EquipmentItemServiceImpl.markPendingScrap` 对在库器材使用与 `enable` 一致的 `requireVisibleItem` 范围校验。
- **专项验收标准**：
  1. 片区 A 台账默认不显示片区 B 器材与无点位在库器材；打开「含在库待启用」后可见采购目标在授权范围内的在库器材并可直接执行启用。
  2. 巡检员（无 `equipment.dispose`）点位筛选下拉正常展示授权点位，且不显示处置按钮。
  3. 受限安全员对本楼栋采购入库的在库器材执行「启用」或「报批报废」均成功，跨楼栋点位被后端 403 拦截。
  4. 删除旧 `EquipmentLedgerView.vue` 及对应旧测试，全局隐藏路由 `/equipment` 指向新页面的「全部片区」模式。

---

### 页面 3：采购流程（`#/views/firesafety/purchase/index.vue`）— 已原生，审查重设计

- **定位与目标角色**：采购全链路单页工作台；发起申请（`request.create`）、审批/驳回（`request.approve`，安全员）、转采购单/改供应商/取消（`request.convert`，采购员）、分批入库（`order.receive`，采购员）。
- **现状审查结论**：
  - 写死拉取 `size=100` 前端过滤，超 100 条截断；`targetLocationId == null` 跨片区泄露；切换片区不重置楼栋/楼层；新建弹窗点位未按片区过滤。
  - **权限遗漏**：「改供应商」「取消采购单」未校验 `canAt('request.convert', locId)`。
  - **闭环缺失**：写死只入库 `lines[0]`、藏掉后端已支持的拒收数量/拒收原因、丢失从「点位配备缺口」带入采购草稿（`coverageLocationId`）、未展示单价/总金额/交期；卡片标题违规写「收货」。
- **重设计要点**：
  1. **服务端分页 + 片区过滤**：后端 `/api/purchase-requests/page` 与 `/api/purchase-orders/page` 接入 E3 公共 `regionId/building/floor` 参数及关键词筛选，取消前端 `size=100` 截断；监听 `currentRegionCode` 自动重置楼栋/楼层与分页；新建申请弹窗目标点位默认按当前片区与 `canAt('request.create', locId)` 过滤。
  2. **流程导航卡术语修正**：`全部` / `① 申请与审批` / `② 待转采购单` / `③ 采购与入库` / `④ 已全部入库`（彻底移除「收货」）。
  3. **完整业务闭环**：
     - 表格与抽屉补齐单价、总金额、预计交期、已入库/剩余数量。
     - 抽屉入库表单遍历**全部采购明细行**，每行支持填写「本次合格入库数量」「拒收数量」「拒收原因（拒收 > 0 时必填）」「生产日期」，沿用前端生成的 `receiptKey` 幂等提交。
     - 恢复从「点位配备」页携带 `?coverageLocationId=&modelId=&quantity=` 自动打开新建采购申请弹窗并预填缺口数据。
  4. **权限与暗黑修复**：「改供应商」「取消采购单」严格校验 `canAt('request.convert', locId)`，取消采购单与驳回申请强制二次确认并填原因；清理无 `dark:` 变体的固定灰/蓝/红样式类；修复 `SupplierController` 列表查询允许 `request.convert`/`order.view` 访问（不再强依赖 `equipment.view`）。
- **状态机约束**：
  - 采购申请：`10 待审批` → `20 已批准`（可撤回回 10） / `30 已驳回`（编辑后自动回 10） → `40 已转单`。
  - 采购单：`30 采购中` → `40 已入库` / `50 已取消`（仅 0 入库时可取消，并自动把申请退回 `20 已批准`）。
- **专项验收标准**：
  1. 跨片区切换不串单据且楼栋/楼层筛选自动重置；超过 100 条数据时服务端分页总数准确。
  2. 无 `request.convert` 权限的账号不显示「改供应商」「取消采购单」按钮。
  3. 完整走通「缺口带入申请 → 审批 → 转单 → 部分合格 + 部分拒收入库 → 二次入库完成 → 台账出现对应编号器材」。
  4. 清理已孤立的旧视图 `PurchaseWorkbenchView.vue`、`PurchaseRequestView.vue`、`ApprovalView.vue`、`PurchaseOrderView.vue`。

---

### 页面 4：巡检与整改（`#/views/firesafety/inspection/index.vue`）— 待原生化

- **定位与目标角色**：巡检执行与异常整改复核闭环工作台；巡检员处理待巡检待办与提交整改执行，安全员分派整改、决定处置方式（现场整改/送维保/报批报废）并复核闭合。
- **现状审查结论**：
  - 未读取 `route.meta.regionId/regionCode`；后端待办/巡检/整改分页接口均不支持片区筛选。
  - 巡检记录/整改/待复核阶段仅为无列无搜索的纯按钮列表，体验简陋；`TodoView` 在 `inspection-only` 模式下角标错显全类型待办数。
  - **断链**：忽略扫码巡检跳来的 `?stage=remediation&caseId=`；`RemediationView` 混用 `can` 与 `canAt`；多处 `color-mix(..., #fff)` 破坏暗黑模式。
- **目标布局与交互**：
  1. **顶部筛选区**：片区锁定 + 楼栋/楼层联动 + 关键词（器材编号/点位）+ 状态/优先级筛选 + 「前往扫码巡检」快捷按钮（跳独立无壳 `/mobile-inspection`）。
  2. **4 张阶段统计卡**（仅计入当前片区与授权范围）：`① 待巡检待办` / `② 巡检记录` / `③ 巡检整改中` / `④ 待复核确认`。
  3. **各阶段服务端分页表格**：
     - **待巡检待办**：器材编号、型号、点位、截止日、优先级、超期标记、操作（「记录巡检」打开巡检弹窗，保留 AI 报告预填 `InspectionDraftInput`、正常/异常单选、异常说明≤500 字、照片≤2MB；非巡检类待办不混入本页计数）。
     - **巡检记录**：巡检时间、器材编号、点位、巡检人、结果（正常/异常）、关联整改单号、操作（查看详情）。
     - **整改中 / 待复核**：整改单号、器材编号、点位、异常说明、处置方式（现场整改 `ONSITE` / 送维保 `MAINTENANCE` / 报批报废 `SCRAP`）、责任人、期限、状态、操作（处理）。
  4. **右侧全流程抽屉**：支持 `?stage=&caseId=` 直达自动展开对应整改单；顶部 4 步关联进度（待巡检 → 巡检记录 → 整改处置 → 复核闭合），下方按当前状态与 `canAt` 渲染操作表单：
     - `REPORTED`（待分派，`remediation.assign`）：选择处置方式 + 责任人（`/api/remediations/{id}/assignees`）+ 期限。
     - `ASSIGNED`（待整改，`remediation.work` 且限被指派人）：提交现场处置说明 + 证据照片（或 `SCRAP` 方式转报批报废 `refer-scrap`，需二次确认）。
     - `REVIEW`（待复核，`remediation.review`）：通过（`RESOLVED`，解除器材 `inspectionHold` 恢复可用）或退回（回 `ASSIGNED`，必填退回原因）。
     - 底部展示处置时间线与证据图片预览（改用带凭证的 `fetch` Blob 预览，避免直链 401 风险）。
- **后端配合（E3）**：`GET /api/todos/page`、`GET /api/todos/count`、`GET /api/inspections/page`、`GET /api/remediations/page` 统一接入可选 `regionId/building/floor` 参数。
- **专项验收标准**：
  1. 从扫码巡检点击「查看整改」携带 `?stage=remediation&caseId=xx` 能自动切到整改阶段并打开该整改单抽屉。
  2. 待巡检卡片数字与表格总数完全一致（不混入维保/报废待办）。
  3. 完整走通「巡检异常自动挂起可用台数 → 安全员分派 → 责任人上传证据 → 复核退回 → 重提 → 复核通过恢复可用」及「转报批报废」两条路径。
  4. 删除旧 `InspectionWorkbenchView.vue`、`TodoView.vue`、`RemediationView.vue` 及对应旧测试。

---

### 页面 5：扫码巡检（`/mobile-inspection`）— 独立无壳路由改造

- **定位与目标角色**：巡检员现场手机/平板（390px 窄屏）扫码或输入编号快速完成检查项巡检（`authority: ['inspection.view']`，提交需 `inspection.submit`）。
- **现状审查结论**：
  - 当前挂在 `BasicLayout` 内部，390px 窄屏被侧栏、顶栏、标签栏挤压。
  - `eligible=false` 时直接隐藏巡检表单不说明原因；扫码上传未校验 8MB 上限；「查看整改」深链目标页未消费 `caseId`。
- **目标设计**：
  - **独立无壳路由**：从 `OverviewGroup` 移出，改为顶级无 `BasicLayout` 独立路由（仍走 `guard.ts` 登录与 `inspection.view` 校验），顶部仅留紧凑移动端导航栏（返回后台 + 当前登录人）。
  - **交互补齐**：
    - `eligible=false` 时明确展示不可巡检原因（如「该器材当前处于维保中/待报废」「存在未闭环巡检整改」「无该点位巡检权限」）。
    - 二维码图片上传前端先校验 ≤8MB；提交保留 Canvas 压缩（≤2MB）、`submissionKey` 幂等防重与 44px 触控热区。
    - 异常提交后「查看整改」直链至 `/inspection-workbench?stage=remediation&caseId=...`（由页面 4 消费展开抽屉）。
    - 明暗双主题兼容。
- **专项验收标准**：
  1. 390px 视口无侧栏/顶栏挤压、无横向滚动条、主按钮触控高度 ≥44px。
  2. `tests/e2e_mobile_inspection_browser.cjs` 适配独立路由后全绿；不可巡检器材展示明确原因提示。

---

### 页面 6：设施运行与停用（`#/views/firesafety/facility-operations/index.vue`）— 待原生化

- **定位与目标角色**：消防设施故障处置与计划停用全流程工作台（落实 ADR 0013 现场状态与停用审批分离、ADR 0014 方案版本化与证据归档）；巡检员上报/复验，安全员核实/方案/审批/执行/独立恢复/结案。
- **现状审查结论**：
  - 单页堆叠 5 大区块垂直极长、全内联展开无抽屉；每次刷新并发 6 个请求（含 4 次 `size=1` 计数）；未接片区过滤；附件与证据包 ZIP 用 `<a href>` 下载存在鉴权风险；术语混用「事件」。
- **目标布局与交互（双 Tab + 抽屉 + 弹窗）**：
  - **公共顶部筛选区**：片区锁定 + 楼栋下拉 + 刷新 + 右侧新建按钮组（`上报故障` `facility.report` / `发起计划停用` `facility.plan` / `重放模拟事件` `facility.replay`），新建统一走 `<a-modal>`（编码/描述长度上限与后端严格一致）。
  - **Tab 1「停用与故障事项」**：
    - 4 张阶段统计卡（`INTAKE` 上报待核实 / `PLAN` 影响核实与方案 / `WORK` 处置复验 / `RESTORE` 恢复与归档，带「各阶段可重叠、不可相加」提示）+ 事项类型筛选（突发故障 / 计划停用）。
    - 服务端分页表格：事项编号、类型、摘要、楼栋、现场状态、停用审批与版本号、责任人、期限、操作（查看/处置）。
    - **右侧详情抽屉**：头部状态摘要 + 事实网格 + 影响来源表（回路/保护区域/复验与恢复状态/覆盖版本）+ 处置动作区（按 `allowedActions ∩ 权限` 渲染，严格执行职责分离 SoD：恢复确认人 ≠ 复验提交人；取消/驳回/结案二次确认）+ 方案版本折叠列表 + 履历时间线 + 附件/结案证据包 ZIP 下载（使用带凭证 `fetch` Blob 触发下载，避免 401）。
  - **Tab 2「现场影响看板」**：
    - 顶部 3 张指标卡（受影响保护区域 / 未解除影响来源 / 保护区域总数）+「仅显示受影响区域」开关。
    - 保护区域表格：区域名称与编码、楼栋/楼层、现场状态、未解除影响数、影响来源标签（点击来源直接打开对应事项的右侧抽屉）。
- **后端配合（E3）**：
  - `GET /api/facility-cases` 与 `GET /api/facility-cases/board` 接入公共可选 `regionId` 参数。
  - 新增 `GET /api/facility-cases/stage-counts`（或聚合接口）单次返回 4 阶段计数，替代 4 次 `size=1` 并发请求。
- **专项验收标准**：
  1. 切换片区时事项列表、4 阶段计数与现场影响看板全部同步按片区过滤。
  2. 同一账号提交复验后，前端与后端均阻止其本人点击「确认恢复」；换另一安全员账号可完成恢复并结案导出有效 ZIP 证据包。
  3. 刷新页面请求数由 6 次降为 ≤3 次；`tests/e2e_facility_review.py` 与浏览器工作台 E2E 通过；删除旧 `FacilityOperationsView.vue` 及子组件。

---

### 页面 7：点位配备（`#/views/firesafety/coverage/index.vue`）— 建议原生化（E7）

- **定位与目标角色**：按点位与器材类别核查「应配 / 可用 / 点位配备缺口」，配置应配标准并一键发起调拨补位或采购申请（`dashboard.view`，配置需 `masterdata.manage`）。
- **现状审查结论**：
  - 忽略片区与 `?locationId=` 下钻；全页原生 HTML + `<dialog>` 与 Vben 割裂、暗黑模式白块；按钮权限漏传 `locationId`；跳台账/采购硬编码全局路由丢失片区上下文。
- **目标设计**：
  - 顶部筛选（片区锁定 + 楼栋/楼层 + 关键词 + 仅显示有缺口 + 导出 Excel `fetch` Blob 下载）+ 4 张汇总指标卡（点位数 / 有缺口点位 / 缺口台数 / 统计日期）。
  - 消费 `?locationId=` 自动定位并高亮目标点位。
  - Ant Design Vue 卡片/嵌套表格展示各类别应配、可用、缺口与持续天数；「配置应配」改为 `<a-modal>`（1–9999，留空移除）；按钮严格按 `canAt('masterdata.manage' | 'equipment.dispose' | 'request.create', locId)` 控制；「调拨补位」「拟采购申请」在片区路由下保持当前 `/region/:code/...` 上下文并传递缺口草稿参数。
- **后端配合**：`GET /api/compliance/coverage` 与 `/export` 支持可选 `regionId/building/floor`。
- **专项验收标准**：从总览看板点击某点位柱子下钻后自动定位该点位；点「拟采购申请」直达本片区采购页并预填型号/点位/缺口数量；删除旧 `CoverageView.vue`。

---

### 页面 8：消防设施档案（`#/views/firesafety/facility-catalog/index.vue`）— 建议原生化（E7）

- **定位与目标角色**：维护消防设施静态拓扑主数据（设施系统、回路、保护区域及回路→保护区域覆盖关系与版本），查看需 `facility.view`，编辑需 `facility.catalog.manage`。
- **现状审查结论**：
  - 忽略片区；编码/名称前端 `maxlength`（64/120）大于后端限制（50/100）；内嵌的「新增楼栋点位」不传 `regionId`/`buildingId` 会制造孤立点位且与空间架构管理冗余；无搜索过滤。
- **目标设计**：
  - 顶部筛选（片区锁定 + 楼栋 + 关键词搜索）+ 「新增设施系统」弹窗（**删除冗余的「新增楼栋点位」入口**，提示前往「空间架构管理」维护点位）。
  - 左栏设施系统列表 + 右栏双卡（回路档案表 + 保护区域档案表），新建/编辑统一用 `<a-modal>`，严格校验编码 ≤50、名称 ≤100；「配置覆盖关系」用 `<a-drawer>` 或 `<a-modal>` 多选保护区域并提交乐观锁 `expectedVersion`。
- **后端配合**：`GET /api/facilities` 支持可选 `regionId`。
- **专项验收标准**：新建系统/回路/保护区域及覆盖版本递增正常；填写超长编码/名称在前端即被拦截；切换片区只看本片区设施系统；删除旧 `FacilityCatalogView.vue`。

---

### 页面 9：空间架构管理（`#/views/firesafety/spatial/index.vue`）— 已原生，审查重设计

- **定位与目标角色**：机构空间主数据唯一维护入口（`authority: ['masterdata.manage']`），维护「片区 → 楼栋 → 点位」三级层级。
- **现状审查结论**：
  - UI 全写「区域/园区」与 `CONTEXT.md` 冲突；**缺少第 3 级「点位（`placement_location`）」CRUD**，导致楼层、器材导入、部门楼栋范围与设施建档缺少统一源头。
  - 增改片区后不自动刷新侧栏菜单；后端 `createRegion/createBuilding` 未捕获唯一键冲突 `DuplicateKeyException`；`GET /api/spatial/tree` 缺少 `BusinessDataScope` 隔离。
- **重设计要点**：
  1. **术语全面改为「片区」**：卡片标题与表单标签统一为「片区管理」「楼栋管理」「点位管理」。
  2. **补齐第 3 级「点位管理」卡片与抽屉**：
     - 支持按「片区 → 楼栋」二级联动筛选点位列表（列：点位编码、点位名称、所属楼栋、楼层、区域/房间、责任人、操作）。
     - 新建/编辑点位调用 `POST /api/locations/create`、`PUT /api/locations/update/{id}`，自动绑定所选楼栋的 `buildingId` 与 `regionId`，前端必填校验 `locationCode`（唯一）、`name`、`building`、`floor`。
  3. **联动刷新与健壮性**：
     - 片区新建/编辑/启停成功后，**立即触发 `admin-vben` 侧边栏片区路由刷新**（无需提示用户手动 F5）。
     - 后端捕获 `DuplicateKeyException` 返回清晰 400 提示（如「片区编码已存在」）。
     - 部门管理可选楼栋清单对齐已启用楼栋（并集 `site_building` 与已有 `placement_location.building`），消除空楼栋选不到的问题。
- **专项验收标准**：
  1. 完整走通「新建片区 → 新建楼栋 → 新建点位」，无需手动刷新浏览器，侧栏立即出现新片区菜单且器材台账/采购/部门管理均可选到该楼栋与点位。
  2. 重复编码提交返回友好中文业务错误而非 500；界面无「区域/园区」混用。

---

### 页面 10：台账导入与巡检设置（`EquipmentSetupView.vue`）— 低频保留 + 兼容修复（E8）

- **定位与角色**：器材型号维护、Excel 批量导入现有器材、型号扫码检查项配置（`masterdata.manage`）。
- **现状问题与必改项**：
  1. **权限修复**：后端 `GET /api/equipment-models/page|list` 允许 `equipment.view` **或** `masterdata.manage` 访问，修复单权账号进页 403。
  2. **术语修复**：「维保周期」改为规范表述（如「定期维保间隔」/ 标注检验周期）。
  3. **暗黑模式兼容**：通过全局 `html.dark` 覆盖变量修复白底问题。
  4. **引导链接**：导入成功后跳转台账保留有效路由，提示点位编码可在「空间架构管理」查看。
- **验收标准**：仅具备 `masterdata.manage` 的账号可正常加载型号列表、完成 Excel 模板下载/预览/导入与检查项保存；明暗双主题清晰可读。

---

### 页面 11：三维模型资产（`SceneModelAssetsView.vue`）— 仅记录现状，阶段 E 不改

- **现状记录**：面向 `lobby.model.manage`，提供 `.glb`（≤16MiB）上传/预览/启停/归档及园区/楼栋/楼层场景编排，已于阶段 B/C2 通过 E2E 验收；暗黑模式存在硬编码浅色。
- **阶段 E 处置**：**不改动功能与布局**，仅受全局暗黑基础变量兜底；视觉与大屏联动留待后续大屏阶段处理。

---

### 页面 12–15：组织与系统管理（4 个保留复用 Legacy 页面，E8 兼容收口）

统一权限：`authority: ['system.manage']`，后端全部 `@BusinessPermission("system.manage")`。

| 页面 | 保留内容 | 阶段 E 必改项 | 专项验收标准 |
| --- | --- | --- | --- |
| **12. 部门管理**<br>(`DepartmentManagementView.vue`) | 部门 CRUD、启停、全部/指定楼栋范围配置、成员跳转 | ① 后端可选楼栋源对齐 `site_building`（不再因空楼栋无点位而选不到）；② 暗黑模式兼容 | 新建空楼栋后部门抽屉立即可选；停用部门后任职实时失效；明暗主题可读 |
| **13. 角色权限**<br>(`RoleManagementView.vue`) | 角色 CRUD、权限树勾选（读/写级联） | ① `rolePermissionTree.ts` 补入 `spatial-management`；② 修复 `.perm-node` 暗黑模式发白 | `masterdata.manage` 对应页面节点完整；不可编辑 `admin` 角色；明暗主题可读 |
| **14. 用户管理**<br>(`UserManagementView.vue`) | 业务人员 CRUD、多部门×角色任职、FastAPI 认证账号绑定与重置密码、权限来源查询 | ① 暗黑模式兼容；② 核对重置密码/撤权后实时生效 | 禁停用自身或撤自身 `admin`；撤权后同会话写接口立即 403；明暗主题可读 |
| **15. 系统配置与审计**<br>(`SystemManagementView.vue` + `BusinessAdministrationView.vue`) | 数据字典、Agent API 设置、三段操作审计（系统管理/认证/业务） | ① **下线/隐藏在 Vben 中无效的「菜单配置」Tab**（保留后端接口）；② 修复暗黑模式大面积白底 | 页面仅显示「数据字典」「Agent API」「操作审计」3 个生效 Tab；三段审计分页筛选正常；明暗主题可读 |

---

## 四、旧视图退场与清理清单

为避免同一功能保留两套代码，随阶段 E 推进按以下规则清理：

1. **E1 立即删除（Vben 模板未使用文件）**：`admin-vben/apps/web-antd/src/views/demos/`、`views/dashboard/analytics/`、`views/dashboard/workspace/`、4 条未用认证模板页及路由。
2. **E4 删除（已被原生页替代或已孤立）**：`frontend/apps/admin/src/views/` 下的 `DashboardView.vue`、`OverviewDashboardView.vue`、`ComplianceTrendsView.vue`、`AccessStatusView.vue`、`PurchaseWorkbenchView.vue`、`PurchaseRequestView.vue`、`ApprovalView.vue`、`PurchaseOrderView.vue`、`EquipmentLedgerView.vue` 及对应旧单测。
3. **E5–E7 随迁随删**：原生页验收通过后立即删除 `InspectionWorkbenchView.vue`、`TodoView.vue`、`RemediationView.vue`、`FacilityOperationsView.vue`、`CoverageView.vue`、`FacilityCatalogView.vue` 及对应旧单测。
4. **最终形态**：`frontend/apps/admin` 仅作为 6 个保留视图（`EquipmentSetupView`、`SceneModelAssetsView`、`DepartmentManagementView`、`RoleManagementView`、`UserManagementView`、`SystemManagementView` + `BusinessAdministrationView`）及共享 API/Hook 的组件来源，不再作为独立后台运行。

---

## 五、与 `DEVELOPMENT_PLAN.md` 阶段 E 映射

| 阶段 E 任务 | 对应本规格章节 |
| --- | --- |
| **E0** 补记轮次与严格审核 | 依据本规格发现的权限漏洞（`SpatialController.tree`、`markPendingScrap`）列入审核清单 |
| **E1** 工程基线（CI / 模板清理 / E2E 适配） | §1.5、§三-页面 0、§四-1 |
| **E2** 术语与架构文档 | §1.1、§三-页面 9（文案改为「片区」） |
| **E3** 后端统一片区过滤 | §1.3、页面 1/2/3/4/6/7/8/9 后端配合项 |
| **E4** 器材台账原生化 + 总览/采购重设计 | §三-页面 1、页面 2、页面 3、§四-2 |
| **E5** 巡检与整改原生化 + 扫码巡检独立页 | §三-页面 4、页面 5、§四-3 |
| **E6** 设施运行与停用原生化 | §三-页面 6、§四-3 |
| **E7**（建议）点位配备与消防设施档案原生化 | §三-页面 7、页面 8、§四-3 |
| **E8** 低频管理页暗黑兼容与修复 | §1.4、§三-页面 10、页面 12–15 |
| **E9** 收口审核与答辩动线回归 | §1.5 全量 6 条底线 + 完整答辩演示动线 |
