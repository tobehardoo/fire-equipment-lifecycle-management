"""MCP 工具分组加载的单元测试。"""

from __future__ import annotations

import importlib.util
import os
import unittest
from types import ModuleType, SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, call, patch

from agent.tools import mcp_client
from agent.tools.mcp_client import load_chart_mcp_tools, load_mcp_tools


def _import_client_with_environment(environment: dict[str, str]) -> ModuleType:
    spec = importlib.util.spec_from_file_location("test_modelscope_client", mcp_client.__file__)
    assert spec is not None and spec.loader is not None
    module = importlib.util.module_from_spec(spec)
    with patch.dict(os.environ, environment):
        spec.loader.exec_module(module)
    return module


class McpClientTests(unittest.IsolatedAsyncioTestCase):
    """验证公共工具和 Java ERP 工具保持独立分组。"""

    async def test_load_mcp_tools_returns_tools_by_server_group(self) -> None:
        """两个 MCP Server 的工具应按调用方指定的组分别返回。"""
        common_tools = [SimpleNamespace(name="web_search")]
        order_tools = [
            SimpleNamespace(name="supplier_query"),
            SimpleNamespace(name="order_create"),
        ]
        client = MagicMock()
        client.get_tools = AsyncMock(
            side_effect=lambda *, server_name: (
                common_tools if server_name == "bing-search" else order_tools
            )
        )

        with patch(
            "agent.tools.mcp_client.MultiServerMCPClient",
            return_value=client,
        ) as client_factory:
            loaded_common_tools, loaded_order_tools = await load_mcp_tools(
                common_server_config={"bing-search": {"url": "https://common.example/mcp"}},
                order_server_config={"erp-api": {"url": "http://erp.example/mcp"}},
            )

        self.assertEqual(loaded_common_tools, common_tools)
        self.assertEqual(loaded_order_tools, order_tools)
        self.assertEqual(client_factory.call_count, 2)
        client.get_tools.assert_has_awaits(
            [call(server_name="bing-search"), call(server_name="erp-api")]
        )

    async def test_load_mcp_tools_exposes_bing_search_as_web_search(self) -> None:
        """公共搜索 MCP 的实现名称必须符合子 Agent 的统一工具契约。"""
        common_tools = [SimpleNamespace(name="bing_search")]
        client = MagicMock()
        client.get_tools = AsyncMock(return_value=common_tools)

        with patch(
            "agent.tools.mcp_client.MultiServerMCPClient",
            return_value=client,
        ):
            loaded_common_tools, loaded_order_tools = await load_mcp_tools(
                common_server_config={"bing-search": {"url": "https://common.example/mcp"}},
                order_server_config={},
            )

        self.assertEqual([tool.name for tool in loaded_common_tools], ["web_search"])
        self.assertEqual(loaded_order_tools, [])

    async def test_load_chart_mcp_tools_returns_chart_tools(self) -> None:
        """图表 MCP 工具应独立于公共和采购工具组加载。"""
        chart_tools = [SimpleNamespace(name="generate_bar_chart")]
        client = MagicMock()
        client.get_tools = AsyncMock(return_value=chart_tools)

        with patch(
            "agent.tools.mcp_client.MultiServerMCPClient",
            return_value=client,
        ) as client_factory:
            loaded_tools = await load_chart_mcp_tools(
                {"charts-mcp": {"url": "https://charts.example/mcp"}}
            )

        self.assertEqual(loaded_tools, chart_tools)
        client_factory.assert_called_once_with(
            {"charts-mcp": {"url": "https://charts.example/mcp"}}
        )
        client.get_tools.assert_awaited_once_with(server_name="charts-mcp")

    async def test_modelscope_accepts_full_urls_and_preserves_token_fallback(self) -> None:
        search_url = "https://search.example/instance/stream?key=example"
        charts_url = "https://charts.example/hosted/instance"
        for configured_search, configured_charts, expected_search, expected_charts in (
            (search_url, charts_url, search_url, charts_url),
            (
                "",
                "",
                "https://mcp.api-inference.modelscope.net/search-test-token/mcp",
                "https://mcp.api-inference.modelscope.net/chart-test-token/mcp",
            ),
        ):
            with self.subTest(full_urls=bool(configured_search)):
                module = _import_client_with_environment({
                    "MODELSCOPE_BING_SEARCH_MCP_URL": configured_search,
                    "MODELSCOPE_CHARTS_MCP_URL": configured_charts,
                    "MODELSCOPE_BING_SEARCH_MCP_TOKEN": "search-test-token",
                    "MODELSCOPE_CHARTS_MCP_TOKEN": "chart-test-token",
                    "MODELSCOPE_MCP_ACCESS_TOKEN": "",
                })
                client = SimpleNamespace(get_tools=AsyncMock(return_value=[]))
                with patch.object(module, "MultiServerMCPClient", return_value=client) as factory:
                    await module.load_mcp_tools(order_server_config={})
                    await module.load_chart_mcp_tools()

                self.assertEqual(factory.call_args_list[0], call({
                    "bing-search": {"url": expected_search, "transport": "streamable_http"},
                }))
                self.assertEqual(factory.call_args_list[-1], call({
                    "charts-mcp": {"url": expected_charts, "transport": "streamable_http"},
                }))

    async def test_modelscope_bearer_auth_is_scoped_to_official_https_endpoints(self) -> None:
        search_url = "https://mcp.api-inference.modelscope.net/search/mcp"
        expected_headers = {"Authorization": "Bearer test-access-token"}
        for charts_url, expected_chart_headers in (
            ("", expected_headers),
            ("http://127.0.0.1:18084/mcp", None),
            ("https://mcp.api-inference.modelscope.net.example/mcp", None),
            ("http://mcp.api-inference.modelscope.net/charts/mcp", None),
            ("https://example.com@mcp.api-inference.modelscope.net/charts/mcp", None),
        ):
            with self.subTest(charts_url=charts_url):
                module = _import_client_with_environment({
                    "MODELSCOPE_BING_SEARCH_MCP_URL": search_url,
                    "MODELSCOPE_CHARTS_MCP_URL": charts_url,
                    "MODELSCOPE_CHARTS_MCP_TOKEN": "chart-connection-id",
                    "MODELSCOPE_MCP_ACCESS_TOKEN": "test-access-token",
                })
                client = SimpleNamespace(get_tools=AsyncMock(return_value=[]))
                with patch.object(module, "MultiServerMCPClient", return_value=client) as factory:
                    await module.load_mcp_tools()
                    await module.load_chart_mcp_tools()

                common_config, order_config, chart_config = (
                    invocation.args[0] for invocation in factory.call_args_list
                )
                self.assertEqual(common_config["bing-search"].get("headers"), expected_headers)
                self.assertNotIn("headers", order_config["erp-api"])
                self.assertEqual(chart_config["charts-mcp"].get("headers"), expected_chart_headers)
