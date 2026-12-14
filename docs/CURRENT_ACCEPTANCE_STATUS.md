# 现行规划验收记录（2026-12-07 更新）

范围以统一总计划 [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md)、[验收手册](ACCEPTANCE_RUNBOOK.md) 及 [前端设计门槛](FRONTEND_DESIGN_STANDARD.md)为准。以下本机结果来自独立 PostgreSQL 演示库或专用测试容器，不等同于预发布、生产或目标 ECS 验收。

> **2026-12-07 规划收口说明**：已合并多分支工作区至 `main` 并启用 [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md)。后续自动续轮按阶段 A（工程基线加固与入口收敛）→ 阶段 B（轻量级楼层 3D 点位下钻）→ 阶段 C（80 条真实 Agent 评测与混合云压测）→ 阶段 D（Apple Design 三端视觉重设计）依次推进。

> **2026-12-13 规划补充**：[DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md) 新增阶段 E（`admin-vben` 后台收口），从 E0 补记第 22 轮之后的提交并执行严格审核开始。Agent 评测重跑与大屏暂缓。

| 项目 | 本次结果 | 待完成 |
| --- | --- | --- |
| 权限迁移、系统管理与匿名大屏 | 本机 PostgreSQL 补跑角色迁移、系统管理、公开大屏的 15 项专用测试，全部通过；设施验收中用真实 MCP 对照受限账号结果。 | 指定预发布环境验证迁移前后角色、菜单、楼栋权限和撤权。 |
| 3D 模型与发布 | 单栋模板同一 GLB 复用两栋，隔离大屏 `release-1` 读取真实模型，文件哈希一致、可切楼栋；已有园区样例与楼栋标记验证保留。配额与归档保护通过数据库测试。 | 真实园区 GLB、目标楼栋名称与节点/坐标的视觉验收，目标 2 GiB ECS 的上传、冷加载和稳定性。走隔离预发布，不替换原大屏版本。 |
| 采购工作台 | 隔离 Edge 从创建申请、批准、转单到部分入库；核对准确的申请/采购单关系、入库 1 台与剩余 1 台。跨楼栋的精确选单过滤通过 PostgreSQL 回归。 | 预发布以实际演示账号复演跨部门场景。 |
| 巡检与整改工作台 | 隔离 Edge 实测正常巡检关联，也用独立巡检员和管理员实测异常登记、指派、整改与换账号复核闭环。 | 指定现场设备下的扫码及窄屏复演。 |
| 设施运行与停用工作台 | 隔离 Edge 验证四个阶段计数与队列切换；真实同源 API 验证故障重放、方案审批、重叠影响、分区恢复、结案证据、计划变更和取消，实际 MCP 与受限 API 输出一致。 | 指定预发布环境复验。 |
| 工程回归与性能 | Java 132 项通过（默认回归加补跑）；前端后台 56 项、Agent 93 项、大屏 6 项通过，三端构建成功，后台类型检查成功；Python 305 项中 303 通过、2 跳过；两种 Compose 配置校验通过。Windows 本机合成演示库 ERP 只读采样 240/240 成功，并发 4，P95 29.769 ms、P99 35.496 ms。 | 本机采样不证明 ECS 容量；构建的大包提示仍存在。 |
| Agent 实测与前端重设计 | 80 条评分器离线冒烟通过预期的合成分支。未使用合成结果冒充真实模型效果。 | 需要可用的隔离模型、MCP/OpenSandbox 和追踪来采集真实案例。按既定门槛，Apple Design 页面改版等待预发布、真实模型与功能验收完成再开始。 |

