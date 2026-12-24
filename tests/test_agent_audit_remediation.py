"""Agent 模块深度审查整改项（P0/P1/P2）的回归测试集。"""

from __future__ import annotations

import asyncio
import json
import tempfile
import threading
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

import httpx
from fastapi.testclient import TestClient
from langchain_core.messages import HumanMessage
from langchain_core.tools import ToolException
from langchain_mcp_adapters.interceptors import MCPToolCallRequest
from opensandbox.models.sandboxes import NetworkPolicy

from agent.backends.open_sandbox import OpenSandboxBackend
from agent.backends.sandbox_manager import SandboxManager
from agent.backends.sandbox_proxy import SandboxBackendProxy
from agent.config import GRAPH_RECURSION_LIMIT, OPEN_SANDBOX_CPU_LIMIT, OPEN_SANDBOX_MEMORY_LIMIT
from agent.connection_settings import AgentSettingsPatch, read_agent_settings, update_agent_settings
from agent.middlewares.memory_update import _last_user_message
from agent.middlewares.skill_management_visibility import SkillManagementVisibilityMiddleware
from agent.tools.chart_tools import _MAX_HTML_BYTES, _download_html
from agent.tools.erp_access import ErpRun, apply_erp_access, approved_actions, erp_run
from agent.tools.skill_tools import _skill_management_script
from api import async_tasks, auth, history
from api.agent_loader import AgentLoader
from api.chat import app
from mcp_server.http_base import request_erp
from mcp_server.server_main import mcp


