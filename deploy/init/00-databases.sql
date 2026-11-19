-- 仅在 PostgreSQL 数据目录首次初始化时执行。
-- fire_safety_db 由 POSTGRES_DB 环境变量创建，此处只补建其余两个库。

-- 向量扩展建在业务库 fire_safety_db（initdb 默认连接库）。
-- P3 的法规检索表落地时若改用独立库，需要在该库重新执行本句。
CREATE EXTENSION IF NOT EXISTS vector;

-- LangGraph Store / Checkpointer 使用的库。
CREATE DATABASE langgraph_db;

-- 认证用户与会话使用的库。代码侧 ensure_initialized() 也会兜底创建，
-- 这里预先建出以便统一管理备份范围。
CREATE DATABASE myagent_auth;
