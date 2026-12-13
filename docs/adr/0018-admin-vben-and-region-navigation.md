# 0018. 管理后台迁移至 Vue Vben Admin v5 与按片区组织导航菜单

日期：2026-12-13  
状态：已采纳

## 背景

原管理后台（`frontend/apps/admin`）采用自建布局与轻量组件，随着多楼栋、多业务工作台（采购、巡检与整改、设施停用、总览图表、空间层级）复杂度提升，需要更完整的企业级中后台外壳、明暗双主题与按园区分区组织业务的导航结构。

## 决策

1. **后台应用主框架迁移至 `admin-vben/apps/web-antd`（Vue Vben Admin v5）**：
   - 开发与构建端口继续保持 `/admin/`（`4001`），通过 Vite alias 渐进复用旧后台遗留视图与共享包（`@legacy-admin`、`@shared`）。
   - 核心业务页面（总览看板、器材台账、采购流程、巡检与整改、设施运行与停用、点位配备、消防设施档案、空间架构管理）逐步原生重构为 Vben v5 页面，并随迁移完成删除对应的旧视图与旧测试；低频管理页（台账导入、三维模型资产、部门/角色/用户/系统管理）保留复用并做暗黑模式兼容。
   - 扫码巡检（`/mobile-inspection`）作为无 `BasicLayout` 外壳的独立路由，保障 390px 窄屏触控体验。
2. **引入「片区（Region）」作为顶级导航与筛选维度**：
   - 空间层级统一为：**机构 → 片区（`site_region`） → 楼栋（`site_building`） → 楼层 → 区域 / 点位（`placement_location`）**。
   - 界面与文档统一称 `site_region` 为「片区」，与设施的「保护区域」「影响区域」及点位内的「区域」区分；代码与数据库字段沿用 `Region` / `region_id`。
   - 运行时由 `/api/spatial/tree` 动态生成片区业务子菜单（`regionRoutes.ts`）。
3. **片区不是权限边界**：
   - 数据访问授权继续严格遵循 [ADR 0015](0015-authorize-actions-through-department-assignments.md) 的「部门任职 × 楼栋」模型（`BusinessDataScope`）。
   - `/api/spatial/tree` 与所有带 `regionId` / `building` / `floor` 筛选参数的业务接口，均须先将空间筛选条件解析为点位集合，再与 `BusinessDataScope.current().locationIds()` 取交集，交集为空返回空结果。

## 影响

- **正面**：三端（Agent 对话、Vben 管理后台、3D 大屏）视觉与主题体系一致，按片区切换业务不串数据，且权限边界清晰不膨胀。
- **代价与约束**：`frontend/apps/admin` 在阶段 E 过渡期内保留作为低频组件库；`admin-vben` 侧边栏由 `firesafety.ts` 与 `regionRoutes.ts` 驱动，旧版「菜单配置」Tab 在 Vben 中下线隐藏。
