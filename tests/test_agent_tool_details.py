"""诊断参数的访问权限覆盖实时流和已保存的历史。"""

import json
import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

from fastapi import FastAPI, HTTPException
from httpx import ASGITransport, AsyncClient
from langchain_core.messages import AIMessage, AIMessageChunk, ToolMessage
from langgraph.store.memory import InMemoryStore

from api.agent_loader import AgentLoader
from api.auth import SESSION_COOKIE_NAME
from api.chat import router as chat_router
from api.history import router as history_router


TASK_ID = "0928666b-75db-448b-ac76-1e6a205f634e"
PASSWORD = "split-across-stream-chunks"
RESULT_TOKEN = "example-sensitive-token"


class ToolDetailsTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self) -> None:
        args = {"password": PASSWORD, "description": "查看器材风险"}
        result = json.dumps({"thread_id": TASK_ID, "token": RESULT_TOKEN, "status": "running"})
        async def stream(*_args, **_kwargs):
            serialized = json.dumps(args, ensure_ascii=False)
            split = serialized.index(PASSWORD) + 8
            for call in (
                {"id": "call", "name": "start_async_task", "index": 0, "args": serialized[:split]},
                {"id": None, "name": None, "index": 0, "args": serialized[split:]},
            ):
                yield {"type": "messages", "data": (AIMessageChunk(id="msg", content="", tool_call_chunks=[call]), {})}
            yield {"type": "messages", "data": (ToolMessage(content=result, tool_call_id="call", name="start_async_task"), {})}

        history = [
            AIMessage(content="", tool_calls=[{"id": "query", "name": "query", "args": args}]),
            ToolMessage(content=result, tool_call_id="query", name="query"),
        ]
        loader = AgentLoader()
        loader._initialized = True
        loader._store = InMemoryStore()
        loader.get_thread_state = AsyncMock(return_value=SimpleNamespace(values={"messages": history}, interrupts=[]))
        loader.get_agent_for_user = AsyncMock(return_value=SimpleNamespace(astream=stream))
        loader.bind_async_task = AsyncMock()
        self.loader = loader
        await loader.save_session("inspector", "inspection", "巡检")
        await loader.save_session("admin", "testing", "管理员")
        self.enterContext(patch("api.chat.agent_loader", loader))
        self.enterContext(patch("api.history.agent_loader", loader))
        repository = SimpleNamespace(
            ensure_initialized=lambda: None,
            find_session_user=lambda token: {"user_id": token, "username": token, "business_user_id": token},
            find_business_identity=lambda user_id: {"role": user_id, "platform_admin": user_id == "admin"},
        )
        self.enterContext(patch("api.auth._repository", repository))
        app = FastAPI()
        app.include_router(chat_router)
        app.include_router(history_router)
        self.client = await self.enterAsyncContext(AsyncClient(transport=ASGITransport(app=app), base_url="http://test"))

    async def check_details(self, role: str, thread: str) -> tuple[list[dict], dict]:
        headers = {"Cookie": f"{SESSION_COOKIE_NAME}={role}"}
        live = await self.client.post("/chat/stream", json={"message": "请汇总", "thread_id": thread}, headers=headers)
        live.raise_for_status()
        events = [json.loads(line.removeprefix("data: ")) for line in live.text.splitlines() if line.startswith("data: ")]
        self.assertEqual(events[-1]["type"], "done")
        history = await self.client.get(f"/history/{thread}/messages", headers=headers)
        history.raise_for_status()
        return events, history.json()["messages"][0]

    async def test_inspector_can_track_task_without_receiving_raw_details(self) -> None:
        events, saved = await self.check_details("inspector", "inspection")
        self.assertFalse(any(event["type"] == "tool_args" for event in events))
        result = next(event for event in events if event["type"] == "tool_result")
        self.assertEqual(result["async_task_id"], TASK_ID)
        self.assertFalse(result.get("text"))
        self.assertFalse(saved["args"])
        self.assertFalse(saved["text"])

    async def test_admin_sees_details_without_password_or_bearer_credential(self) -> None:
        events, saved = await self.check_details("admin", "testing")
        args = "".join(event["args"] for event in events if event["type"] == "tool_args")
        result = next(event["text"] for event in events if event["type"] == "tool_result")
        self.assertIn("查看器材风险", args)
        self.assertIn("running", result)
        for value in (args, result, saved["args"], saved["text"]):
            self.assertNotIn(PASSWORD, value)
            self.assertNotIn(RESULT_TOKEN, value)

    async def test_missing_key_explains_how_to_restore_chat(self) -> None:
        self.loader.get_agent_for_user.side_effect = HTTPException(503, detail="请在 Agent 设置中配置 DeepSeek API Key")
        result = await self.client.post("/chat/stream", json={"message": "请汇总", "thread_id": "testing"},
                                        headers={"Cookie": f"{SESSION_COOKIE_NAME}=admin"})
        events = [json.loads(line.removeprefix("data: ")) for line in result.text.splitlines() if line.startswith("data: ")]
        self.assertTrue(any(
            item["type"] == "error" and item.get("status_code") == 503 and "DeepSeek API Key" in item["message"]
            for item in events
        ))