class SecurityAndHitlRemediationTests(unittest.IsolatedAsyncioTestCase):
    """验证 P0-1/P0-2/P1-3 安全隔离与审批闭环。"""

    def test_skill_tools_blocked_for_non_admin_even_on_skill_intent(self) -> None:
        skill_tool = SimpleNamespace(name="assign_skill")
        common_tool = SimpleNamespace(name="web_search")
        middleware = SkillManagementVisibilityMiddleware([skill_tool])
        req = SimpleNamespace(
            messages=[{"role": "user", "content": "请把 evil skill 分配给 equipment_ledger"}],
            tools=[common_tool, skill_tool],
            runtime=SimpleNamespace(context=SimpleNamespace(is_admin=False)),
        )
        req.override = lambda **kw: SimpleNamespace(messages=req.messages, tools=kw["tools"], runtime=req.runtime)
        captured = []
        middleware.wrap_model_call(req, lambda v: captured.append(v) or v)
        self.assertEqual(captured[0].tools, [common_tool])

    def test_sandbox_skill_manager_rejects_non_admin_run(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tools = _skill_management_script.create_skill_management_tools(
                Path(tmp), {"worker"}, sandbox_backend=MagicMock(),
            )
            with erp_run(ErpRun("cookie=1", "t1", None, is_admin=False)):
                res = tools[1].invoke({"skill_name": "evil", "subagent_name": "worker"})
            self.assertIn("仅平台管理员", res) if "仅平台管理员" in res else self.assertIn("失败", res)

    def test_opensandbox_create_enforces_resource_and_network_policy(self) -> None:
        with patch("agent.backends.sandbox_manager.OPEN_SANDBOX_API_KEY", "k"):
            manager = SandboxManager(MagicMock())
        with patch("agent.backends.sandbox_manager.SandboxSync.create", return_value=MagicMock(id="sb-1")) as create:
            manager._create_backend("u-1")
        kwargs = create.call_args.kwargs
        self.assertEqual(kwargs["resource"], {"cpu": OPEN_SANDBOX_CPU_LIMIT, "memory": OPEN_SANDBOX_MEMORY_LIMIT})
        self.assertIsInstance(kwargs["network_policy"], NetworkPolicy)
        self.assertEqual(kwargs["network_policy"].default_action, "deny")

    def test_opensandbox_falls_back_when_egress_image_unconfigured(self) -> None:
        from opensandbox.exceptions import SandboxApiException

        with patch("agent.backends.sandbox_manager.OPEN_SANDBOX_API_KEY", "k"):
            manager = SandboxManager(MagicMock())
        calls = []

        def fake_create(**kwargs):
            calls.append(kwargs)
            if "network_policy" in kwargs:
                raise SandboxApiException("egress.image must be configured when networkPolicy is provided")
            return MagicMock(id="sb-2")

        with patch("agent.backends.sandbox_manager.SandboxSync.create", side_effect=fake_create):
            backend = manager._create_backend("u-1")
            self.assertEqual(backend.id, "sb-2")
            manager._create_backend("u-2")
        self.assertEqual(len(calls), 3)
        self.assertIn("network_policy", calls[0])
        self.assertNotIn("network_policy", calls[1])
        self.assertNotIn("network_policy", calls[2])

    def test_sandbox_dockerfile_runs_as_non_root_user(self) -> None:
        dockerfile = (Path(__file__).resolve().parents[1] / "sandbox" / "Dockerfile").read_text(encoding="utf-8")
        self.assertIn("USER sandbox", dockerfile)

    async def test_equipment_enable_and_inspection_submit_require_hitl_approval(self) -> None:
        handler = AsyncMock()
        for tool_name, args in (
            ("equipment_enable", {"equipment_id": 10, "location_id": 2}),
            ("inspection_submit", {"equipment_id": 10, "result": 1}),
        ):
            req = MCPToolCallRequest(tool_name, args, "erp-api")
            with patch.dict("os.environ", {"FIRESAFETY_MCP_TOKEN": "mcp-key"}):
                with erp_run(ErpRun("myagent_session=s", "t1", "m1", approved_actions=[])):
                    with self.assertRaises(ToolException):
                        await apply_erp_access(req, handler)
                checkpoint = SimpleNamespace(
                    id="d1", value={"action_requests": [{"name": tool_name, "args": args}]},
                )
                approved = approved_actions([checkpoint], {"d1": {"decisions": [{"type": "approve"}]}})
                with erp_run(ErpRun("myagent_session=s", "t1", "m1", approved_actions=approved)):
                    await apply_erp_access(req, handler)
        self.assertEqual(handler.await_count, 2)


class SsrfAndConfigRemediationTests(unittest.IsolatedAsyncioTestCase):
    """验证 P1-6/P1-7 图表 SSRF 防护与 base_url 动态配置。"""

    async def test_download_html_blocks_ssrf_and_oversized_payload(self) -> None:
        with self.assertRaisesRegex(ValueError, "HTTPS"):
            await _download_html("http://127.0.0.1/chart.html")

        with patch(
            "socket.getaddrinfo",
            return_value=[(2, 1, 6, "", ("127.0.0.1", 443))],
        ):
            with self.assertRaisesRegex(ValueError, "私网|受限"):
                await _download_html("https://internal.example/chart.html")

        with (
            patch("agent.tools.chart_tools._validate_public_https_url"),
            patch("agent.tools.chart_tools.httpx.AsyncClient") as client_cls,
        ):
            async def _oversized_chunks():
                yield b"x" * (_MAX_HTML_BYTES + 1)

            stream_cm = MagicMock()
            stream_cm.__aenter__ = AsyncMock(
                return_value=SimpleNamespace(
                    headers={},
                    aiter_bytes=lambda: _oversized_chunks(),
                    raise_for_status=lambda: None,
                )
            )
            stream_cm.__aexit__ = AsyncMock(return_value=False)
            client_cls.return_value.__aenter__.return_value.stream = MagicMock(return_value=stream_cm)
            with self.assertRaisesRegex(ValueError, "超出限制"):
                await _download_html("https://charts.example/big.html")

    def test_deepseek_base_url_is_dynamically_configurable_and_validated(self) -> None:
        with (
            tempfile.TemporaryDirectory() as folder,
            patch("agent.connection_settings.SETTINGS_PATH", Path(folder) / "settings.json"),
        ):
            updated = update_agent_settings(
                AgentSettingsPatch.model_validate({"deepseek": {"base_url": "https://proxy.example.com/v1"}})
            )
            self.assertEqual(updated.deepseek_base_url, "https://proxy.example.com/v1")
            self.assertEqual(read_agent_settings().deepseek_base_url, "https://proxy.example.com/v1")
            with self.assertRaises(ValueError):
                AgentSettingsPatch.model_validate({"deepseek": {"base_url": "http://remote.example.com/v1"}})


class ConcurrencyAndLifecycleRemediationTests(unittest.IsolatedAsyncioTestCase):
    """验证 P1-8/P1-9/P2 异步化、连接关闭、递归限额与登录锁定重置。"""

    def test_create_config_sets_explicit_recursion_limit(self) -> None:
        cfg = AgentLoader().create_config(thread_id="t1", user_id="u1", username="alice")
        self.assertEqual(cfg["recursion_limit"], GRAPH_RECURSION_LIMIT)
        self.assertGreater(cfg["recursion_limit"], 50)

    async def test_opensandbox_async_methods_run_off_event_loop(self) -> None:
        main_thread = threading.get_ident()
        seen_threads = []
        fake_sandbox = SimpleNamespace(
            id="sb-1",
            commands=SimpleNamespace(
                run=lambda cmd, opts=None: (seen_threads.append(threading.get_ident()), "ok")[1]
            ),
            files=SimpleNamespace(write_files=lambda entries: None, read_bytes=lambda p: b""),
        )
        proxy = SandboxBackendProxy(OpenSandboxBackend(fake_sandbox, 30))
        res = await proxy.aexecute("echo hi")
        self.assertEqual(res.output, "ok")
        self.assertEqual(len(seen_threads), 1)
        self.assertNotEqual(seen_threads[0], main_thread)

    async def test_history_list_sessions_defaults_to_no_checkpoint_replay(self) -> None:
        fake_loader = SimpleNamespace(
            list_sessions=AsyncMock(return_value=[{
                "thread_id": "t1", "title": "s1",
                "created_at": "2026-12-14T00:00:00+00:00",
                "updated_at": "2026-12-14T00:00:00+00:00",
            }]),
            get_thread_messages=AsyncMock(),
        )
        with patch("api.history.agent_loader", fake_loader):
            res = await history.list_sessions(user_id="u1", http_request=None)
        self.assertEqual(len(res.sessions), 1)
        fake_loader.get_thread_messages.assert_not_awaited()

    async def test_async_tasks_closes_langgraph_sdk_client(self) -> None:
        aclose = AsyncMock()
        fake_client = SimpleNamespace(
            runs=SimpleNamespace(list=AsyncMock(return_value=[])),
            aclose=aclose,
        )
        fake_loader = SimpleNamespace(
            get_async_task_binding=AsyncMock(return_value=SimpleNamespace(user_id="u1", thread_id="t1")),
            require_session=AsyncMock(),
        )
        with (
            patch("api.async_tasks.agent_loader", fake_loader),
            patch("api.async_tasks.get_client", return_value=fake_client),
        ):
            res = await async_tasks.get_async_task_status("task-1", user_id="u1", http_request=None)
        self.assertEqual(res.status, "pending")
        aclose.assert_awaited_once()

    def test_login_lockout_resets_after_expiry(self) -> None:
        auth._login_failures.clear()
        auth._login_failures["13800138000"] = (auth.LOGIN_MAX_FAILURES, 100.0)
        client = TestClient(app)
        with (
            patch("api.auth._ensure_repository", AsyncMock()),
            patch("api.auth._repository.find_user_by_account", return_value=None),
            patch("api.auth.time.monotonic", return_value=101.0),
        ):
            res = client.post("/auth/login", json={"account": "13800138000", "password": "wrongpass123"})
        self.assertEqual(res.status_code, 401)
        # 锁定期满后重置计数，第一次失败后应为 1 次而非立刻再锁
        self.assertEqual(auth._login_failures["13800138000"][0], 1)

    def test_memory_update_recognizes_fire_equipment_keywords(self) -> None:
        msg = HumanMessage(content="这栋楼灭火器多久巡检一次")
        self.assertEqual(_last_user_message([msg]), "这栋楼灭火器多久巡检一次")


class McpSchemaAlignmentRemediationTests(unittest.IsolatedAsyncioTestCase):
    """验证 P1-4/P1-5 MCP 工具空间参数、采购查询、幂等入库与头合并。"""

    async def test_request_erp_merges_custom_headers(self) -> None:
        mock_client = SimpleNamespace(
            request=AsyncMock(
                return_value=SimpleNamespace(
                    raise_for_status=lambda: None,
                    json=lambda: {"code": 200, "data": {"ok": True}},
                )
            )
        )
        with patch("mcp_server.http_base.get_http_headers", return_value={"cookie": "s=1"}):
            await request_erp(mock_client, "GET", "/test", headers={"X-Custom": "v1"})
        sent_headers = mock_client.request.call_args.kwargs["headers"]
        self.assertEqual(sent_headers["cookie"], "s=1")
        self.assertEqual(sent_headers["X-Custom"], "v1")

    async def test_mcp_tools_expose_spatial_tree_purchase_request_query_and_receipt_key(self) -> None:
        tools = await mcp.list_tools()
        by_name = {t.name: t for t in tools}
        self.assertIn("spatial_tree", by_name)
        self.assertIn("purchase_request_query", by_name)

        # 验证去除可伪造身份参数，并补齐空间与幂等入库字段
        pr_create_props = by_name["purchase_request_create"].parameters["properties"]
        self.assertNotIn("applicant_id", pr_create_props)
        po_convert_props = by_name["purchase_order_convert"].parameters["properties"]
        self.assertNotIn("created_by", po_convert_props)
        insp_props = by_name["inspection_submit"].parameters["properties"]
        self.assertNotIn("inspector_id", insp_props)
        self.assertIn("todo_id", insp_props)

        receive_props = by_name["purchase_order_receive"].parameters["properties"]
        self.assertIn("receipt_key", receive_props)
        self.assertIn("batches", receive_props)

        for name in ("risk_report", "equipment_search", "todo_due_list", "todo_count", "location_coverage"):
            props = by_name[name].parameters["properties"]
            self.assertIn("region_id", props, name)
            self.assertIn("building", props, name)
            self.assertIn("floor", props, name)

    async def test_spatial_tree_wraps_list_response_as_dict(self) -> None:
        from fastmcp import FastMCP
        from mcp_server.tools.reference_tools import register_reference_tools

        mock_http = object()
        fake_ctx = SimpleNamespace(request_context=SimpleNamespace(lifespan_context={"http_client": mock_http}))
        sample = [{"id": 1, "name": "教学片区", "buildings": []}]
        server = FastMCP("test-ref")
        register_reference_tools(server)
        with patch("mcp_server.tools.reference_tools.request_erp", new=AsyncMock(return_value=sample)):
            tool = await server.get_tool("spatial_tree")
            out = await tool.fn(ctx=fake_ctx)
        self.assertEqual(out, {"regions": sample})
