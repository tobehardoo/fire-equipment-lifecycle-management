"""验证设置页、跨运行快照和保密边界。"""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

import httpx
from fastapi import FastAPI, HTTPException
from langchain_core.messages import AIMessage
from langgraph.checkpoint.memory import InMemorySaver
from langgraph.store.memory import InMemoryStore

from agent.connection_settings import AgentConnectionSettings, AgentSettingsPatch, read_agent_settings, update_agent_settings
from agent.history_reader import ThreadHistoryReader
from api import agent_settings
from api.agent_loader import AgentLoader


class AgentConnectionSettingsTests(unittest.IsolatedAsyncioTestCase):
    async def test_admin_can_save_and_test_connections_without_returning_credentials(self) -> None:
        app = FastAPI()
        app.include_router(agent_settings.router)
        admin = AsyncMock(return_value=True)
        with (
            tempfile.TemporaryDirectory() as folder,
            patch.dict("os.environ", {"DEEPSEEK_BASE_URL": "https://api.deepseek.com"}),
            patch("agent.connection_settings.SETTINGS_PATH", Path(folder) / "settings.json"),
            patch("api.agent_settings.require_http_user", AsyncMock(return_value={"user_id": "u-admin"})),
            patch("api.agent_settings.is_admin_user", admin),
            patch("api.agent_settings.audit_agent_settings_change", AsyncMock()) as audit,
            patch("api.agent_settings.check_connection", AsyncMock(return_value="连接正常")) as check,
        ):
            async with httpx.AsyncClient(transport=httpx.ASGITransport(app), base_url="http://test") as client:
                patch_result = await client.patch("/agent-settings", json={
                    "deepseek": {"model": "deepseek-chat", "key": "private-model-key"},
                    "search": {"url": "https://mcp.api-inference.modelscope.net/example/mcp", "token": "private-token"},
                    "chart": {"url": "http://127.0.0.1:1122/mcp"},
                })
                self.assertEqual(patch_result.status_code, 200)
                status = (await client.get("/agent-settings")).json()
                self.assertEqual(
                    status["deepseek"],
                    {"model": "deepseek-chat", "base_url": "https://api.deepseek.com", "key_configured": True},
                )
                self.assertTrue(status["search"]["token_configured"])
                self.assertNotIn("private", patch_result.text)
                audit.assert_awaited_once()
                self.assertEqual(audit.call_args.args[1], ["chart", "deepseek", "search"])

                result = await client.post("/agent-settings/test/chart", json={"chart": {"url": "http://localhost:1122/next"}})
                self.assertEqual(result.json(), {"ok": True, "message": "连接正常"})
                self.assertEqual(check.call_args.args[1].chart_url, "http://localhost:1122/next")
                self.assertEqual(read_agent_settings().chart_url, "http://127.0.0.1:1122/mcp")

                invalid = await client.patch("/agent-settings", json={"deepseek": {"key": ["private"]}})
                self.assertEqual(invalid.status_code, 422)
                self.assertNotIn("private", invalid.text)

                admin.return_value = False
                self.assertEqual((await client.get("/agent-settings")).status_code, 403)
                self.assertEqual((await client.patch("/agent-settings", json={})).status_code, 403)
                self.assertEqual((await client.post("/agent-settings/test/deepseek", json={})).status_code, 403)

    async def test_deepseek_probe_checks_the_chat_endpoint_and_rejects_a_false_success(self) -> None:
        settings = AgentConnectionSettings(
            deepseek_model="deepseek-test", deepseek_base_url="https://api.deepseek.com",
            deepseek_key="private-model-key", search_url="", chart_url="", modelscope_token="",
        )
        requests: list[httpx.Request] = []
        responses = iter((
            httpx.Response(200, json={"choices": [{"message": {"role": "assistant", "content": "OK"}}]}),
            httpx.Response(402, text="private-model-key"),
            httpx.Response(200, json={"unexpected": "private-model-key"}),
        ))

        def respond(request: httpx.Request) -> httpx.Response:
            requests.append(request)
            return next(responses)

        client_type = httpx.AsyncClient
        with patch("api.agent_settings.httpx.AsyncClient", side_effect=lambda **options: client_type(
            transport=httpx.MockTransport(respond), **options,
        )):
            self.assertEqual(await agent_settings.check_connection("deepseek", settings), "DeepSeek 模型可用")
            with self.assertRaisesRegex(agent_settings.ConnectionFailure, "余额不足"):
                await agent_settings.check_connection("deepseek", settings)
            with self.assertRaisesRegex(agent_settings.ConnectionFailure, "返回了无效响应"):
                await agent_settings.check_connection("deepseek", settings)
        self.assertEqual(requests[0].url.path, "/chat/completions")
        self.assertEqual(requests[0].headers["authorization"], "Bearer private-model-key")
        self.assertIn(b"deepseek-test", requests[0].content)

    async def test_workers_read_new_snapshot_without_mutating_inflight_settings(self) -> None:
        with (
            tempfile.TemporaryDirectory() as folder,
            patch.dict("os.environ", {"DEEPSEEK_BASE_URL": "https://api.deepseek.com"}),
            patch("agent.connection_settings.SETTINGS_PATH", Path(folder) / "settings.json"),
            patch.dict("os.environ", {"DEEPSEEK_API_KEY": "fallback"}),
        ):
            first = read_agent_settings()
            update_agent_settings(AgentSettingsPatch.model_validate({"deepseek": {"key": "next"}}))
            second = read_agent_settings()
            update_agent_settings(AgentSettingsPatch.model_validate({"deepseek": {"model": "deepseek-reasoner", "key": ""}}))
            third = read_agent_settings()
        self.assertEqual(first.deepseek_key, "fallback")
        self.assertEqual(second.deepseek_key, "next")
        self.assertEqual(third.deepseek_key, "next")
        self.assertEqual(third.deepseek_model, "deepseek-reasoner")

    async def test_next_message_rebuilds_the_same_users_model_on_settings_change(self) -> None:
        loader = AgentLoader()
        loader._initialized = True
        loader._store, loader._checkpointer = object(), object()
        loader._agent_factory = AsyncMock(side_effect=lambda *args, **kwargs: kwargs["settings"])
        loader._sandbox_manager = SimpleNamespace(get_backend=AsyncMock(return_value=object()))
        with (
            tempfile.TemporaryDirectory() as folder,
            patch.dict("os.environ", {"DEEPSEEK_BASE_URL": "https://api.deepseek.com"}),
            patch("agent.connection_settings.SETTINGS_PATH", Path(folder) / "settings.json"),
            patch.dict("os.environ", {"DEEPSEEK_API_KEY": "old-key"}),
        ):
            first = await loader.get_agent_for_user("account", "张三", "conversation")
            unchanged = await loader.get_agent_for_user("account", "张三", "conversation")
            update_agent_settings(AgentSettingsPatch.model_validate({"deepseek": {"key": "new-key"}}))
            second = await loader.get_agent_for_user("account", "张三", "conversation")
        self.assertIs(first, unchanged)
        self.assertEqual(first.deepseek_key, "old-key")
        self.assertEqual(second.deepseek_key, "new-key")
        self.assertEqual(loader._agent_factory.await_count, 2)

    async def test_an_unconfigured_model_returns_actionable_error_before_sandbox_access(self) -> None:
        loader = AgentLoader()
        loader._initialized = True
        loader._store, loader._checkpointer = object(), object()
        loader._agent_factory = AsyncMock()
        loader._sandbox_manager = SimpleNamespace(get_backend=AsyncMock(side_effect=OSError("offline")))
        with (
            tempfile.TemporaryDirectory() as folder,
            patch.dict("os.environ", {"DEEPSEEK_BASE_URL": "https://api.deepseek.com"}),
            patch("agent.connection_settings.SETTINGS_PATH", Path(folder) / "settings.json"),
            patch.dict("os.environ", {"DEEPSEEK_API_KEY": ""}),
        ):
            with self.assertRaises(HTTPException) as raised:
                await loader.get_agent_for_user("account", "张三", "conversation")
        self.assertEqual(raised.exception.status_code, 503)
        self.assertIn("DeepSeek API Key", raised.exception.detail)
        loader._sandbox_manager.get_backend.assert_not_awaited()

    async def test_finished_result_can_be_delivered_after_the_api_model_cache_is_lost(self) -> None:
        loader = AgentLoader()
        loader._initialized = True
        loader._store = InMemoryStore()
        loader._checkpointer = InMemorySaver()
        loader._history_reader = ThreadHistoryReader(checkpointer=loader._checkpointer)
        config = loader.create_config("conversation", "account", "张三")
        await loader._history_reader._state_graph.aupdate_state(
            config, {"messages": [AIMessage(content="分析已提交")]}, as_node="model",
        )
        await loader.save_session("account", "conversation", "检查超期器材")
        await loader.bind_async_task("task", user_id="account", username="张三", thread_id="conversation")

        with patch.object(loader, "get_agent_for_user", new=AsyncMock(side_effect=OSError("provider offline"))):
            self.assertTrue(await loader.publish_async_task_result("task", content="一台超期", artifact=None))
            self.assertTrue(await loader.publish_async_task_result("task", content="一台超期", artifact=None))

        final_state = await loader.get_thread_state("conversation")
        self.assertEqual([message.id for message in final_state.values["messages"]][1:], ["async-task-result:task"])
        self.assertFalse(final_state.next)
