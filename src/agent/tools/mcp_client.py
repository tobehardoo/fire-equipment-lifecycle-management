"""按业务来源加载 MCP 工具并返回固定分组。"""

from __future__ import annotations

from copy import copy
import logging
import os
from typing import Any
from urllib.parse import urlsplit

from langchain_mcp_adapters.client import MultiServerMCPClient
from langchain_mcp_adapters.sessions import Connection, StreamableHttpConnection

from agent.connection_settings import AgentConnectionSettings, MODELSCOPE_MCP_HOST, read_agent_settings
from agent.tools.erp_access import apply_erp_access


logger = logging.getLogger(__name__)


def _redact_http_access_log(record: logging.LogRecord) -> bool:
    # MCP 端点的路径或查询参数可能带凭据；也不保留上游提供的响应短语。
    if record.msg == 'HTTP Request: %s %s "%s %d %s"':
        record.msg = "HTTP request completed (%s, status %s)"
        record.args = (record.args[0], record.args[3])
    return True


def _redact_mcp_transport_log(record: logging.LogRecord) -> bool:
    # SDK 传输日志可能包含会话标识、重定向地址或完整协议消息。
    if record.levelno < logging.WARNING:
        return False
    record.msg = "MCP HTTP transport reported an issue"
    record.args = ()
    record.exc_info = None
    record.exc_text = None
    return True


logging.getLogger("httpx").addFilter(_redact_http_access_log)
logging.getLogger("mcp.client.streamable_http").addFilter(_redact_mcp_transport_log)


def _modelscope_mcp_connection(url: str, access_token: str) -> StreamableHttpConnection:
    """仅向魔搭托管端点发送魔搭令牌。"""
    connection: StreamableHttpConnection = {"url": url, "transport": "streamable_http"}
    if not access_token:
        return connection

    try:
        endpoint = urlsplit(url)
    except ValueError:
        return connection
    if endpoint.scheme == "https" and endpoint.netloc.lower() in {
        MODELSCOPE_MCP_HOST, f"{MODELSCOPE_MCP_HOST}:443",
    }:
        connection["headers"] = {"Authorization": f"Bearer {access_token}"}
    return connection


MCP_SERVER_CONFIG_ORDER: dict[str, Connection] = {
    "erp-api": {
        "url": (
            f"http://{os.getenv('MYAGENT_MCP_HOST', '127.0.0.1')}:"
            f"{os.getenv('MYAGENT_MCP_PORT', '18081')}"
            f"{os.getenv('MYAGENT_MCP_PATH', '/mcp')}"
        ),
        "transport": "streamable_http",
    }
}

def _external_config(name: str, url: str, token: str) -> dict[str, Connection]:
    if not url:
        return {}
    return {name: _modelscope_mcp_connection(url, token)}

# 子 Agent 依赖项目定义的工具名，不能直接依赖外部 MCP 的供应商命名。
# 当前搜索 MCP 提供 bing_search，因此在工具发现边界统一为 web_search。
COMMON_TOOL_NAME_ALIASES = {"bing_search": "web_search"}


def _normalize_common_tool_names(tools: list[Any]) -> list[Any]:
    """将公共 MCP 工具名称适配为项目稳定的 Agent 工具契约。"""
    normalized_tools: list[Any] = []
    normalized_names: set[str] = set()

    for tool in tools:
        original_name = str(getattr(tool, "name", ""))
        normalized_name = COMMON_TOOL_NAME_ALIASES.get(original_name, original_name)

        if normalized_name in normalized_names:
            raise RuntimeError(f"公共 MCP 工具名称冲突: {normalized_name}")
        normalized_names.add(normalized_name)

        if normalized_name == original_name:
            normalized_tools.append(tool)
            continue

        # MCP 返回的 StructuredTool 是 Pydantic 模型；复制后改名会保留 schema 和回调。
        if hasattr(tool, "model_copy"):
            normalized_tools.append(tool.model_copy(update={"name": normalized_name}))
            continue

        # 测试替身和兼容工具不一定继承 Pydantic；复制避免改写调用方持有的对象。
        renamed_tool = copy(tool)
        setattr(renamed_tool, "name", normalized_name)
        normalized_tools.append(renamed_tool)

    return normalized_tools


