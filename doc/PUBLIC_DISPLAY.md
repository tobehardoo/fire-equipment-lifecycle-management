# 大厅公开展示：示例场景与数据投影

第四轮提供 `/display/` 独立前端。场景目前由数据库中有效点位的楼栋名生成示意建筑，几何位置和高度只用于演示，不对应真实地图、楼层或消防点位。[模型资产管理](SCENE_MODEL_ASSETS.md)已提供私有导入和预览；大厅仍没有场景草稿、楼栋绑定或发布能力，这些属于计划步骤 3 的后续工作。

## 公开接口

| GET 接口 | 数据 | 刷新 |
| --- | --- | --- |
| `/api/public-display/scene` | `source=sample`、`version`、楼栋 `key/label` 和示意几何 | 前端每 60 秒读取 |
| `/api/public-display/metrics` | `updatedAt`、园区汇总、楼栋级设施类别/数量与今日巡检 | 前端每 15 秒读取 |

示例展示默认关闭，云端必须在审定可公开楼栋后显式设置 `PUBLIC_DISPLAY_SAMPLE_ENABLED=true`，否则两个接口返回 404。`start_web.py` 的本地启动默认打开示例；直接启动 Java 时需自行设置该变量。开启后，两个接口允许匿名 GET/HEAD，返回 `Cache-Control: no-store`。其它业务接口保持原有登录与权限检查。公开投影不返回点位编号、精确位置、人员、事项、审批或证据。园区只汇总未解除影响区域数量，不给出区域和楼栋定位。任何新公开字段都应先检查能否定位现场或暴露内部流程。

设施类别存在 `facility_system.category`，后台设施档案可维护。既有系统迁移为 `other`，需由业务人员核对后重分类。统计单位是设施系统档案的套数，不是器材件数。楼栋由有效 `placement_location.building` 去重；空楼栋不展示。

今日巡检：`completed` 是当前数据库日期内已提交巡检记录的不同器材数；`pending` 是已到下次巡检日期、在用且未暂停巡检、今天尚无记录的不同器材数。完成量与待办量分别计算，不等同于预先冻结的日计划；前端显示的百分比以两者之和为分母。`unresolvedAreas` 是未恢复且所属事项未关闭/取消的不同影响区域数。

## 本地运行与验证

在 `frontend/` 安装依赖后执行 `npm run dev:display`，直达 `http://127.0.0.1:4200/display/`；完整启动器 `start_web.py` 也会启动它。在 Agent 的本地 4100 入口可通过 `/display/` 同源访问。Java 后端运行且数据库初始化完成后，页面自动取数。无数据、加载失败、刷新失败分别显示；刷新失败时标注旧数据，不能把旧数据当实时数据。

验证命令：`npm run typecheck:display && npm run test:display && npm run build:display`。数据库集成测试使用无持久演示数据的专属 `public_display_qa`：设置 `PUBLIC_DISPLAY_TEST_URL`、`PUBLIC_DISPLAY_TEST_USER`、`PUBLIC_DISPLAY_TEST_PASSWORD` 后运行 `mvn -f java-backend/pom.xml -Dtest=PublicDisplayPostgresTest test`。浏览器联调使用另一数据库，避免演示楼栋污染集成测试计数。浏览器还需实际检查 WebGL、楼栋点选、轮播和返回全景。

全栈部署包和 Nginx 已包含 `/display/`。当前轮次没有执行线上部署，也没有验证目标云主机的静态路径和性能。
