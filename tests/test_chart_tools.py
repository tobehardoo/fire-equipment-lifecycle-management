"""图表 MCP 工具压缩适配层的单元测试。"""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

from langchain_core.messages import AIMessage
from langgraph.graph import MessagesState, StateGraph
from langgraph.prebuilt import ToolNode

from agent.tools.chart_tools import create_chart_tools
from api.message_utils import extract_visualization
from services import visualization_artifacts


TASK_ID = "3f2b8c1e-9a4d-4c6f-8b2a-1d5e7f9a0b3c"


class ChartToolTests(unittest.IsolatedAsyncioTestCase):
    """验证图表目录、Schema 查询和统一生成入口。"""

    def setUp(self) -> None:
        class FakeSchema:
            @classmethod
            def model_json_schema(cls):
                return {
                    "type": "object",
                    "properties": {
                        "data": {
                            "type": "array",
                            "items": {
                                "type": "object",
                                "properties": {
                                    "category": {"type": "string"},
                                    "value": {"type": "number"},
                                },
                                "required": ["category", "value"],
                            },
                        }
                    },
                    "required": ["data"],
                }

        self.chart_tool = SimpleNamespace(
            name="generate_bar_chart",
            description="Generate a bar chart for comparing categories.",
            args_schema=FakeSchema,
            ainvoke=AsyncMock(return_value="<html><body><h1>Chart</h1></body></html>"),
        )
        self.get_spec, self.generate = create_chart_tools([self.chart_tool])

    async def generate_in_graph(self, arguments: dict) -> str:
        graph = StateGraph(MessagesState)
        graph.add_node("tools", ToolNode([self.generate]))
        graph.set_entry_point("tools")
        graph.set_finish_point("tools")
        state = await graph.compile().ainvoke(
            {"messages": [AIMessage(content="", tool_calls=[
                {"name": self.generate.name, "id": "tool-call", "args": arguments},
            ])]},
            {"configurable": {"thread_id": TASK_ID}},
        )
        return state["messages"][-1].content

    def test_exposes_only_two_compact_tools(self) -> None:
        """底层工具应被压缩成 Schema 查询和统一生成两个入口。"""
        self.assertEqual(self.get_spec.name, "get_chart_spec")
        self.assertEqual(self.generate.name, "generate_visualization")
        self.assertIn("bar", self.get_spec.description)
        self.assertIn("bar", self.generate.description)
        self.assertEqual(set(self.generate.tool_call_schema.model_fields), {"chart_type", "chart_config"})

    def test_get_chart_spec_returns_schema_and_minimum_example(self) -> None:
        """Schema 查询应返回底层字段定义和可读的最小示例。"""
        spec = json.loads(self.get_spec.invoke({"chart_type": "bar"}))

        self.assertEqual(spec["tool_name"], "generate_bar_chart")
        self.assertEqual(spec["input_schema"]["required"], ["data"])
        self.assertEqual(
            spec["minimum_example"],
            {"data": [{"category": "示例", "value": 1}]},
        )

    async def test_generate_visualization_returns_persistent_artifact_record(self) -> None:
        """真实生成入口保存 HTML 和对应的导出数据，模型只收到资源标识。"""
        config = {"title": "点位超期器材", "data": [{"category": "教学楼一层", "value": 4}]}

        with tempfile.TemporaryDirectory() as directory, patch.object(
            visualization_artifacts, "VISUALIZATION_DIR", Path(directory),
        ):
            result = await self.generate_in_graph(
                {"chart_type": "bar", "chart_config": config}
            )
            artifact = json.loads(result)
            visualization = extract_visualization(result)
            self.assertTrue(visualization["png_available"])
            path = visualization_artifacts.get_visualization_path(artifact["artifact_id"])
            self.assertEqual(path.read_bytes(), b"<html><body><h1>Chart</h1></body></html>")
            spec = visualization_artifacts.get_chart_export_spec(path)
            self.assertEqual(spec.title, "点位超期器材")
            self.assertEqual([(point.label, point.value) for point in spec.points], [("教学楼一层", 4)])

        self.assertEqual(artifact["type"], "chart_artifact")
        self.assertRegex(artifact["artifact_id"], r"^[0-9a-f]{32}$")
        self.assertNotIn("base64", artifact)
        self.assertNotIn("data", artifact)
        self.assertEqual(artifact["mime_type"], "text/html")
        self.chart_tool.ainvoke.assert_awaited_once_with(
            {**config, "format": "html"}
        )

    async def test_generate_visualization_does_not_expose_html_url(self) -> None:
        """HTML URL 应在工具边界内下载，而不是进入 Agent 消息。"""
        self.chart_tool.ainvoke.return_value = "https://charts.example/chart.html"

        with (
            patch("agent.tools.chart_tools._validate_public_https_url"),
            patch(
                "agent.tools.chart_tools.httpx.AsyncClient",
            ) as client_class,
            patch(
                "agent.tools.chart_tools.save_visualization",
                return_value={
                    "artifact_id": "b" * 32,
                    "mime_type": "text/html",
                    "path": "runtime/visualizations/test.html",
                },
            ) as save_visualization,
        ):
            async def _aiter_bytes():
                yield b"<html><body>chart</body></html>"

            stream_cm = AsyncMock()
            stream_cm.__aenter__.return_value = SimpleNamespace(
                raise_for_status=lambda: None,
                aiter_bytes=_aiter_bytes,
            )
            client_class.return_value.__aenter__.return_value.stream = lambda *_args, **_kwargs: stream_cm
            result = await self.generate_in_graph(
                {"chart_type": "bar", "chart_config": {"data": []}}
            )

        artifact = json.loads(result)
        self.assertEqual(artifact["type"], "chart_artifact")
        self.assertNotIn("html_url", str(result))
        self.assertNotIn("chart.html", str(result))
        save_visualization.assert_called_once_with(
            b"<html><body>chart</body></html>",
            "text/html",
            task_id=TASK_ID,
            png_spec=None,
        )

    async def test_unknown_chart_type_returns_error_without_tool_call(self) -> None:
        """未知类型应返回可读错误且不触发远端调用。"""
        result = json.loads(
            await self.generate_in_graph(
                {"chart_type": "unknown", "chart_config": {}}
            )
        )

        self.assertEqual(result["error"], "未知图表类型: unknown")
        self.chart_tool.ainvoke.assert_not_called()
