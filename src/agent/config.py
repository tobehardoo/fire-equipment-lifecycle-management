"""模型与 PostgreSQL 异步持久化的集中配置。"""

from __future__ import annotations

# ============================================================
# 模型配置
# ============================================================
import asyncio
import os
import sys
from contextlib import AsyncExitStack
from pathlib import Path
from typing import TYPE_CHECKING
from urllib.parse import quote_plus

from langchain_deepseek import ChatDeepSeek

from agent.connection_settings import AgentConnectionSettings, environment_settings
from agent.env import load_project_dotenv

if TYPE_CHECKING:
    from langgraph.checkpoint.postgres.aio import AsyncPostgresSaver
    from langgraph.store.postgres.aio import AsyncPostgresStore

# psycopg 的异步连接不支持 Windows 默认的 ProactorEventLoop。
# 应用模块在 Uvicorn 创建事件循环前加载本配置，因此在这里统一使用 Selector 策略。
if sys.platform == "win32":
    asyncio.set_event_loop_policy(asyncio.WindowsSelectorEventLoopPolicy())

PROJECT_ROOT = Path(__file__).resolve().parents[2]
load_project_dotenv(PROJECT_ROOT, override=True)
MODEL_KEY_REQUIRED_MESSAGE = "尚未配置 DeepSeek API Key，请联系管理员"


class AgentModelNotConfigured(RuntimeError):
    """模型设置尚未填写，配置和只读会话仍可使用。"""


def build_chat_model(
    settings: AgentConnectionSettings, *, summary: bool = False, read_only: bool = False,
) -> ChatDeepSeek:
    if not settings.deepseek_key and not read_only:
        raise AgentModelNotConfigured(MODEL_KEY_REQUIRED_MESSAGE)
    return ChatDeepSeek(
        model=settings.deepseek_model,
        api_key=settings.deepseek_key or "unconfigured-read-only",
        base_url=settings.deepseek_base_url,
        temperature=0.3 if summary else None,
        extra_body={"thinking": {"type": "disabled"}},
    )


# 图结构读取及离线测试需要模型对象，但不会通过该对象连接在线模型。
MAIN_MODEL = build_chat_model(environment_settings(), read_only=True)
SUMMARY_MODEL = build_chat_model(environment_settings(), summary=True, read_only=True)

# ============================================================
# Agent 运行保护
# ============================================================
# 限制按单次 Agent run 计数；恢复中断会开启新的 run，避免长期会话被历史调用耗尽。
MAIN_AGENT_MODEL_RUN_LIMIT = 50
MAIN_AGENT_TOOL_RUN_LIMIT = 50
SUBAGENT_MODEL_RUN_LIMIT = 50
SUBAGENT_TOOL_RUN_LIMIT = 50
ASYNC_SUBAGENT_MODEL_RUN_LIMIT = 50
# 合规值班简报通常需盘点台账、到期/超期、巡检履历、配备缺口、设施停用与风险汇总，
# 32 次工具调用易在收尾前提前截断；与主 Agent/同步子 Agent 对齐为 50，仍保留循环保护。
ASYNC_SUBAGENT_TOOL_RUN_LIMIT = 50
# 显式高于模型/工具限额之和及节点跳转开销（每轮含 middleware/model/tools 多跳），
# 确保由中间件 exit_behavior="end" 优雅收尾而非触发 GraphRecursionError。
GRAPH_RECURSION_LIMIT = int(os.getenv("MYAGENT_GRAPH_RECURSION_LIMIT", "200"))

