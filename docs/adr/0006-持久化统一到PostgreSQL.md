# 持久化统一到 PostgreSQL，移除 MySQL

系统原本同时依赖 MySQL（业务库 `fire_safety_db`、认证库 `myagent_auth`）和 PostgreSQL（LangGraph 的 Store 与 Checkpointer）。一个本地开发环境要同时维护两套数据库服务、两套连接参数、两套备份方式，收益却为零——两侧数据量都在万级以内，MySQL 没有任何 PostgreSQL 做不到的能力。因此统一到 PostgreSQL 16 单实例：业务库 `fire_safety_db`、认证库 `myagent_auth`、Agent 状态库 `langgraph_db` 作为同实例下的三个 database 并存。

## Considered Options

方案二把三者合并成单个 database，用 `biz` / `auth` / `agent` 三个 schema 隔离。被拒原因：LangGraph 的 checkpointer 由它自己的迁移逻辑建表，默认写 `public`，要让它落进独立 schema 需要改 `search_path`，而且 LangGraph 升级时可能不受控地建表——把业务表和有自动迁移行为的表放进同一个 database，等于让第三方组件的迁移影响业务库。三个 database 各自独立，故障与备份边界清晰，仍然是"一个数据库引擎"。

## Consequences

- `user` 是 PostgreSQL 保留字，表名改为 `app_user`，`User` 实体的 `@TableName` 同步修改。
- MySQL 的 `createDatabaseIfNotExist=true` 在 PostgreSQL 没有对应物，数据库与角色必须预先创建，`application.yml` 与 `.env.example` 都写明了建库语句。这牺牲了一点"零配置启动"的便利，换来显式的权限边界。
- 方言差异集中处理：`bigserial` 取代 `AUTO_INCREMENT`，`smallint` 取代 `tinyint`，`ON UPDATE CURRENT_TIMESTAMP` 交给 MyBatis-Plus 填充，`INSERT IGNORE` 改用 `ON CONFLICT DO NOTHING`。
- 好处是同一条 `psql` 就能同时排查业务数据、认证会话和 Agent 状态，联调时不再需要在两个客户端之间来回切换。
