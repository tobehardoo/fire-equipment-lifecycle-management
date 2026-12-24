# 业务管理界面与 Agent 界面拆成两个前端

前端的业务视图（器材台账、采购申请、审批、待办、合规看板）与 Agent 对话界面的依赖集几乎不重叠：前者需要 Element Plus 的表格、表单、日期选择器，后者需要 SSE 流式渲染、`marked`、`dompurify` 与一整套消息状态机。我们把它拆成两个独立应用——`apps/admin` 与 `apps/agent`——共享一个契约包 `packages/shared`（API client、类型定义、`Result`/`PageResult` 解包、设计 token），而不是合成一个应用用路由分区。

更重要的理由是与 P0 解耦：`docs/项目总览与规划/2026/2026-11/2026-11-19/消防安全运营平台路线图.md` 的 P0 验收是"登录 → 查器材 → 发起申请 → 审批 → 下单，闭环可点"，这条链路只依赖 admin 与 Java 侧已就绪的 42 个接口，不必等 Agent 侧重写完。ADR 0008 里"重写与 P0 窗口抢时间"的最大风险因此被拆掉了。

## 不引入若依

若依（RuoYi-Vue3）自带 `sys_user`/`sys_role`/`sys_menu` 与 Spring Security + JWT + Redis，而本项目 Java 侧没有任何鉴权实现，登录态由 FastAPI 以 httponly Cookie 承载；引入若依意味着同时存在两套用户体系与两次登录，并与 ADR 0006（持久化统一到 PostgreSQL）、ADR 0007（2C4G 内存预算）冲突。其 `request.js` 拦截器写死 `{code, msg, rows, total}` 包格式，与本项目 `Result{code, message, data, timestamp}` + `PageResult{current, size, total, pages, records}` 不兼容。若依唯一的价值是代码生成器能批量产出 CRUD 页面，这 2–3 天的量改由一个自写的 `CrudTable`（列配置 + 查询区 + 表单抽屉 + 分页）覆盖，且不被其动态菜单与权限模型绑死。

## Consequences

两份构建、两个入口，跨应用的跳转只能是整页导航而非路由跳转；`/api`、`/auth`、`/chat` 等前缀需要每个应用各配一份代理与反向代理规则。登录态无需额外同步：Cookie 的域不区分端口，本地 4000/4001 两个 dev server 与线上同主机下天然共享同一份会话。

代价之外还有一个收益：演示时可以并排两个窗口，"在 Agent 里说一句申请换新 → 后台审批单出现 → 点通过"，跨端叙事比单页面切 tab 更能说明这套系统的分工。