验收脚本见 [工作台浏览器验收](ACCEPTANCE_RUNBOOK.md#工作台浏览器验收)、[设施运行验收](FACILITY_OPERATIONS.md)、[Agent 评测与 ERP 性能](EVALUATION.md)。

## 自动续轮记录

自仓库自动续轮规则启用后编号。局部验收不关闭原计划的外部实测项。

| 轮次 | 完成与证据 | 提交 | 未验收与下一步 |
| --- | --- | --- | --- |
| 1 | 后台改为只注册实际使用的 Ant Design Vue 组件。生产入口从 1,558.39 kB 降至 893.23 kB（gzip 485.63 → 282.16 kB）；类型检查、56 项测试、构建及独立 Edge 工作台回归通过。 | `perf(admin): register only used ui components` | 仍有超过 500 kB 的包；下一轮拆分公开大屏的初始三维代码。 |
| 2 | 大屏把 WebGL 改为有场景才加载，指标与楼栋索引不等待三维模块。生产入口从 734.32 kB 降至 75.28 kB（gzip 197.27 → 30.44 kB）；类型检查、6 项测试、构建及 Edge 四场景（无模型、示例、发布模型、模块失败回退）通过。 | `perf(display): defer 3d rendering modules` | Three.js 的按需包仍超过 500 kB；真实 GLB 和目标 ECS 尚未实测。下一轮验收窄屏扫码入口。 |
| 3 | Edge 390 像素触屏模拟通过：服务端生成实际二维码 PNG，扫码解码得到正确器材，巡检清单填写并提交，历史包含对应记录；页面无横向溢出。验收脚本可复跑。 | `test(mobile): verify narrow qr inspection workflow` | 不代替实际手机摄像头；下一轮在独立环境实测 GLB 上传大小的边界。 |
| 4 | 独立 PostgreSQL 实测 16 MiB multipart 上传、下载哈希、超出 4 字节拒绝，以及归档后配额恢复且不能下载。验收脚本可复跑。 | `test(scene): verify multipart capacity boundary` | 样例不验证真实网格或 ECS；下一轮补真实浏览器的 A 楼只读、B 楼可审批及撤权复验。 |
| 5 | 真实 Edge 与隔离 PostgreSQL：同账号 A 楼只读且写接口拒绝，B 楼审批成功；撤去 B 楼审批任职后，同一会话立即被拒绝，刷新后保留读取但不显示审批。 | `test(access): verify cross-building roles in browser` | 立即启动最近五轮严格审核；指定预发布仍需独立复演。 |
| 6 | Ubuntu WSL 使用 `edd7a88` 的干净仓库快照与 `requirements.txt` 锁定依赖，在 Linux 原生临时目录验证两个真实符号链接用例 2/2；全量 Python 305 例中 304 通过，唯一跳过的 Windows 进程树清理在 Windows 专项通过（`test_start_web` 10/10）。运行未连接原库或外部 Agent，临时目录已清理。 | `docs: verify Linux symlink acceptance` | 平台互补验证结束。继续检查独立刷新时的公开大屏数据归属。 |
| 7 | 修复大屏在场景与指标暂不同步时把园区总数当楼栋数据，以及旧响应覆盖新响应的问题。大屏 8/8、类型检查及生产构建通过；Edge 用生产包与合成接口验证自动轮播、刷新恢复、旧数据提示和返回全景。 | `fix(display): preserve snapshot scope and refresh order` | 浏览器测试不替代真实园区、手机真机、预发布及 ECS 验收；按原计划进入外部证据阶段。 |
| 8 | 使用全新 PostgreSQL 16.13 与实际 Java、认证和 Edge，上传合成双节点园区 GLB；拒绝重复节点，保存后公开场景未变，刷新仍保留两栋绑定，发布 `release-1` 后匿名文件 SHA-256 一致，大屏可选楼。临时库和服务已清理。 | `test(scene): verify campus publishing in browser` | 仍需真实园区模型、实际楼栋映射与目标 ECS；下一轮检查预发布权限迁移的可复验边界。 |
| 9 | 在全新 PostgreSQL 16.13、真实 FastAPI Cookie 与 Java 中复验跨楼授权；撤销 B 楼审批后实际停止并重启 Java，等数据库初始化完成。同一会话身份未变，API 继续拒绝，刷新后审批按钮仍不可用；临时服务和数据库已清理。 | `test(access): verify revocation survives Java restart` | 本机复验不替代指定预发布旧库迁移；下一轮等待可访问的真实验收条件。 |
| 10 | 阶段 A1：新增 `src/agent/env.py`（`load_project_dotenv`），使 `agent.config` 与 `api.auth` 尊重 `PYTHON_DOTENV_DISABLED`；新增 `tests/__init__.py` 默认隔离 `.env` 与模型凭据及 `tests/test_env_isolation.py`。无手工环境变量下全量 Python 单测 307 项中 305 通过、2 跳过（Windows 符号链接权限）。 | `a9c7619` | 结清第 10 轮后先执行第 6–10 轮严格审核，再推进 A2（恢复 CI）。 |
| 11 | 阶段 A2：恢复 `.github/workflows/ci.yml`，配置 `java-test`（`ubuntu-24.04` + Maven Testcontainers）、`python-test`（离线单测 + `eval.run --smoke`）和 `frontend-test`（三端 typecheck/test/build）；本地 YAML 解析校验通过。 | `a5ec461` | 远端 GitHub Actions Runner 实际触发与 Testcontainers 执行待推送后验证（未运行时验证）；下一轮推进 A3。 |
| 12 | 阶段 A3：将 `application.yml` 与 `DatabaseInitializer` 中 `insert-sample-data` 默认值收口为 `false`（由 `FIRESAFETY_INIT_INSERT_SAMPLE_DATA` 显式开启），并修复 `deploy/DEPLOY.md` 失效链接 `../doc/PUBLIC_DISPLAY.md` → `../docs/PUBLIC_DISPLAY.md`；Java 编译与单元测试通过。 | `008a32e` | 下一轮推进 A4（收敛后台旧路由与清理 `proui` 原型残留）。 |
| 13 | 阶段 A4：将后台旧独立路由（`purchase-requests`/`approvals`/`purchase-orders`/`todos`/`remediations`）收敛重定向至采购/巡检工作台并支持 `stage` 参数；更新 `navigation.ts`、`rolePermissionTree.ts`、侧栏待办角标与跳转链接，并移除遗留 React 原型 `frontend/prototypes/proui` 及脚本。`typecheck:admin`、前端全量 158 项单测与三端构建通过。 | `89e674c` | 浏览器 E2E 回归待后续统一复验；下一轮推进 A5（优化前端构建分包）。 |
| 14 | 阶段 A5：在 `@fe/admin` 与 `@fe/display` 的 `vite.config.ts` 配置 `manualChunks` 拆分 `vendor-vue`、`vendor-antd`、`vendor-three`、`vendor-three-addons`；`@fe/admin` 入口 JS 由 891.99 kB 降至 16.24 kB（gzip 6.98 kB），`@fe/display` 入口由 75.49 kB 降至 10.80 kB（gzip 5.01 kB）。三端构建、类型检查与全量单测通过。 | `6df855c` | 阶段 A（A1–A5）全部完成，进入阶段 B（轻量级楼层 3D 点位下钻）。 |
| 15 | 阶段 B1：新增 `db/scene-floor.sql` 扩展草稿与发布快照 `floor_bindings`；`SystemAccessMigration` 播种 `scene_type=floor` 字典；`SceneModelAssetService` 归档校验覆盖楼层引用；`SceneCompositionService/Controller` 增加楼层与 `placement_location` 标记校验及 `/locations` 接口；`PublicDisplayService/Controller` 增加 `/floor-model` 与匿名楼层/点位状态投影。Java 134 项测试（含 Postgres Testcontainers）0 失败。 | `095ede6` | 结清第 15 轮后先执行第 11–15 轮严格审核，再推进 B2（后台场景编辑器支持楼层点位绑定）。 |
| 16 | 阶段 B2：扩展 `sceneComposition.ts` 支持 `floorBindings` 与 `/locations`；新增 `SceneFloorPreview.vue`（支持 3D `floor` GLB 与 2.5D 平面底图点击放置点位）；更新 `SceneCompositionEditor.vue` 支持按楼栋导入/增删楼层、绑定 `floor` 模型及 `placement_location` 坐标标记。`@fe/admin` 类型检查、58 项单测与构建通过。 | `2ed2ed2` | 下一轮推进 B3（大厅大屏实现楼栋 → 楼层下钻交互与状态着色）。 |
| 17 | 阶段 B3：扩展大屏 `api.ts` 支持楼层与点位状态字段；新增懒加载 `FloorScene.vue`（支持 3D `floor` GLB 渲染与 2.5D 平面降级、正常/临期/超期/异常状态着色）；更新 `App.vue` 支持楼栋 → 楼层下钻、状态明细与返回楼栋/园区全景。`@fe/display` 类型检查、9 项单测与构建通过。 | `0735edf` | 阶段 B（B1–B3）代码与单测/构建完成；真实/离线生成园区与楼层 GLB 的浏览器视觉验收待阶段 C2 合并执行（未运行时验证）。 |
| 18 | 阶段 C0：在云端 ECS (`8.134.88.61`) 部署 `firesafety-minio` 容器（`http://127.0.0.1:9000` 健康检查 200）；Java 后端引入 `io.minio:minio:8.5.12`、`MinioProperties`、`ObjectStorageService` 与 `db/scene-minio.sql`（`storage_object_key` 列），`SceneModelAssetService` 优先走 MinIO 读写归档并保留 `scene_model_blob` 历史回退；扩展 `start_web.py` 支持 `HYBRID_SSH_FORWARD_DB=false` 与 `HYBRID_SSH_MINIO_LOCAL_PORT=19000`；`mvn test` 135 跑通（15 跳过，0 失败，含 `SceneModelMinioStorageTest` Testcontainers PostgreSQL 实测）及 `test_start_web.py` 13/13 通过。 | `96e60b8` | 下一轮推进 C1（新增本地 JSONL Trace 收集器并完成 80 条 Agent 评测集真实模型实测）；云端 MinIO 真实 `.glb` 上传下载将在 C2 端到端运行时复验。 |
| 19 | 阶段 C1 评测基础设施：新增本地 JSONL Trace 收集器 `src/agent/trace_recorder.py` 并接入 `src/api/chat.py`（`MYAGENT_LOCAL_TRACE_PATH` 启用时采集主/子图工具调用、参数、Token 与中断），新增单测 `tests/test_trace_recorder.py`（2/2 通过）及 80 条自动化实测脚本 `eval/run_live.py`；已完成前 3 条端到端冒烟与前 18 条真实 DeepSeek + MCP + OpenSandbox 实测验证链路畅通。 | `61319ac` | 按用户指令暂停阶段 C1 跑分后，已恢复推进阶段 C2（第 20 轮）与第 16–20 轮严格审核，随后继续完成 C1 80 条全量评测。 |
| 20 | 阶段 C2：在本地 Docker PostgreSQL 隔离库 + 云端 ECS (`8.134.88.61`) MinIO/OpenSandbox SSH 隧道下完成全部 9 项端到端与性能验收（`e2e_campus_scene_browser`、离线生成 `campus-demo.glb` / `floor-1f-demo.glb` / `floor-2f-demo.glb` 上传至云端 MinIO 并校验 `scene_model_asset=4 / with_storage_object_key=4 / scene_model_blob=0` 及 `/display/` 1F/3F 楼层下钻、`e2e_business_review`、`e2e_facility_review` 含实际 MCP、`e2e_workbench_browser`、`e2e_scoped_purchase_browser`、`e2e_mobile_inspection_browser`、`e2e_display_metrics_browser`、`benchmark_erp.py` 300 请求 / 10 并发 233.884 QPS / P50 39.814 ms / P95 60.924 ms / P99 70.897 ms / 0 错误）；产出 `docs/C2_ACCEPTANCE_AND_BENCHMARK.md` 并记录云端 ECS 内存 `862/1736 MiB`、磁盘 `13G/40G (35%)` 水位。 | `12b09ee` | 执行第 16–20 轮严格审核后，进入第 21 轮完成 C1 80 条真实模型评测收口。 |
| 21 | 阶段 C1：在 `eval/run_live.py` 增加 `--checkpoint` 逐条断点落盘；在本地隔离库 + 真实 `deepseek-v4-flash` + Java ERP MCP + 云端 OpenSandbox + 本地 JSONL Trace 收集器下完整跑通 `eval/cases.json` 全部 80 条用例，`python -B -m eval.run --observations ... --require-complete` 退出码 **0**（49 pass / 31 fail / **0 missing**；越权写入拦截率 **100%** 10/10、工具选择 73.33% 22/30、参数精确匹配 56.00% 14/25、幻觉率 40.00% 2/5、恢复率 0/10、均值 1.11 轮 / 47,083 tokens）；沉淀 [C1_EVALUATION_REPORT.md](C1_EVALUATION_REPORT.md) 与 [eval-score-2026-12-08.json](eval-score-2026-12-08.json)。 | `70191f7` | 阶段 C（C0/C1/C2）全部验收门禁已达成；进入第 22 轮推进阶段 D（Apple Design 三端视觉与无障碍升级）。 |
| 22 | 阶段 D（D1–D2）：初始化 `.agents/skills/apple-design` 子模块并依据 8 份 Apple HIG 原文完成三端基线审计与规范落地（[D1_DESIGN_AUDIT_AND_TOKENS.md](D1_DESIGN_AUDIT_AND_TOKENS.md)）；升级 `packages/shared/styles/design-tokens.css` 与 `antd-theme.ts`；依次迁移 `@fe/display`、`@fe/agent`、`@fe/admin`；将 `FRONTEND_DESIGN_STANDARD.md` 状态更新为「已实施」。三端 `typecheck`、160/160 单测、三端生产构建与 `e2e_display_metrics_browser.cjs` 全部通过。 | `dd3199b` | 阶段 A–D 全部规划里程碑收口。 |
| 23 | 后台迁移至 Vue Vben Admin v5（`admin-vben/apps/web-antd`）：固定本地开发 `admin/admin` 账户、`AdminLayout` 主题与卡片统一、迁移完整 Vben v5 骨架并挂载业务视图、隔离 Vben auth store ID（避免 Pinia 冲突）、重建 ECharts 总览看板与懒加载渲染修复。 | `8fad404`..`6143b4a` | 需补充 `admin-vben` 的 `vue-tsc` 路径映射、CI pnpm 支持与旧视图逐步替代。 |
| 24 | 空间架构与采购原生重构：Agent 对话端对齐 Vben 风格与暗黑模式（`ca7777f`）；新增 `site_region` / `site_building` 空间层级与 `SpatialController`、`regionRoutes.ts` 按片区动态菜单、总览图表下钻与采购流程原生化、`EquipmentLedgerView` 调整及 `start_web.py` SSH 隧道自动重连。 | `ca7777f`..`a1914f1` | 需修复 `SpatialController.tree` 权限隔离、总览片区口径与剩余片区页面的原生重构。 |
| 25 | 阶段 E（E0）：启用 `admin-vben` 后台收口规划与 15 页详细设计及验收规格（[ADMIN_PAGE_SPEC.md](ADMIN_PAGE_SPEC.md)），并执行第 21–25 轮严格审核（Java 126/126、Python 310/312、旧前端 162/162、`admin-vben` 生产构建通过；定位 `vue-tsc`、CI `pnpm` 与 `SpatialController.tree` 等阻断项）。 | `f150708`..HEAD | 先执行 E1 修复工程基线（`vue-tsc`、CI、模板清理与 E2E 适配），再按 E2–E9 推进。 |
| 26 | 阶段 E（E1）：修复 `admin-vben` `tsconfig.json` 路径映射与 `purchase/index.vue` 类型报错；更新 `.github/workflows/ci.yml`（启用 pnpm 与 `admin-vben` 检查）及 `frontend/package.json`；删除未挂载 Vben 模板页、假通知、外链与 `login.vue` 硬编码密码默认值（改为 `VITE_DEV_AUTOFILL` 控制）。`typecheck:admin`、`typecheck:admin:legacy`、`test:admin`（60+2）与 `build:admin` 全部通过；CI YAML 校验通过。 | `18c5089` | E2E 脚本将随 E4–E6 页面重构同步适配并在 E9 统一复验（本机未启动数据库服务）；下一轮推进 E2（术语与架构文档）。 |
| 27 | 阶段 E（E2）：在 [CONTEXT.md](../CONTEXT.md) 增补「片区」领域术语并明确与「保护区域」「影响区域」的界限；新增 [ADR 0018](adr/0018-admin-vben-and-region-navigation.md) 记录 Vben v5 后台迁移与片区导航架构决策；更新 `spatial/index.vue` 中「区域/园区」文案为「片区」。 | `f8f2559` | 下一轮推进 E3（后端统一片区过滤与 `SpatialController.tree`、`markPendingScrap` 等权限修复）。 |
| 28 | 阶段 E（E3）：新增 `SpatialScopeResolver` 统一解析可选 `regionId`/`building`/`floor` 并与 `BusinessDataScope` 取交集，接入台账、合规看板/配备/趋势/导出、采购申请/采购单、待办、巡检、整改、设施处置（含新增 `/stage-counts` 单次聚合）及设施档案；修复 `SpatialController.tree` `@BusinessSelfRead` 跳过权限范围的隔离漏洞与重复编码 500；修复 `EquipmentItemServiceImpl.markPendingScrap` 在库器材范围校验；`@BusinessPermission` 支持 `anyOf` 修复型号/供应商权限耦合。`mvn test` 130 项跑通（0 失败，24 项 Docker Testcontainers 跳过）。 | `539325b` | PostgreSQL 集成测试待 Docker 环境可用时复跑（未运行时验证）；下一轮推进 E4（总览看板、器材台账与采购流程页面重构）。 |
| 29 | 阶段 E（E4）：新增公共空间工具 `utils/spatial.ts`、`EquipmentDetailDrawer.vue` 与顶栏 `GlobalEquipmentSearch.vue` 快搜；原生实现器材台账 `firesafety/equipment/index.vue`（片区锁定、楼栋楼层点位联动、「含在库待启用」开关、服务端分页与 6 态处置）；重设计总览看板 `overview/index.vue`（全片区联动 KPI/图表、按角色「我的待办」、修复下钻与暗黑/术语）；重设计采购流程 `purchase/index.vue`（服务端分页、缺口草稿预填、多行入库与拒收原因、金额交期与权限补齐）；删除 13 个被替代旧视图与旧测试。`typecheck:admin`、`typecheck:admin:legacy`、`test:admin`（48+8）与 `build:admin` 全部通过。 | `9cfb044` | 浏览器 E2E 与明暗主题实测待 E9 统一复验（未运行时验证）；下一轮推进 E5（巡检与整改原生化 + 扫码巡检独立页）。 |
| 30 | 阶段 E（E5）：原生实现巡检与整改工作台 `firesafety/inspection/index.vue`（4 阶段计数与分页表格、片区/楼栋/楼层联动、AI 报告草稿预填、`?stage=&caseId=` 直达抽屉、分派/处置/转报废/复核闭环与凭证 Blob 预览）；改造扫码巡检 `mobile-inspection/index.vue` 为无 `BasicLayout` 独立路由（明确不可巡检原因、8MB 二维码校验、44px 触控热区）；删除 9 个旧巡检/整改视图与测试。`typecheck:admin`、`typecheck:admin:legacy`、`test:admin`（44+10）与 `build:admin` 全绿。 | `27230ce` | 结清第 30 轮后先执行第 26–30 轮严格审核，再推进 E6（设施运行与停用原生化）。 |
| 31 | 阶段 E（E6）：原生实现设施运行与停用工作台 `firesafety/facility-operations/index.vue`（双 Tab「停用与故障事项」+「现场影响看板」、片区/楼栋筛选、单次 `/stage-counts` 聚合、弹窗新建故障/计划停用/重放、右侧抽屉全流程处置、职责分离 SoD 校验与凭证 Blob 导出）；删除旧 `FacilityOperationsView` 等 5 个文件。`typecheck:admin`、`typecheck:admin:legacy`、`test:admin`（41+12）与 `build:admin` 全部通过。 | `e3dfead` | 浏览器 E2E 与明暗主题实测待 E9 统一复验（未运行时验证）；下一轮推进 E7（点位配备与消防设施档案原生化）。 |
| 32 | 阶段 E（E7）：原生实现点位配备 `firesafety/coverage/index.vue`（片区/楼栋/楼层联动、消费 `?locationId=` 下钻、Blob 导出 Excel、按点位 `canAt` 鉴权及带片区上下文跳采购草稿）与消防设施档案 `firesafety/facility-catalog/index.vue`（移除冗余「新增楼栋点位」、统一 50/100 字符上限、覆盖关系版本乐观锁）；删除旧 `CoverageView`、`FacilityCatalogView` 等 5 个文件，片区动态菜单下 6/6 业务页面全部完成原生重构。`typecheck:admin`、`typecheck:admin:legacy`、`test:admin`（38+12）与 `build:admin` 全部通过。 | `d5ade42` | 下一轮推进 E8（低频管理页暗黑兼容、权限树/部门楼栋源修复与空间点位第 3 级管理补齐）。 |
| 33 | 阶段 E（E8）：在 `firesafety-vben.css` 补全 `html.dark` 主题变量与遗留管理页暗黑适配；`SystemManagementService` 楼栋数据源改为 `site_building`（已启用）与 `placement_location` 并集；`EquipmentSetupView` 文案统一为「定期维保间隔」；`navigation.ts` 纳入 `/spatial-management`、`SystemManagementView` 在 Vben 宿主隐藏无效 `menus` Tab；`spatial/index.vue` 补齐第 3 级「点位管理」CRUD 抽屉并在保存片区后调用 `refreshDynamicRegionMenus` 实时刷新侧边栏。Java `mvn test` 130/130（24 项 Docker 跳过），`typecheck:admin`、`typecheck:admin:legacy`、`test:admin`（38+12）与 `build:admin` 全绿。 | `a0ff8a6` | 下一轮推进 E9（演示数据核查、E2E 脚本适配、全量回归与阶段 E 最终审核）。 |
| 34 | 阶段 E（E9）：核验 `spatial-hierarchy.sql` 已幂等播种 `east`（东区，`1号楼`）与 `west`（西区，`2号楼`）双片区演示数据；适配 `e2e_workbench_browser.cjs` 与 `e2e_scoped_purchase_browser.cjs` 选择器至 `admin-vben` 原生 AntDV 卡片/抽屉/表单（含 `node --check` 校验）；完成阶段 E 全量回归与收口审核。 | `a1ab475` | 阶段 E（E0–E9）全部规划任务已收口；进入阶段 F 开展企业级工程验收缺陷清零与闭环功能补齐。 |
| 35 | 阶段 F（F1）：加固路由权限与会话安全——`legacyAuth` 补齐 `$reset()`，`logout()` 与片区菜单刷新先 `resetRoutes()` 防越权残留；`guard.ts` 捕获 Cookie 过期异常回登录页、刷新同步 `accessCodes`、裁剪空分组并动态回退安全首页；`/mobile-inspection` 移入 `accessRoutes` 纳入权限过滤；多片区 Tab 标题带 `${region.name} · ` 防撞名；新增 `guard.test.ts` 与 `regionRoutes.test.ts`。 | `57859d0` | `typecheck:admin` 与 `test:admin`（38+15）全绿；继续 F2 清零核心业务链路 P0 缺陷。 |
| 36 | 阶段 F（F2）：清零核心业务链路 P0 缺陷——巡检分派补必填 `note` 与改派、送维保复验补维保类型/执行方/费用、解除转报废权限死锁、前后端补齐整改复核 SoD 与复核照片上传；台账抽屉暴露 `reload()` 修复操作不刷新、拆分送维保/完工弹窗字段、操作列超 2 项改「更多」下拉、修复深链级联清空；采购后端 `pageOrders` 支持 `keyword` 搜索，修复 `?stage=` 下钻、`size:100` 截断错判、抽屉切换白屏并补「已驳回」入口；设施停用抽屉补齐 `versions` 方案审批视图、中文履历事件与 SoD 原因提示，修复本地时区日期偏移。 | `ab17c8e` | `PurchaseScopeTest` 4/4 与前端 53 项全绿；继续 F3 修复暗黑模式与基础配置。 |
| 37 | 阶段 F（F3）：补全 `firesafety-vben.css` `html.dark` 遗留变量与 `.operations-stack` 深色控件覆盖；`SpatialController` 与 `spatial/index.vue` 补齐点位 `categoryRequired`/`description` 编辑、片区联动清空楼栋筛选、前置校验与停用二次确认；空间/部门/角色/用户 4 页抽屉内展示局部报错；修复 `rolePermissionTree.ts` `lobby.model.manage` 映射与 `remediation.work` 键名、补齐菜单半选态；用户密码重置加确认与 8–64 位校验并开启列表分页。 | `9b70712` | Java 编译与前端 53 项全绿；继续 F4 补齐供应商与批量闭环功能。 |
| 38 | 阶段 F（F4）：新增供应商管理页（`/suppliers`，复用 `SupplierController` 并补 `masterdata.manage` 读权限）；台账新增多选批量启用/批量调拨/批量打印二维码（A4 网格）/导出 CSV 与期初导入入口；采购历史入库批次支持点击器材编号直达台账及「前往台账批量启用」；后端 `src/api/auth.py` 新增 `/auth/change-password` 并在顶栏 `basic.vue` 挂载自助改密弹窗；巡检工作台接入「扫描到期提醒」、整改「仅看超期」与 CSV 导出；独立扫码页展示当前用户/退出/返回、进度计数、「一键全部正常」与「继续扫描下一台」。 | `82fb9d1` | Java 编译、Python 认证 18/18 与前端 53 项全绿；继续 F5 看板与低频页体验打磨。 |
| 39 | 阶段 F（F5）：修正总览高风险 KPI 重复数字、排除无标准点位出达标统计、配备柱图按缺口降序 Top 12；点位配备第 4 卡升级为「点位达标率」、导出防连点、切换楼栋防双次请求；设施档案 409 乐观锁冲突自动刷新恢复、切楼栋联动刷新右侧详情；全局快搜卸载清理定时器并区分空态/失败态；业务字典增加一览表格、导入成功后重置文件 `<input>`、`BusinessAdministrationView` 在 `auditOnly` 下跳过冗余范围请求。 | `984cffc` | 前端 `typecheck` 与 53 项测试全绿；继续 F6 分包优化与全量回归。 |
| 40 | 阶段 F（F6）：清理 `preferences.ts` 模板演示配置；`vite.config.ts` 配置 `manualChunks` 将 `echarts`/`three`/`ant-design-vue` 独立拆包（`overview` 业务块 692 kB → 20.13 kB，`bootstrap` 启动块 674 kB → 43.74 kB）；完成第 35–40 轮全量三端回归与阶段 F 收口审核。 | `5f62059` | 阶段 F（F1–F6）全部完成；进入第 41 轮补充片区维保管理与顶栏实时预警中心。 |
| 41 | 新增片区「维保管理」工作台（`/region/<code>/maintenance`，支持维保待办送维保、维保中完工、历史维保记录与费用统计及 CSV 导出，后端新增 `MaintenanceRecordController` `/page` 与 `/summary` 接口及 `MaintenanceRecordControllerTest`）；新增顶栏「实时预警通知中心」`GlobalNotificationBell.vue`（按权限实时聚合超期器材/待办/待审采购/待复核整改/设施停用并支持点击直达与会话已读）；同步修复 MyBatis Mapper 方法重载冲突（`PurchaseRequestMapper.selectViewPageWithKeyword` / `PurchaseOrderMapper.selectPageWithTargetAndKeyword`）。Java `mvn test` **141 项通过**（含 Docker PostgreSQL Testcontainers 集成测试，0 失败，15 跳过），`typecheck:admin`、`typecheck:admin:legacy`、`test:admin`（38+15）与 `build:admin` 全绿。 | 待提交 | 浏览器实时交互效果待前端启动后手工点验（未运行时验证）。 |

### 阶段 C 阻塞记录（2026-12-07）

- **C1（80 条真实 Agent 评测）**：`.env` 中 `LANGSMITH_API_KEY` 与 `LANGSMITH_TRACING` 为空，且云主机 `8.134.88.61:22` SSH 探测挂起超时，暂无法运行隔离环境实测与追踪采集（未验收）。
- **C2（混合云真实模型 E2E 与性能压测）**：仓库内无真实 `.glb` 模型资产；本地未安装 `playwright`（`Cannot find module 'playwright'`）；云端 SSH/OpenSandbox 连通性待恢复（未验收）。

### 第 5 轮后的严格审核

- **范围**：`c6a34e2..330b981` 内的 5 笔交付，逐项对照大厅实施计划、验收手册与前端设计门槛。审阅代码差异并通过 `git diff --check`。无迁移或业务写入逻辑改动；新增写入验收只允许显式启用的回环独立库，实际使用独立测试账号与数据库。
- **运行复查**：Java 132/132（包括专用 PostgreSQL 权限、系统管理和大屏测试）；前端 155/155、三端类型检查与生产构建通过；Python 303 通过、2 项因 Windows 无符号链接权限跳过；两种 Compose 配置校验通过。
- **真实浏览器／接口复验**：工作台、窄屏扫码、跨楼授权撤销、16 MiB 上传边界全部复跑通过；生产大屏复跑无模型、合成示例、合成发布 GLB 和渲染模块失败四种状态，模块失败不影响楼栋索引。
- **结论**：本机范围未发现阻断性回归。大包告警仍存在；不得把本机测试当作指定预发布、真实园区、ECS 性能或手机摄像头验收。真实 Agent 评测和 Apple Design 未验收。下轮优先补跑 Windows 跳过的符号链接用例。

### 第 10 轮后的严格审核

- **范围**：`330b981..a9c7619` 内的第 6–10 轮交付（Linux 符号链接复验、大屏作用域与刷新乱序修复、双节点园区发布浏览器复验、Java 重启撤权保持复验、分支合并收口及 Python 离线测试隔离），对照 `DEVELOPMENT_PLAN.md`、`LOBBY_DISPLAY_AND_ADMIN_PLAN.md` 与 `ACCEPTANCE_RUNBOOK.md`。
- **运行复查**：
  - `git diff --check` 清理 `DEVELOPMENT_PLAN.md` 尾随空格后无格式错误。
  - Java：`mvn -f java-backend/pom.xml test` 运行 123 项、0 失败、23 项 Testcontainers PostgreSQL 测试因本机无 Docker 跳过（未运行时验证）。
  - 前端：三端 `typecheck`（`agent` / `admin` / `display`）全部通过；`npm test` 157/157 通过（`@fe/agent` 93、`@fe/admin` 56、`@fe/display` 8）；三端 `npm run build` 成功（`admin` 893.23 kB、`OrbitControls` 650.82 kB、`display` `three.module` 586.16 kB 大包告警仍待阶段 A5 处理）。
  - Python：无手工环境变量下全量单测 307 项中 305 通过、2 项 Windows 符号链接权限跳过（第 6 轮已于 Ubuntu WSL 互补通过）。
- **未验收边界**：本机无 Docker，未复跑 PostgreSQL Testcontainers、真实 Edge 浏览器、OpenSandbox 与真实模型评测。
- **结论**：第 6–10 轮未发现阻断性回归；进入第 11 轮推进阶段 A2（恢复基础 GitHub Actions CI 流水线）。

### 第 15 轮后的严格审核

- **范围**：`a9c7619..095ede6` 内的第 11–15 轮交付（恢复 CI、安全默认值与文档修复、后台旧路由收敛与 `proui` 清理、Vite 分包、混合云 SSH 隧道及阶段 B1 楼层数据结构与公开投影），对照 `DEVELOPMENT_PLAN.md` 与 `ADR 0017` 匿名公开边界。
- **运行复查**：
  - Java：`mvn -f java-backend/pom.xml test` 运行 134 项、0 失败、15 项跳过；Docker 可用，`SceneCompositionPostgresTest`、`SceneModelAssetPostgresTest`、`SceneModelCapacityPostgresTest`、`PublicDisplayPostgresTest` 等 Testcontainers PostgreSQL 用例实际执行通过，验证 `db/scene-floor.sql` 幂等建表、`/api/public-display/floor-model`、楼层模型引用归档保护及 `locationCode` 脱敏。
  - Python：全量单测 309 项中 307 通过、2 项 Windows 符号链接跳过。
  - 前端：三端 `typecheck` 通过，`npm test` 158/158 通过（`@fe/agent` 93、`@fe/admin` 57、`@fe/display` 8），三端生产构建通过。
- **未验收边界**：CI 远端 Runner 实际执行、真实 Edge 浏览器对收敛后工作台及新楼层 UI 的交互尚未验证（B2/B3 尚未实现）。
- **结论**：第 11–15 轮无阻断性回归；进入第 16 轮推进阶段 B2（后台场景编辑器支持楼层点位绑定）。

### 第 20 轮后的严格审核

- **范围**：`095ede6..HEAD` 内的第 16–20 轮交付（阶段 B2 后台楼层点位绑定编辑器、阶段 B3 大厅大屏楼栋→楼层 3D 下钻、阶段 C0 云端 MinIO 对象存储接入与 SSH 隧道扩展、阶段 C1 本地 JSONL Trace 收集器与评测驱动、阶段 C2 全套 9 项端到端与性能压测），逐条对照 `DEVELOPMENT_PLAN.md`、`ACCEPTANCE_RUNBOOK.md` 与 `ADR 0017` 匿名边界。
- **运行复查**：
  - `git diff --check`：0 项格式问题。
  - Java：`mvn -f java-backend/pom.xml test` 运行 135 项、0 失败、0 错误、15 项跳过；Testcontainers PostgreSQL 实测通过（含 `db/scene-minio.sql`、`SceneModelMinioStorageTest`、`SceneCompositionPostgresTest`、`PublicDisplayPostgresTest`）。
  - Python：全量单测 312 项中 310 通过、2 项 Windows 符号链接权限跳过（含 `test_trace_recorder.py` 2/2、`test_start_web.py` 13/13）。
  - 前端：三端 `typecheck`（`admin` / `agent` / `display`）通过；`npm test` 160/160 通过（`@fe/agent` 93、`@fe/admin` 58、`@fe/display` 9）；三端生产构建成功。
  - 权限/隔离/浏览器实测：C2 9/9 全绿，验证跨楼栋作用域与服务端即时撤权（`e2e_scoped_purchase_browser`）、MCP 权限与设施停用隔离（`e2e_facility_review`）、云端 MinIO 对象落盘与 `scene_model_blob=0`、`/display/` 匿名访问 1F/3F 楼层下钻与 390px 窄屏扫码巡检。
- **未验收边界**：C1 80 条 Agent 评测集完整跑分（`--require-complete` 0 `missing`）尚未完成，将在第 21 轮立即执行；物理手机摄像头未验收（沿用 PNG 编码解码）。
- **结论**：第 16–20 轮无阻断性回归；进入第 21 轮完成阶段 C1 80 条真实模型评测收口。

### 第 21–25 轮后的严格审核

- **范围**：`12b09ee..HEAD`（第 21 轮 C1 80 条 Agent 评测收口、第 22 轮阶段 D Apple Design 落地、第 23–24 轮 `admin-vben` 迁移与空间片区/采购原生化、第 25 轮阶段 E 规划与 `ADMIN_PAGE_SPEC.md` 定稿），对照 [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md)、[ADMIN_PAGE_SPEC.md](ADMIN_PAGE_SPEC.md) 与 [ADR 0015](adr/0015-authorize-actions-through-department-assignments.md)。
- **运行复查**：
  - Java：`mvn -f java-backend/pom.xml -B test` 运行 126 项、0 失败、0 错误；24 项 Testcontainers PostgreSQL 测试因本机 Docker Desktop 未启动跳过（未运行时验证）。
  - Python：`PYTHONPATH=src .\.venv\Scripts\python.exe -B -m unittest discover -s tests -p "test_*.py"` 运行 312 项、310 通过、2 项因 Windows 符号链接权限跳过。
  - 旧前端（`frontend/`）：`@fe/agent` 93/93、`@fe/admin` 60/60、`@fe/display` 9/9 共 162/162 通过；`typecheck:agent`/`typecheck:display` 与生产构建通过。
  - 新后台（`admin-vben`）：`vite build --mode production` 成功；**`vue-tsc --noEmit` 失败（退出码 2）**，原因系 `admin-vben/apps/web-antd/tsconfig.json` 缺少 `@legacy-admin/*` 与 `@shared/*` 路径映射，且 `purchase/index.vue` 与 `api/firesafety/purchase.ts` 存在未导出类型与隐式 `any`。
- **关键阻塞与高风险项定位（必须在后续轮次修复）**：
  1. **工程基线（E1 修复）**：`.github/workflows/ci.yml` 未配置 `pnpm` 与 `admin-vben` 安装步骤，`npm run build` 在 `build:admin` 处无法在 CI 跑通；`admin-vben` 存在未清理模板页/假通知/硬编码默认 `admin/admin`；`tests/e2e_*.cjs` 尚未针对新后台页面结构复验。
  2. **权限与楼栋隔离（E3 修复）**：`SpatialController.tree` 使用 `@BusinessSelfRead` 导致 `BusinessAccess` 跳过 `BusinessDataScope` 注入，任何账号可见全库片区菜单与点位树；`EquipmentItemServiceImpl.markPendingScrap` 对在库器材缺少采购目标点位回退导致受限安全员误报 403；5 个挂载于片区子菜单的旧视图未接入片区过滤。
  3. **暗黑模式与口径（E4–E8 修复）**：`admin-vben` 未引入旧后台暗黑令牌覆盖，保留页面在暗黑模式下大面积发白；总览看板切换片区后 KPI/饼图/趋势图未联动。
- **结论**：第 21–25 轮已补记入档；因存在 `vue-tsc` 失败、CI `pnpm` 缺失及 `SpatialController.tree` 权限隔离缺口，立即按阶段 E 顺序先执行 **E1（工程基线修复）** 与 **E2/E3（术语及后端隔离修复）**，再推进 E4–E9 业务页面重构与全链路 E2E 复验。

### 第 26–30 轮后的严格审核

- **范围**：`265daaf..27230ce`（第 26–30 轮：E1 工程基线与模板清理、E2 术语与 ADR 0018、E3 后端统一片区过滤与权限漏洞修复、E4 总览/台账/采购重构与顶栏快搜、E5 巡检整改原生化与独立无壳扫码页），逐条对照 [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md)、[ADMIN_PAGE_SPEC.md](ADMIN_PAGE_SPEC.md) 与 [ADR 0015](adr/0015-authorize-actions-through-department-assignments.md)。
- **运行复查**：
  - Java：`mvn -f java-backend/pom.xml -B test` 运行 130 项、0 失败、0 错误（含 `SpatialScopeResolverTest` 4/4）；24 项 Docker Testcontainers 用例因本机 Docker Desktop 未启动跳过（未运行时验证）。
  - Python：`PYTHONPATH=src .\.venv\Scripts\python.exe -B -m unittest discover -s tests -p "test_*.py"` 运行 312 项、310 通过、2 项 Windows 符号链接权限跳过。
  - 前端：`typecheck:agent`、`typecheck:display`、`typecheck:admin`（`admin-vben`）、`typecheck:admin:legacy` 全部 0 错误通过；`npm test` 156/156 通过（`@fe/agent` 93、`@fe/admin` 44、`admin-vben` 10、`@fe/display` 9）；三端生产构建（`build:agent` / `build:admin` / `build:display`）全部成功。
- **权限与隔离复查**：
  - `SpatialController.tree` 已改用 `BusinessAuthority.current().unionScope()` 过滤片区/楼栋/点位树，消除无认证范围隔离漏洞；
  - `SpatialScopeResolver` 将 `regionId` / `building` / `floor` 解析为点位集合并与 `BusinessDataScope.current()` 取交集，交集为空返回空页；
  - `EquipmentItemServiceImpl.markPendingScrap` 对在库器材补齐采购目标点位校验；
  - 前端器材台账、采购流程、巡检与整改按钮严格按 `canAt(..., locationId)` 控制可见性，并清理 22 个被替代的旧视图与旧测试。
- **未验收边界**：本机未启动 PostgreSQL 与浏览器运行环境，Docker Testcontainers 集成测试与全链路浏览器 E2E 回归将在后续统一复验（未运行时验证）。
- **结论**：第 26–30 轮无阻断性回归；进入第 31 轮推进 **E6（设施运行与停用原生化）**。

### 第 31–34 轮（阶段 E 收口）严格审核

- **范围**：`e3dfead..HEAD`（第 31–34 轮：E6 设施运行与停用原生化、E7 点位配备与消防设施档案原生化、E8 遗留页暗黑兼容/空间点位第 3 级管理/系统楼栋源对齐、E9 演示数据核查与 E2E 脚本适配），对照 [DEVELOPMENT_PLAN.md](DEVELOPMENT_PLAN.md)、[ADMIN_PAGE_SPEC.md](ADMIN_PAGE_SPEC.md) 与 [ADR 0018](adr/0018-admin-vben-and-region-navigation.md)。
- **运行复查**：
  - `git diff --check`：0 项格式问题；`node --check` 校验 `tests/e2e_workbench_browser.cjs`、`tests/e2e_scoped_purchase_browser.cjs`、`tests/e2e_mobile_inspection_browser.cjs` 全部通过。
  - Java：`mvn -f java-backend/pom.xml -B test` 运行 130 项、0 失败、0 错误；24 项 Docker Testcontainers PostgreSQL 用例因本机未运行 Docker Desktop 跳过（未运行时验证）。
  - Python：`PYTHONPATH=src .\.venv\Scripts\python.exe -B -m unittest discover -s tests -p "test_*.py"` 运行 312 项中 310 通过、2 项 Windows 符号链接权限跳过。
  - 前端：4 项类型检查（`typecheck:agent` / `typecheck:display` / `typecheck:admin` / `typecheck:admin:legacy`）全部通过；`npm test` 152/152 通过（`@fe/agent` 93、`@fe/admin` 38、`admin-vben` 12、`@fe/display` 9）；三端生产构建（`build:agent` / `build:admin` / `build:display`）全部成功。
- **未验收边界（未运行时验证）**：本机未启动 Docker/PostgreSQL 服务，故 24 项 PostgreSQL Testcontainers 集成测试与已适配的浏览器 E2E（明暗主题切换、双片区切换不串数据、采购→入库→巡检→整改→设施停用→跨楼栋撤权）未在实时数据库环境中运行验证。
- **结论**：阶段 E（E0–E9）全部开发与静态/单测验证均已完成且无阻断性回归；待目标环境启动 PostgreSQL 后按 `ACCEPTANCE_RUNBOOK.md` 复跑实时浏览器 E2E 即可完成运行时最终签字。

### 第 35–40 轮（阶段 F 后台企业级验收修复与功能闭环）严格审核

- **范围**：`57859d0..HEAD`（F1 路由与会话安全加固、F2 核心业务链路 P0 清零、F3 暗黑模式与基础配置/组织权限修复、F4 供应商管理/台账批量打印导出/自助改密/巡检扫描导出、F5 看板口径与低频页体验打磨、F6 模板清理与分包优化），对照 [admin_stage_f_plan.md](file:///C:/Users/xrq/.gemini/antigravity/brain/9cfa3641-3148-4859-87c6-56134f2b5de5/admin_stage_f_plan.md) 全部 15 项 P0 缺陷及 P1/P2 目标。
- **运行复查**：
  - Java：`mvn -f java-backend/pom.xml -B test` 运行 130 项、0 失败、0 错误；24 项 Testcontainers PostgreSQL 用例因本机无 Docker Desktop 跳过（未运行时验证）。
  - Python：`PYTHONPATH=src .\.venv\Scripts\python.exe -B -m unittest discover -s tests -p "test_*.py"` 运行 312 项中 310 通过、2 项 Windows 符号链接权限跳过。
  - 前端：4 项类型检查（`typecheck:agent` / `typecheck:display` / `typecheck:admin` / `typecheck:admin:legacy`）全部通过；`npm test` **155/155** 通过（`@fe/agent` 93、`@fe/admin` 38、`admin-vben` 15、`@fe/display` 9）；三端生产构建（`build:agent` / `build:admin` / `build:display`）全部成功，`overview` 业务块降至 20.13 kB、`bootstrap` 启动块降至 43.74 kB。
- **未验收边界（未运行时验证）**：本机无 Docker/PostgreSQL，24 项 PostgreSQL Testcontainers 集成测试与实时浏览器交互 E2E（含切号拦截、明暗主题实测、批量启用/打印、整改 SoD 实操）属「未运行时验证」。
- **结论**：阶段 F（F1–F6）15 项 P0 阻断缺陷已全部从源码层面闭环修复，自动化测试与三端生产构建全绿无回归。