async def _load_tools(
    server_config: dict[str, Connection],
    group_name: str,
    *,
    erp_access: bool = False,
) -> list[Any]:
    """
    连接一组 MCP Server 并合并其工具。

    Args:
        server_config: 当前工具组对应的 MCP Server 配置。
        group_name: 用于日志和异常信息的工具组名称。

    Returns:
        当前工具组内全部已发现的 MCP 工具。

    Raises:
        RuntimeError: MCP Server 连接或工具加载失败。
    """
    if not server_config:
        return []
    client = (
        MultiServerMCPClient(server_config, tool_interceptors=[apply_erp_access])
        if erp_access else MultiServerMCPClient(server_config)
    )
    tools_in_group: list[Any] = []

    for server_name in server_config:
        try:
            # MCP 连接和工具发现均为网络异步操作。
            server_tools = await client.get_tools(server_name=server_name)
        except Exception as exc:
            logger.warning("加载 %s MCP Server 工具失败 (%s): %s", group_name, type(exc).__name__, server_name)
            raise RuntimeError(
                f"无法加载 {group_name} MCP Server 的工具: {server_name}"
            ) from None

        tools_in_group.extend(server_tools)
        logger.info(
            "已从 %s MCP Server %s 加载 %d 个工具",
            group_name,
            server_name,
            len(server_tools),
        )

    return tools_in_group


async def load_mcp_tools(
    common_server_config: dict[str, Connection] | None = None,
    order_server_config: dict[str, Connection] | None = None,
    *,
    settings: AgentConnectionSettings | None = None,
) -> tuple[list[Any], list[Any]]:
    """
    加载公共工具和 Java ERP 工具，并按来源分别返回。

    Args:
        common_server_config: 可选的公共 MCP Server 配置。
        order_server_config: 可选的 Java ERP MCP Server 配置。

    Returns:
        ``(common_tools, order_tools)`` 二元组。前者是已有的公共工具，
        后者是 Java ERP MCP Server 暴露的采购业务工具。

    Raises:
        RuntimeError: 任一 MCP Server 连接或工具加载失败。
    """
    # 显式允许空配置，便于测试或按部署环境禁用某一类外部工具。
    common_config = common_server_config
    if common_config is None:
        connection = settings or read_agent_settings()
        common_config = _external_config("bing-search", connection.search_url, connection.modelscope_token)
    order_config = (
        MCP_SERVER_CONFIG_ORDER
        if order_server_config is None
        else order_server_config
    )
    common_tools = _normalize_common_tool_names(
        await _load_tools(common_config, "公共")
    )
    order_tools = await _load_tools(order_config, "采购", erp_access=True)
    logger.info(
        "MCP 工具加载完成: 公共工具 %d 个，采购工具 %d 个",
        len(common_tools),
        len(order_tools),
    )
    return common_tools, order_tools


async def load_chart_mcp_tools(
    chart_server_config: dict[str, Connection] | None = None,
    *,
    settings: AgentConnectionSettings | None = None,
) -> list[Any]:
    """
    加载图表子 Agent 使用的 ModelScope MCP 工具。

    Args:
        chart_server_config: 可选的图表 MCP Server 配置，主要用于测试或部署覆盖。

    Returns:
        ModelScope 图表 MCP Server 暴露的全部工具。

    Raises:
        RuntimeError: 图表 MCP Server 连接或工具发现失败。
    """
    config = chart_server_config
    if config is None:
        connection = settings or read_agent_settings()
        config = _external_config("charts-mcp", connection.chart_url, connection.modelscope_token)
    chart_tools = await _load_tools(config, "图表")
    logger.info("图表 MCP 工具加载完成: %d 个", len(chart_tools))
    return chart_tools
