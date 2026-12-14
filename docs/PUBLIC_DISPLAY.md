# 大厅公开展示：发布场景与数据投影

`/display/` 是独立公开前端。有已发布场景时加载发布版本的 GLB 和楼栋绑定；没有发布场景时，本地开发可按有效点位的楼栋名显示示意建筑。示意几何不对应真实地图、楼层或消防点位。[模型与发布管理](SCENE_MODEL_ASSETS.md)说明资产和草稿的权限边界。

## 公开接口

| GET 接口 | 数据 | 刷新 |
| --- | --- | --- |
| `/api/public-display/scene` | `source=sample/published`、`version`、楼栋索引；发布时含模型类型、绑定和版本化 URL | 前端每 60 秒读取 |
| `/api/public-display/model?publicationId=…` | 流式返回当前发布版本的 GLB 字节（带 `Content-Length` 与版本化强缓存） | 随发布版本变化时读取 |
| `/api/public-display/metrics` | `updatedAt`、园区汇总、楼栋级设施类别/数量、今日巡检与楼层点位状态/设施分类代码 | 前端每 15 秒读取 |

示例展示默认关闭；没有发布场景时，云端的场景与指标接口返回 404。`start_web.py` 的本地启动默认打开示例。发布后不依赖示例开关，场景和指标才可匿名读取。公开模型端点只接受当前发布 ID，旧 ID 返回 404。三个接口允许匿名 GET/HEAD，返回 `Cache-Control: no-store`。其它业务接口保持登录与权限检查。公开投影不返回点位编号、精确位置、人员、事项、审批或证据；楼层点位默认启用 `firesafety.public-display.mask-location-labels=true` 脱敏为 `消防点位 #01` 并隐藏区域详情（受控内部展厅可显式关闭）。发布绑定包含楼栋模型坐标，管理员发布前须确认这些坐标可以公开。园区只汇总未解除影响区域数量，不给出区域和楼栋定位。

器材状态统一复用主业务 `ComplianceRisk.classify()` 判定（纳入巡检、维保到期与 `expire_at` 超龄未报废），再结合 `inspection_hold` 映射至 `normal / dueSoon / overdue / abnormal`。

设施类别存在 `facility_system.category`，后台设施档案可维护。既有系统迁移为 `other`，需由业务人员核对后重分类。统计单位是设施系统档案的套数，不是器材件数。示例场景的楼栋由有效 `placement_location.building` 去重；发布场景的楼栋指标只覆盖发布快照中的楼栋，避免新增未发布楼栋导致大屏数量与模型不一致。空楼栋不展示。

今日巡检：`completed` 是当前数据库日期内已提交巡检记录的不同器材数；`pending` 是已到下次巡检日期、在用且未暂停巡检、今天尚无记录的不同器材数。完成量与待办量分别计算，不等同于预先冻结的日计划；前端显示的百分比以两者之和为分母。`unresolvedAreas` 是未恢复且所属事项未关闭/取消的不同影响区域数。

## 本地运行与验证

在 `frontend/` 安装依赖后执行 `npm run dev:display`，直达 `http://127.0.0.1:4200/display/`；完整启动器 `start_web.py` 也会启动它。在 Agent 的本地 4100 入口可通过 `/display/` 同源访问。Java 后端运行且数据库初始化完成后，页面自动取数。无数据、加载失败、刷新失败分别显示；刷新失败时标注旧数据，不能把旧数据当实时数据。

验证命令：`npm run typecheck:display && npm run test:display && npm run build:display`。数据库集成测试使用无持久演示数据的专属 `public_display_qa`：设置 `PUBLIC_DISPLAY_TEST_URL`、`PUBLIC_DISPLAY_TEST_USER`、`PUBLIC_DISPLAY_TEST_PASSWORD` 后运行 `mvn -f java-backend/pom.xml -Dtest=PublicDisplayPostgresTest test`。浏览器联调使用另一数据库，避免演示楼栋污染集成测试计数。浏览器还需实际检查 WebGL、楼栋点选、轮播和返回全景。当前浏览器联调使用最小 GLB，仅证明渲染和公开读取链路可用。

全栈部署包和 Nginx 已包含 `/display/`。当前轮次没有执行线上部署，也没有验证目标云主机的静态路径和性能。

轮播与指标时序的生产包复验：在 `frontend/` 执行 `npm run build:display`，然后在仓库根目录执行 `node tests/e2e_display_metrics_browser.cjs`。需有 Playwright 和 Edge，可用 `QA_PLAYWRIGHT` 指定 Playwright 模块路径。脚本在浏览器内拦截请求、提供合成快照，不启动服务；检查不同步时显示“数据待同步”、下一次轮询恢复、失败保留旧数据并警示、以及轮播与返回全景。独立请求乱序由大屏单元测试覆盖。此复验不代替真实园区发布与性能验收。