# ============================================================
# OpenSandbox 配置
# ============================================================
# API key 只从环境变量读取，避免把凭据写入项目文件或日志。
OPEN_SANDBOX_HOST = os.getenv("OPEN_SANDBOX_HOST", "127.0.0.1")
OPEN_SANDBOX_PORT = int(os.getenv("OPEN_SANDBOX_PORT", "18083"))
OPEN_SANDBOX_API_KEY = os.getenv("OPEN_SANDBOX_API_KEY")
OPEN_SANDBOX_USE_SERVER_PROXY = os.getenv(
    "OPEN_SANDBOX_USE_SERVER_PROXY", "false"
).lower() in {"1", "true", "yes", "on"}
# 先用 sandbox/Dockerfile 构建本地多语言镜像；默认值仅影响新建沙箱。
OPEN_SANDBOX_IMAGE = os.getenv(
    "OPEN_SANDBOX_IMAGE",
    "firesafety-sandbox:1",
)
OPEN_SANDBOX_DEFAULT_TIMEOUT_SECONDS = int(
    os.getenv("OPEN_SANDBOX_DEFAULT_TIMEOUT_SECONDS", "120")
)
OPEN_SANDBOX_SANDBOX_TIMEOUT_SECONDS = int(
    os.getenv("OPEN_SANDBOX_SANDBOX_TIMEOUT_SECONDS", "86400")
)
# 启动只调度一个无用户预热实例；创建与每次访问续期共用上面的有效期。
# 预热失败退回按需创建，不启动周期保活任务。
OPEN_SANDBOX_PREWARM_ENABLED = os.getenv(
    "OPEN_SANDBOX_PREWARM_ENABLED", "true"
).lower() in {"1", "true", "yes", "on"}
OPEN_SANDBOX_CPU_LIMIT = os.getenv("OPEN_SANDBOX_CPU_LIMIT", "2")
OPEN_SANDBOX_MEMORY_LIMIT = os.getenv("OPEN_SANDBOX_MEMORY_LIMIT", "2Gi")
_EGRESS_DEFAULT = os.getenv("OPEN_SANDBOX_NETWORK_EGRESS_DEFAULT", "deny").strip().lower()
OPEN_SANDBOX_NETWORK_EGRESS_DEFAULT = _EGRESS_DEFAULT if _EGRESS_DEFAULT in {"allow", "deny"} else "deny"

# ============================================================
# Agent 文件常量
# ============================================================
# 主 Agent 只读指引文件
AGENTS_MD_FILENAME = "/AGENTS.md"
# 技能文件仅保存在项目内的受限目录。主 Agent 和每个子 Agent 使用独立子目录，
# 分配技能时会把文件从主 Agent 的暂存目录移动到对应子 Agent 的目录。
SKILLS_ROOT = Path(__file__).parent / "skills"
MAIN_SKILLS_PATH = "/skills/main/"
SUBAGENT_SKILLS_PATH = "/skills/subagents"

# ============================================================
# PostgreSQL 持久化配置
# ============================================================
DB_HOST = os.getenv("DB_HOST", "localhost")
DB_PORT = os.getenv("DB_PORT", "5432")
DB_NAME = os.getenv("DB_NAME", "langgraph_db")
DB_USER = os.getenv("DB_USER", "langgraph_user")
DB_PASSWORD = os.getenv("DB_PASSWORD", "")
DB_SSLMODE = os.getenv("DB_SSLMODE", "disable")
POSTGRES_URI = (
    f"postgresql://{quote_plus(DB_USER)}:{quote_plus(DB_PASSWORD)}"
    f"@{DB_HOST}:{DB_PORT}/{quote_plus(DB_NAME)}"
    f"?sslmode={quote_plus(DB_SSLMODE)}"
)

POSTGRES_POOL_MAX_SIZE = max(2, int(os.getenv("MYAGENT_PG_POOL_MAX_SIZE", "10")))


async def create_async_persistence() -> tuple[AsyncPostgresStore, AsyncPostgresSaver]:
    """
    创建供异步 Agent 调用使用的 PostgreSQL Store 和 Checkpointer。
    """
    from langgraph.checkpoint.postgres.aio import AsyncPostgresSaver
    from langgraph.store.postgres.aio import AsyncPostgresStore
    from psycopg.rows import dict_row
    from psycopg_pool import AsyncConnectionPool

    # 每个池维持一个连接，借用前检查并替换断开的连接。
    # 任意建连或 setup 失败（包括取消）都回收已经创建的池；成功后移交给 Loader。
    async with AsyncExitStack() as resources:
        pools = []
        for name in ("langgraph-store", "langgraph-checkpointer"):
            pool = AsyncConnectionPool(
                POSTGRES_URI,
                kwargs={"autocommit": True, "prepare_threshold": 0, "row_factory": dict_row, "connect_timeout": 15},
                min_size=1,
                max_size=POSTGRES_POOL_MAX_SIZE,
                open=False,
                name=name,
                check=AsyncConnectionPool.check_connection,
            )
            resources.push_async_callback(pool.close)
            await pool.open(wait=True)
            pools.append(pool)
        store_pool, checkpointer_pool = pools
        store = AsyncPostgresStore(conn=store_pool)
        checkpointer = AsyncPostgresSaver(conn=checkpointer_pool)
        # setup 只维护框架表结构，不覆盖历史数据。
        await store.setup()
        await checkpointer.setup()
        resources.pop_all()
        return store, checkpointer


async def close_async_persistence(store: AsyncPostgresStore, checkpointer: AsyncPostgresSaver) -> None:
    """
    关闭 Store 和 Checkpointer 各自持有的数据库连接池。
    """
    # 两个池由 create_async_persistence 创建，服务停止时必须成对释放。
    try:
        await checkpointer.conn.close()
    finally:
        await store.conn.close()
