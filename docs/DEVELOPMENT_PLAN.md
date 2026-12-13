# 消防器材全生命周期管理系统 — 统一开发计划清单

> **状态**：现行权威总计划（2026-12-07 启用，取代 [REBUILD_PLAN.md](REBUILD_PLAN.md) 与 [LOBBY_DISPLAY_AND_ADMIN_PLAN.md](LOBBY_DISPLAY_AND_ADMIN_PLAN.md) 中的分散规划）。
> **定位**：面向单一园区/校园的消防器材全生命周期合规管理与类政务数字化展示平台，服务于毕业设计答辩、作品集展示与完整闭环交付。

---

## 一、核心原则与架构边界

1. **已定基线与技术栈**
   - **三端前端（`frontend/`）**：Vue 3 + Ant Design Vue + Three.js（`@fe/admin`、`@fe/agent`、`@fe/display`）。
   - **双后端 + Agent**：Spring Boot ERP（`java-backend/`）+ FastAPI/LangGraph/MCP（`src/`）+ PostgreSQL（三库共用单实例）+ OpenSandbox。
   - **主部署拓扑**：采用 **本地数据库 + 云端算力/存储混合架构**：
     - **本地运行（本机 + 本地 Docker）**：PostgreSQL（三库同实例，彻底消除公网/SSH 波动对核心业务与会话的影响）及全部应用进程（Java ERP、FastAPI、MCP、Async Agent、三端前端）。
     - **云端 ECS（`8.134.88.61`）**：OpenSandbox（代码/报告沙箱执行）+ MinIO 对象存储（存储图片、`.glb` 模型文件、视频等非结构化数据）。
     - 暂不改造 `async-agent` 的 `langgraph_cli dev` 运行方式。
2. **明确不做的事项（防膨胀红线）**
   - 不在系统内自建「运行时大模型实时生成 GLB」管道（统一采用离线生成/建模后通过现有模型资产库上传）。
   - 不开发自由 CAD 级楼层轮廓编辑器与三维空间碰撞检测。
   - 不将混合云以外的多机高可用、分布式事务框架（如 Seata）引入当前千人以内单机构架构。

---

## 二、当前已就绪能力（基线盘点）

- [x] **器材个体生命周期闭环**：采购申请 → 审批 → 采购单 → 批次入库生成独立编号 → 启用/调拨/巡检/维保/报废（六态状态机 + 乐观锁 + 幂等键 + 审计）。
- [x] **到期引擎与主动待办**：型号周期配置、30/15/7 天三档时间窗、`@Scheduled` 扫描、待办列表与角标、报告上传预填草稿。
- [x] **消防设施运行与停用**：设施/回路/保护区拓扑、突发故障与计划停用、版本化审批、分区复验、证据包归档。
- [x] **部门任职 RBAC 与系统管理**：多角色 × 平级部门 × 多任职交集授权（[ADR 0015](adr/0015-authorize-actions-through-department-assignments.md)）、菜单树授权、字典、双库审计与 Agent API 设置。
- [x] **3D 模型资产与楼栋级大屏**：GLB 2.0 校验（16 MiB 上限 / 256 MiB 配额）、草稿预览、园区/单栋模板绑定发布、匿名公开投影（`/display/`）。
- [x] **三大业务工作台**：采购与入库、巡检与整改、设施运行与停用工作台，以及 390px 窄屏扫码巡检入口。

---

## 三、现行开发计划清单

### 阶段 A：工程基线加固与入口收敛（必须完成，预计 3–5 天）

> 目标：消除测试盲区、清理历史冗余、统一后台入口，为后续 3D 深化与 UI 重设计扫清返工障碍。

- [x] **A1. 修复 Python 离线测试隔离**
  - **任务**：排查 `tests/test_agent_connection_settings.py` 等用例在未显式设置 `PYTHON_DOTENV_DISABLED=1` 时加载 `.env` 阻塞的问题，在测试基类/夹具中默认隔离 `.env` 与外部网络请求。
  - **依赖**：无。
  - **验收标准**：直接执行 `PYTHONPATH=src python -m unittest discover -s tests -p "test_*.py"` 无需额外环境变量即可在离线环境全量跑完并退出码为 0。

