# AGENTS.md

本文件约束在本仓库中工作的 AI 编码代理，人工贡献者同样适用。

## 红线
- 涉及推送远程 GitHub（`git push`）、破坏性 Git 操作、合并主分支、删除重要数据或部署生产前，必须先列出「提交号 + 涉及文件」并等用户明确确认。
- 密钥、账号、密码、`.env` 敏感配置、大体积安装介质/资源包及本机私有脚本放仓库外，不入库。
- **`docs/毕业设计私有/` 为记录毕业设计相关隐私信息的本地私有文件夹（已加入 `.gitignore`），不得暂存、提交或上传至 GitHub。**

## 项目硬约束
- **数据库与权限**：统一使用 PostgreSQL，初始化与增量 SQL 仅维护在 `java-backend/src/main/resources/db/` 并经 `DatabaseInitializer` 注册；所有业务查询与变更严格遵循 RBAC（部门任职 + 楼栋数据隔离；**片区 `region_id` 仅用于组织与筛选，不是数据权限边界**）。
- **管理后台**：默认使用 `admin-vben/`（Vue Vben Admin v5），认证 Pinia store ID 保持 `vben-auth`（避免与 `@legacy-admin/stores/auth` 冲突），动态路由组件使用标准 `() => import(...)`。
- **验证与诚实汇报**：行为变更须有对应测试并实际跑通，禁止删测试或放宽断言；网页/前端验证默认走 `ego-browser` Skill；涉及 PostgreSQL、OpenSandbox、MCP 或外部服务的未实测行为，汇报时必须标明「未运行时验证」。
- **本地提交**：每完成一轮独立任务或修复且验证通过后，自动提交到本地 Git（仅 `git add` 明确修改路径，不用 `git add -A` / `git add .`，提交信息写清改了什么）；推送远程 GitHub 按红线须先经用户确认。

## 按需查阅
- 消防安全运营领域术语、生命周期状态、合规口径与禁用词 → 读 `CONTEXT.md`
- 常用编译/测试/启动命令、核心文档与 ADR 索引、以及文档归档规范（`docs/<主题>/<YYYY>/<YYYY-MM>/<YYYY-MM-DD>/`）→ 读 `docs/README.md`
- 完成多轮功能迭代后，或用户提及「审查代码」/ 触发 `/check` 时 → 按 `.agents/skills/check/SKILL.md` 执行代码与前后端质量审查（默认只审不改，末尾自动跑受影响模块测试并输出 P0/P1/P2 分级报告）
- 需对 `/check` 审查结果执行闭环修复，或用户提及「修复审查问题」/ 触发 `/fix` 时 → 按 `.agents/skills/fix/SKILL.md` 执行（按 P0 → P1 → P2 分批修复，每轮过编译/测试门禁、重跑 `/check` 并自动本地 `git commit`，直至清空）
- 需对当前项目做发散性产品、功能合理性与三端展示审视，或触发 `/make_better` 时 → 按 `.agents/skills/make_better/SKILL.md` 执行（只出提案不改代码，立足代码/领域事实并按需用 `ego-browser` 实机巡检）
