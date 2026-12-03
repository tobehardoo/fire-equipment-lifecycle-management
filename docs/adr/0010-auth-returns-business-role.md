# 认证服务在登录响应中返回业务角色

后续决定已写入 [ADR 0011](0011-authorize-business-writes.md)。账号完成管理员绑定后，以业务 ID 查询角色。

登录走的是 FastAPI 的 `auth_users`（只有 `user_id`/`account`/`password_hash`/`created_at`），而角色在业务库的 `app_user.role`（`admin`/`safety_officer`/`inspector`/`purchaser`）。两张表之间没有任何字段关联，登录成功后前端拿不到"我是谁"，而 `docs/REBUILD_PLAN.md` 的论文大纲第 3 章写的就是四类角色。

决定：由认证服务补全身份——`/auth/login` 与 `/auth/me` 的响应体增加 `role` 字段，认证服务按 `account` 去业务库查 `app_user.role`。用户因此一次登录拿到完整身份，两个前端不必各自处理"已登录但角色未知"的中间态。

这处跨库读取不违反 ADR 0006：三个 database 同属一个 PostgreSQL 实例，分治的是关注点而不是安全边界。但 PostgreSQL 不支持跨 database 的 JOIN，因此实现上用一条只读的第二连接按 `account` 单条查询，而不是 `postgres_fdw`。

## Considered Options

在 `auth_users` 上加 `role` 列被否：等于把角色维护在两个地方，管理员改角色时要双写，漏一次就是权限错配。由 admin 前端额外请求 Java 的 `/api/users/me?username=` 被否：Java 侧目前没有任何鉴权实现，该端点等于允许任何人查询任意用户的角色。

## Consequences

认证服务多了一条对业务库的只读依赖，业务库不可用时登录会失败——这在演示环境下是可接受的耦合，但需要在健康检查里把两库连通性一起纳入。ADR 0008 的"通信层冻结"因此开了一个口子，范围仅限登录与 `/auth/me` 的响应体，SSE 协议不在其中。