- [x] **A2. 恢复基础 GitHub Actions CI 流水线**
  - **任务**：在 `.github/workflows/` 新增基础验证工作流，自动运行 Java 编译与单元测试（含 Testcontainers PostgreSQL 测试，利用 Linux Runner 自带 Docker）、Python 离线单元测试、前端 `npm test && npm run build` 与三端 `typecheck`。
  - **依赖**：A1。
  - **验收标准**：每次 Push / PR 自动触发且全绿；Java Testcontainers 用例在 CI 中实际执行而非跳过。

- [x] **A3. 配置安全默认值与文档链接修复**
  - **任务**：将 `java-backend/src/main/resources/application.yml` 中 `firesafety.init.insert-sample-data` 默认值改为 `${FIRESAFETY_INIT_INSERT_SAMPLE_DATA:false}`（`start_web.py` 本地开发按需显式开启）；修复 `deploy/DEPLOY.md` 中失效的 `../doc/PUBLIC_DISPLAY.md` 链接。
  - **依赖**：无。
  - **验收标准**：独立启动 Java JAR 不再默认向空库写入演示数据；文档内无失效相对路径。

- [x] **A4. 收敛后台旧路由与清理原型残留**
  - **任务**：将 [router/index.ts](../frontend/apps/admin/src/router/index.ts) 中的旧版独立页面路由（`/purchase-requests`、`/approvals`、`/purchase-orders`、`/todos`、`/remediations`）重定向至三大工作台对应阶段 Tab，清理重复视图与冗余测试；删除遗留 React 原型目录 `frontend/prototypes/proui` 及 `frontend/package.json` 中的 `prototype:proui` 脚本。
  - **依赖**：无。
  - **验收标准**：后台菜单与路由无功能重复入口；三大工作台 E2E 回归（`tests/e2e_workbench_browser.cjs`、`tests/e2e_scoped_purchase_browser.cjs`）通过；`npm test && npm run build` 通过。

- [x] **A5. 优化前端构建分包**
  - **任务**：在 `@fe/admin` 与 `@fe/display` 的 Vite 配置中通过 `manualChunks` 拆分 `three`、Ant Design Vue 等大型依赖，缓解单包 > 500 kB 加载压力。
  - **依赖**：A4。
  - **验收标准**：`npm run build` 正常产出，首屏入口 JS 体积较当前（893 kB）显著下降，功能无回归。

---

### 阶段 B：轻量级「楼栋 → 楼层点位」3D 展示深化（建议完成，预计 1–2 周）

> 目标：满足类政务数字化大屏展示需求，实现从园区 3D 全景下钻到楼层消防器材定位与风险状态呈现，同时把工作量控制在可控范围内。

- [x] **B1. 扩展模型资产与楼层展示数据结构**
  - **任务**：扩展 `scene_type` 字典或绑定元数据，支持为楼栋关联楼层平面资源（离线 AI 生成或建模导出的楼层 GLB 模型，或 2.5D/SVG 楼层底图），并复用现有 `placement_location`（楼栋、楼层、房间/区域）字段建立器材点位映射。
  - **依赖**：阶段 A 完成（或与 A 并行，不阻塞 A）。
  - **验收标准**：数据库迁移脚本幂等可执行；Java 单元测试与 Postgres 集成测试覆盖楼层绑定与公开脱敏投影（不泄露内部人员与审批细节）。

- [x] **B2. 后台场景编辑器支持楼层点位绑定**
  - **任务**：在管理员场景搭建工作台支持为已绑定楼栋配置楼层列表及器材点位坐标标记（点击楼层底图/模型放置或绑定已有 `placement_location`），支持预览与发布快照保存。
  - **依赖**：B1。
  - **验收标准**：管理员可为一个楼栋配置至少 2 个楼层的模型/底图并绑定点位，保存草稿与发布后快照数据完整可追溯。

