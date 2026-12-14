"""器材台账子 Agent 配置的单元测试。"""

from __future__ import annotations

import unittest
from dataclasses import replace
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

from agent.connection_settings import environment_settings
from agent.main_agent import create_main_agent
from agent.subagents.loader import load_subagent


CONFIG_PATH = "src/agent/subagents/configs/equipment_ledger.yaml"

ERP_TOOL_NAMES = [
    "equipment_search",
    "equipment_detail",
    "equipment_availability",
    "model_query",
    "location_query",
    "spatial_tree",
    "supplier_query",
    "equipment_enable",
    "equipment_transfer",
    "inspection_submit",
    "equipment_pending_scrap",
    "equipment_scrap",
    "purchase_request_query",
    "purchase_request_create",
    "purchase_order_query",
    "purchase_order_convert",
    "purchase_order_receive",
    "purchase_order_lines",
    "regulation_search",
]


def _erp_tools(names: list[str] | None = None) -> list[SimpleNamespace]:
    return [SimpleNamespace(name=name) for name in (names or ERP_TOOL_NAMES)]


class EquipmentLedgerSubagentTests(unittest.TestCase):
    """确保台账子 Agent 接收台账工具、基础档案工具和人工补充工具。"""

    def test_loads_ledger_tools_and_interrupt_configuration(self) -> None:
        """YAML 配置应保留不可逆动作的审批规则，并补入本地补充工具。"""
        available_tools = [*_erp_tools(), SimpleNamespace(name="web_search")]

        subagent = load_subagent(CONFIG_PATH, available_tools, local_tools=[
            SimpleNamespace(name="request_additional_info"),
        ])

        self.assertEqual(subagent["name"], "equipment_ledger")
        self.assertEqual(
            [tool.name for tool in subagent["tools"]],
            [*ERP_TOOL_NAMES, "web_search", "request_additional_info"],
        )

        # 所有改变器材状态、关闭待办或涉及金额的动作必须经过审批
        for action in (
            "equipment_enable",
            "equipment_transfer",
            "inspection_submit",
            "equipment_pending_scrap",
            "equipment_scrap",
            "purchase_request_create",
            "purchase_order_convert",
            "purchase_order_receive",
        ):
            self.assertEqual(
                subagent["interrupt_on"][action]["allowed_decisions"],
                ["approve", "reject"],
            )

        # 只读动作不应制造额外确认
        self.assertNotIn("equipment_search", subagent["interrupt_on"])
        self.assertNotIn("regulation_search", subagent["interrupt_on"])

        self.assertIn("不得先用文字询问", subagent["system_prompt"])
        self.assertEqual(subagent["skills"], ["/skills/subagents/equipment_ledger/"])

    def test_rejects_missing_configured_erp_tool(self) -> None:
        """ERP 工具不完整时不能构造会在运行时失败的子 Agent。"""
        incomplete = _erp_tools(["equipment_search", "equipment_detail"])

        with self.assertRaisesRegex(ValueError, "equipment_availability"):
            load_subagent(CONFIG_PATH, incomplete, local_tools=[
                SimpleNamespace(name="request_additional_info"),
            ])


class MainAgentSubagentTests(unittest.IsolatedAsyncioTestCase):
    """验证主 Agent、同步台账子 Agent 与异步合规巡检的注册边界。"""

    async def test_registers_common_information_tool_on_main_and_ledger_subagent(self) -> None:
        common_tool = SimpleNamespace(name="web_search")
        erp_tools = _erp_tools()
        created_agent = MagicMock()
        sandbox_backend = MagicMock()

        with (
            patch(
                "agent.main_agent.load_mcp_tools",
                new=AsyncMock(return_value=([common_tool], erp_tools)),
            ),
            patch("agent.main_agent.create_deep_agent", return_value=created_agent) as factory,
            patch("agent.main_agent.create_skill_management_tools", return_value=[]) as skill_factory,
        ):
            result = await create_main_agent(
                {"configurable": {"user_id": "u1", "username": "张三"}},
                store=MagicMock(),
                checkpointer=MagicMock(),
                sandbox_backend=sandbox_backend,
                settings=replace(environment_settings(), deepseek_key="offline-test"),
            )

        self.assertIs(result, created_agent)
        self.assertIs(skill_factory.call_args.kwargs["sandbox_backend"], sandbox_backend)
        arguments = factory.call_args.kwargs
        self.assertEqual(
            [tool.name for tool in arguments["tools"]],
            ["web_search", "start_async_task", "request_additional_info"],
        )
        child = arguments["subagents"][0]
        self.assertEqual(child["name"], "equipment_ledger")
        self.assertEqual(
            [tool.name for tool in child["tools"]],
            [*ERP_TOOL_NAMES, "web_search", "request_additional_info"],
        )
        self.assertNotIn(
            "general-purpose",
            [subagent["name"] for subagent in arguments["subagents"]],
        )
        async_subagent = arguments["subagents"][1]
        self.assertEqual(async_subagent["name"], "compliance_inspector")

        self.assertEqual(
            [middleware.name for middleware in child["middleware"]],
            [
                "SkillsMiddleware",
                "SummarizationMiddleware",
                "ModelCallLimitMiddleware",
                "ToolCallLimitMiddleware",
            ],
        )
        self.assertEqual(len(arguments["subagents"]), 2)
        self.assertIn("start_async_task", arguments["system_prompt"])
        self.assertIn("报废年限", arguments["system_prompt"])
        self.assertEqual(
            [middleware.name for middleware in arguments["middleware"]],
            [
                "context_injection",
                "SkillsMiddleware",
                "SummarizationMiddleware",
                "SummarizationToolMiddleware",
                "ModelCallLimitMiddleware",
                "ToolCallLimitMiddleware",
                "skill_management_visibility",
                "async_task_status_visibility",
                "MemoryUpdateMiddleware",
            ],
        )
