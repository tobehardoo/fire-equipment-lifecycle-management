"""为 Agent Protocol 构造已注册的异步子 Agent 图。"""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

from deepagents import create_deep_agent
from deepagents.backends import CompositeBackend
from langgraph_sdk.runtime import ServerRuntime
from opensandbox.config.connection_sync import ConnectionConfigSync
from opensandbox.sync import SandboxSync

from agent.subagents.async_registry import get_async_subagent_registration
from agent.config import (
    ASYNC_SUBAGENT_MODEL_RUN_LIMIT,
    ASYNC_SUBAGENT_TOOL_RUN_LIMIT,
    AgentModelNotConfigured,
    MAIN_MODEL,
    MODEL_KEY_REQUIRED_MESSAGE,
    OPEN_SANDBOX_API_KEY,
    OPEN_SANDBOX_DEFAULT_TIMEOUT_SECONDS,
    OPEN_SANDBOX_HOST,
    OPEN_SANDBOX_PORT,
    OPEN_SANDBOX_USE_SERVER_PROXY,
    SKILLS_ROOT,
    SUMMARY_MODEL,
    build_chat_model,
)
from agent.connection_settings import AgentConnectionSettings, read_agent_settings
from agent.backends.skill_sync import SandboxSkillSynchronizer
from agent.middlewares.agent_protection import build_agent_protection_middleware
from agent.middlewares.skills_sync import SandboxSkillsMiddleware
from agent.backends.open_sandbox import OpenSandboxBackend
from agent.backends.sandbox_proxy import SandboxBackendProxy
from agent.subagents.loader import load_subagent
from agent.tools.erp_access import ErpRun, erp_run


async def _load_subagent_config(name: str, settings: AgentConnectionSettings) -> dict[str, Any]:
    """加载指定异步子 Agent 的 YAML 配置和独立工具。"""
    registration = get_async_subagent_registration(name)
    return load_subagent(
        registration.config_path,
        await registration.tool_loader(settings),
        optional_tools=("web_search", "generate_visualization", "get_chart_spec"),
    )


def build_async_subagent_graph(
    name: str,
    sandbox_backend: SandboxBackendProxy,
    *,
    settings: AgentConnectionSettings | None = None,
    subagent_config: dict[str, Any] | None = None,
) -> Any:
    """
    用相同后端类型构建执行和只读图，保持节点、工具及状态拓扑一致。
    """
    registration = get_async_subagent_registration(name)
    if subagent_config is None:
        subagent_config = load_subagent(registration.config_path, None)

    model = MAIN_MODEL if settings is None else build_chat_model(settings)
    summary_model = SUMMARY_MODEL if settings is None else build_chat_model(settings, summary=True)

    backend = CompositeBackend(
        default=sandbox_backend,
        routes={},
    )
    skill_synchronizer = SandboxSkillSynchronizer(
        SKILLS_ROOT,
        Path(__file__).parent.parent / "memory" / "AGENTS.md",
    )
    return create_deep_agent(
        model=model,
        system_prompt=subagent_config["system_prompt"],
        tools=subagent_config["tools"],
        skills=subagent_config.get("skills", []),
        backend=backend,
        middleware=[
            # 远程图共享用户沙箱，必须先同步本地技能，才能读取 YAML 指向的技能目录。
            SandboxSkillsMiddleware(
                backend=backend,
                sources=subagent_config.get("skills", []),
                synchronizer=skill_synchronizer,
            ),
            *build_agent_protection_middleware(
                backend=backend,
                summary_model=summary_model,
                model_run_limit=ASYNC_SUBAGENT_MODEL_RUN_LIMIT,
                tool_run_limit=ASYNC_SUBAGENT_TOOL_RUN_LIMIT,
            ),
        ],
        # YAML 中声明的订单写操作审批必须传入图工厂；仅保留在配置中不会生效。
        interrupt_on=subagent_config.get("interrupt_on"),
        checkpointer=None,
        name=registration.graph_id,
    )


@asynccontextmanager
async def compliance_inspector_agent(runtime: ServerRuntime) -> AsyncIterator[Any]:
    """
    只在执行上下文连接沙箱，并在图的生命周期结束后释放客户端。
    """
    proxy = SandboxBackendProxy()
    name = "compliance_inspector"
    try:
        execution = runtime.execution_runtime
        settings = None
        subagent_config = None
        read_grant: str | None = None
        if execution is not None:
            context = execution.context or {}
            sandbox_id = context.get("sandbox_id") if isinstance(context, dict) else getattr(context, "sandbox_id", None)
            candidate = context.get("erp_read_grant") if isinstance(context, dict) else getattr(context, "erp_read_grant", None)
            if isinstance(candidate, str):
                read_grant = candidate
            if not sandbox_id:
                raise RuntimeError("异步任务缺少 sandbox_id 上下文")
            if not OPEN_SANDBOX_API_KEY:
                raise RuntimeError("未配置 OPEN_SANDBOX_API_KEY，异步子 Agent 无法连接沙箱")
            settings = read_agent_settings()
            if not settings.deepseek_key:
                raise AgentModelNotConfigured(MODEL_KEY_REQUIRED_MESSAGE)
            subagent_config = await _load_subagent_config(name, settings)
            connection = ConnectionConfigSync(
                api_key=OPEN_SANDBOX_API_KEY,
                domain=f"{OPEN_SANDBOX_HOST}:{OPEN_SANDBOX_PORT}",
                use_server_proxy=OPEN_SANDBOX_USE_SERVER_PROXY,
            )
            task = asyncio.create_task(asyncio.to_thread(
                SandboxSync.connect, str(sandbox_id), connection_config=connection,
            ))
            try:
                sandbox = await asyncio.shield(task)
            except asyncio.CancelledError:
                # 同步 SDK 可能在取消后仍完成；必须接住结果并关闭已创建的客户端。
                try:
                    sandbox = await task
                except Exception:
                    pass
                else:
                    await asyncio.to_thread(sandbox.close)
                raise
            try:
                backend = OpenSandboxBackend(sandbox, OPEN_SANDBOX_DEFAULT_TIMEOUT_SECONDS)
            except BaseException:
                await asyncio.to_thread(sandbox.close)
                raise
            proxy.replace_backend(backend)
        with erp_run(ErpRun("", "", None, read_grant=read_grant)):
            yield build_async_subagent_graph(name, proxy, settings=settings, subagent_config=subagent_config)
    finally:
        await asyncio.to_thread(proxy.close)