- [x] **B3. 大厅大屏（`/display/`）实现楼栋 → 楼层下钻交互**
  - **任务**：访客在大屏点选楼栋后，可进一步切换楼层查看该楼层消防器材分布点位及状态着色（正常/临期/超期/异常），支持返回楼栋全景与园区全景，模型加载失败时仍保留纯数据列表降级展示。
  - **依赖**：B2。
  - **验收标准**：`@fe/display` 单元测试与浏览器端到端验收通过；使用离线生成的真实/半真实园区与楼层 GLB 完成视觉与交互检查。

---

### 阶段 C：核心外部实测、云端存储与性能验收门禁（必须完成，预计 4–6 天）

> 目标：补齐毕设答辩与工程交付最核心的真实数据证据，严禁以合成冒烟或本机估算替代。

- [x] **C0. 接入云端 MinIO 对象存储**
  - **任务**：在云主机部署 MinIO 服务（或兼容 S3 端点），并在后端接入 MinIO 客户端，用于统一存储图片、`.glb` 模型文件与视频等大对象，数据库仅保留元数据与对象键。
  - **依赖**：云主机端口/网络可用。
  - **验收标准**：支持 `.glb` 模型与图片上传至云端 MinIO 并经后端校验下载，配额与权限边界不变。

- [x] **C1. 完成 80 条 Agent 评测集真实模型实测**
  - **任务**：按 [EVALUATION.md](EVALUATION.md) 在混合云/隔离演示环境接入真实 DeepSeek 模型、MCP 与 OpenSandbox，启用本地 JSONL Trace 收集器（`MYAGENT_LOCAL_TRACE_PATH`），完整执行 `eval/cases.json` 全部 80 条用例（工具选择 30、参数抽取 25、越权与幻觉 15、多轮与恢复 10）。
  - **依赖**：阶段 A 完成；需可用的模型 Key、MCP 与 OpenSandbox。
  - **验收标准**：执行 `python -B -m eval.run --observations <run.json> --output <score.json> --require-complete` 返回退出码 **0**（0 条 `missing`），沉淀真实准确率、幻觉率、越权拦截率与失败模式分析报告（见 [C1_EVALUATION_REPORT.md](C1_EVALUATION_REPORT.md)）。

- [x] **C2. 完成混合云环境真实模型端到端与性能压测**
  - **任务**：在混合云（本地 Docker PostgreSQL + 云端 OpenSandbox 与 MinIO，本地应用）下导入真实/离线生成园区与楼层 GLB，完整跑通采购、巡检（含 390px 窄屏扫码与报告预填）、设施停用、跨楼栋撤权及大屏展示链路；运行 `tests/benchmark_erp.py` 采集真实延迟与吞吐基线。
  - **依赖**：阶段 B（至少 B3 或真实园区 GLB 准备完毕）。
  - **验收标准**：全部 E2E 脚本通过；输出带并发数、QPS、P50/P95/P99 及云侧内存/磁盘水位的压测报告（见 [C2_ACCEPTANCE_AND_BENCHMARK.md](C2_ACCEPTANCE_AND_BENCHMARK.md)）。

---

### 阶段 D：Apple Design 三端全量视觉重设计（阶段 C 通过后启动，预计 1–2 周）

> 目标：严格遵循 [FRONTEND_DESIGN_STANDARD.md](FRONTEND_DESIGN_STANDARD.md) 与 `.agents/skills/apple-design/SKILL.md` 的前置门槛，在功能与核心实测全部收口后执行三端体验升级。

- [x] **D1. 三端基线审计与设计样例评审**
  - **任务**：对 `@fe/admin`（含移动巡检）、`@fe/agent`、`@fe/display` 做桌面/窄屏/大屏基线审计，输出问题清单；统一 `packages/shared/styles/design-tokens.css` 与 Ant Design Vue 主题映射。
  - **依赖**：阶段 A4（路由已收敛）、阶段 C 验收通过。
  - **验收标准**：产出重设计前后对照清单、HIG 参考章节记录及统一语义 Token 规范（见 [D1_DESIGN_AUDIT_AND_TOKENS.md](D1_DESIGN_AUDIT_AND_TOKENS.md)）。

