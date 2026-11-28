"""ERP 工具的运行时身份与审批绑定回归。"""

from __future__ import annotations

import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

from fastapi.testclient import TestClient
from langchain_core.tools import ToolException
from langchain_mcp_adapters.interceptors import MCPToolCallRequest

from agent.erp_read_grants import issue_read_grant, verify_read_grant
from agent.tools.erp_access import ErpRun, apply_erp_access, approved_actions, erp_run, make_background_read_grant
from api.chat import app


class AgentErpAccessTests(unittest.IsolatedAsyncioTestCase):
    async def test_write_is_restricted_to_exact_persisted_approval(self) -> None:
        arguments = {"equipment_id": 21, "reason": "检测异常"}
        checkpoint = SimpleNamespace(id="decision-1", value={
            "action_requests": [{"name": "equipment_scrap", "args": arguments}],
        })
        request = MCPToolCallRequest("equipment_scrap", arguments, "erp-api")
        handler = AsyncMock()
        with patch.dict("os.environ", {"FIRESAFETY_MCP_TOKEN": "test-key"}):
            rejected = approved_actions([checkpoint], {"decision-1": {"decisions": [{"type": "reject"}]}})
            with erp_run(ErpRun("myagent_session=test", "thread", "message", rejected)):
                with self.assertRaises(ToolException):
                    await apply_erp_access(request, handler)
            handler.assert_not_awaited()

            approved = approved_actions([checkpoint], {"decision-1": {"decisions": [{"type": "approve"}]}})
            with erp_run(ErpRun("myagent_session=test", "thread", "message", approved)):
                with self.assertRaises(ToolException):
                    await apply_erp_access(request.override(args={"equipment_id": 22}), handler)
                await apply_erp_access(request, handler)
                with self.assertRaises(ToolException):
                    await apply_erp_access(request, handler)
        handler.assert_awaited_once()
        headers = handler.call_args.args[0].headers
        self.assertEqual(headers["Cookie"], "myagent_session=test")
        self.assertEqual(headers["X-Firesafety-Approved"], "1")
        self.assertEqual(headers["X-Firesafety-Thread"], "thread")
        self.assertEqual(headers["X-Firesafety-Message"], "message")

    async def test_user_initiated_read_forwards_the_business_session(self) -> None:
        request = MCPToolCallRequest("todo_overdue_list", {}, "erp-api")
        handler = AsyncMock()
        with patch.dict("os.environ", {"FIRESAFETY_MCP_TOKEN": "test-key"}):
            with erp_run(ErpRun("myagent_session=test", "thread", None)):
                await apply_erp_access(request, handler)
        self.assertEqual(handler.call_args.args[0].headers, {
            "X-Firesafety-Mcp": "test-key", "Cookie": "myagent_session=test",
        })

    async def test_launcher_key_survives_blank_dotenv_value(self) -> None:
        request = MCPToolCallRequest("todo_due_list", {}, "erp-api")
        handler = AsyncMock()
        with patch.dict("os.environ", {"FIRESAFETY_MCP_TOKEN": "", "FIRESAFETY_LAUNCH_MCP_TOKEN": "test-key"}):
            await apply_erp_access(request, handler)
        self.assertEqual(handler.call_args.args[0].headers, {"X-Firesafety-Mcp": "test-key"})

    async def test_async_read_grant_does_not_carry_cookie_or_write_permission(self) -> None:
        handler = AsyncMock()
        with patch.dict("os.environ", {"FIRESAFETY_MCP_TOKEN": "test-key"}):
            with erp_run(ErpRun("myagent_session=unique-test-session", "thread", None)):
                grant = make_background_read_grant()
            self.assertIsNotNone(grant)
            self.assertNotIn("unique-test-session", grant)
            self.assertIsNotNone(verify_read_grant(grant))
            self.assertIsNone(verify_read_grant(f"{'0' * 64}.{grant.split('.', 1)[1]}"))
            with erp_run(ErpRun("", "", None, read_grant=grant)):
                await apply_erp_access(MCPToolCallRequest("risk_report", {}, "erp-api"), handler)
                with self.assertRaises(ToolException):
                    await apply_erp_access(MCPToolCallRequest("inspection_submit", {}, "erp-api"), handler)
        self.assertEqual(handler.call_args.args[0].headers, {
            "X-Firesafety-Mcp": "test-key", "X-Firesafety-Read-Grant": grant,
        })

    def test_background_grant_expires(self) -> None:
        with patch.dict("os.environ", {"FIRESAFETY_MCP_TOKEN": "test-key"}):
            with patch("agent.erp_read_grants.time.time", return_value=10_000):
                grant = issue_read_grant("test-session")
            with patch("agent.erp_read_grants.time.time", return_value=12_000):
                self.assertIsNone(verify_read_grant(grant))


class ChatAccessTests(unittest.TestCase):
    def test_nonstreaming_chat_requires_session(self) -> None:
        response = TestClient(app).post("/chat", json={"message": "查询", "user_id": "admin"})
        self.assertEqual(response.status_code, 401)