- [x] **D2. 分应用迁移与 WCAG 2.2 AA / 业务回归验收**
  - **任务**：依次完成 `@fe/display`、`@fe/agent`、`@fe/admin`（含三大工作台与移动巡检）页面迁移；确保状态不仅靠颜色区分、支持键盘可达与可见焦点、尊重 `prefers-reduced-motion`、适配目标桌面/390px 窄屏/大屏分辨率。
  - **依赖**：D1。
  - **验收标准**：`npm test && npm run build` 与三端 `typecheck` 全绿；核心业务、权限边界、图表导出与 3D 交互 E2E 回归零退化；将 [FRONTEND_DESIGN_STANDARD.md](FRONTEND_DESIGN_STANDARD.md) 状态更新为「已实施」。

---

### 阶段 E：后台管理系统（`admin-vben`）收口（2026-12-13 启用，当前执行阶段）

> 目标：把已迁移到 Vue Vben Admin v5 的后台按「片区」导航收口为答辩可演示、可回归、文档一致的版本。本阶段只做后台；Agent 评测重跑、大屏与三维模型资产、新业务功能暂缓。逐页详细设计、现状审查与验收标准以 [ADMIN_PAGE_SPEC.md](ADMIN_PAGE_SPEC.md) 为准。
>
> **术语**：「片区」指机构内的园区分区（代码沿用 `Region` / `region_id`），层级为 机构 → 片区 → 楼栋 → 楼层 → 区域（点位）；与「保护区域」「影响区域」及点位内的「区域」不是同一概念。片区仅为界面筛选维度，**不是权限边界**，授权仍以部门任职 × 楼栋为准（[ADR 0015](adr/0015-authorize-actions-through-department-assignments.md)）。

- [x] **E0. 补记轮次与严格审核**
  - **任务**：在 `CURRENT_ACCEPTANCE_STATUS.md` 补记第 22 轮之后的 Vben 迁移、片区层级、采购流程重做等提交；对最近五轮执行严格审核（权限与楼栋隔离、数据迁移、浏览器关键链路、测试证据）。
  - **依赖**：无。
  - **验收标准**：轮次与审核结论入档；阻断性问题先修复并复验。

- [x] **E1. 修复工程基线（CI 与 E2E 先行）**
  - **任务**：`.github/workflows/ci.yml` 支持 pnpm 安装并执行 `admin-vben` 的构建、类型检查与测试；清理未挂载的 Vben 模板页（`demos/antd`、`dashboard/analytics`、`dashboard/workspace`）；`tests/e2e_*.cjs` 适配新后台页面结构。
  - **依赖**：E0。
  - **验收标准**：CI 全绿；现有工作台、跨楼栋撤权、窄屏巡检 E2E 在新后台上通过。

- [x] **E2. 术语与架构文档**
  - **任务**：`CONTEXT.md` 增加「片区」；新增 ADR 0018（后台迁移至 Vben 与按片区组织菜单）；界面中指园区分区的「区域」文案改为「片区」。
  - **依赖**：无。
  - **验收标准**：文档与界面术语一致，无新旧「区域」混用。

- [x] **E3. 后端统一片区过滤**
  - **任务**：新增一处公共解析，将可选 `regionId` / `buildingId` / `floor` 解析为点位集合并与 `BusinessDataScope` 取交集，复用现有按点位列表查询；器材台账、巡检、设施等分页接口复用；「含在库待启用」同样受权限约束。参数全部可选、向后兼容。
  - **依赖**：E1。
  - **验收标准**：Java 单元测试与 PostgreSQL 集成测试覆盖片区过滤、受限账号与分页总数正确。

- [x] **E4. 器材台账原生化**
  - **任务**：以 `views/firesafety/purchase` 为范式实现原生页面；默认仅显示本片区已绑定点位器材，提供「含在库待启用」开关；隐藏的全局路由指向「全部片区」视图；删除被替代的旧视图与旧测试。
  - **依赖**：E3。
  - **验收标准**：纯逻辑 vitest、构建与类型检查通过；浏览器核对明暗主题、切换片区不串数据与启用/调拨等操作。

- [x] **E5. 巡检与整改原生化 + 扫码巡检独立页**
  - **任务**：原生实现待办、巡检、异常整改与复核闭环；扫码巡检改为不带后台框架的独立路由。
  - **依赖**：E3。
  - **验收标准**：同 E4，并通过 390px 窄屏巡检 E2E。

- [x] **E6. 设施运行与停用原生化**
  - **任务**：原生实现故障与计划停用、方案审批、分区恢复与证据归档。
  - **依赖**：E3。
  - **验收标准**：同 E4，并通过设施 E2E 与 MCP 权限一致性复验。

- [x] **E7.（建议）点位配备与消防设施档案原生化**
  - **任务**：以只读查询为主的轻量迁移，接入片区筛选。
  - **依赖**：E3。
  - **验收标准**：同 E4。

- [x] **E8. 低频管理页暗黑兼容**
  - **任务**：保留复用的「台账导入与巡检设置」「部门管理」「角色权限」「用户管理」「系统配置与审计」改用主题变量，消除硬编码浅色。
  - **依赖**：E1。
  - **验收标准**：明暗主题下可读、不白屏，增删改查无报错。旧 `@fe/admin` 最终仅作为这些页面的组件来源，不再单独运行。

- [x] **E9. 收口审核与答辩动线回归**
  - **任务**：准备含至少 2 个片区的演示数据；按「采购 → 入库 → 台账启用 → 巡检异常 → 整改复核 → 设施停用 → 跨楼栋撤权」全链路回归；更新验收记录与相关文档。
  - **依赖**：E4–E8。
  - **验收标准**：全部 E2E 通过并入档，切换片区演示不串数据。

---

## 四、整体里程碑依赖图

```mermaid
flowchart LR
    A["阶段 A：工程基线加固与入口收敛<br/>(CI / 测试隔离 / 路由合并)"] --> B["阶段 B：轻量级楼层 3D 点位下钻<br/>(离线 GLB + placement_location)"]
    A --> C["阶段 C：80 条 Agent 实测与混合云压测<br/>(强制收口门禁)"]
    B --> C
    C --> D["阶段 D：Apple Design 三端视觉重设计<br/>(功能收口后启动)"]
    D --> E["阶段 E：admin-vben 后台收口<br/>(片区导航 / 原生页面 / CI)"]
    E --> F["阶段 F：大厅大屏三维联动改版<br/>(全屏 3D / 两侧悬浮栏 / 双向联动)"]
```

---

## 五、优先分级总览

| 类别 | 包含事项 | 说明 |
| --- | --- | --- |
| **必须完成（P0/P1）** | 阶段 A（A1–A5）、阶段 C（C1–C2） | 决定工程可信度、回归安全与答辩真实数据支撑 |
| **当前执行** | 阶段 E（E0–E6、E8–E9 必须；E7 建议） | 后台答辩主链路收口；Agent 评测重跑与大屏暂缓 |
| **阶段 E 后规划** | 阶段 F（F1–F4，见 [DISPLAY_INTERACTIVE_DESIGN.md](DISPLAY_INTERACTIVE_DESIGN.md)） | 大厅大屏改版为全屏深色 3D + 两侧功能栏双向联动（设计已定稿，待阶段 E 验收后启动） |
| **建议完成（P1/P2）** | 阶段 B（B1–B3）、阶段 D（D1–D2） | 提升类政务数字化展示效果与三端视觉交互一致性 |
| **暂缓 / 删除** | 系统内实时大模型生成 GLB、全栈上云改造 `async-agent`、自由楼层 CAD 编辑器、`proui` 原型 | 避免研发失焦与过度工程化 |
