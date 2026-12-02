"""会话标题在 HTTP 入口的归属、校验和持久化。"""

import unittest
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch

from fastapi import FastAPI
from httpx import ASGITransport, AsyncClient
from langgraph.store.memory import InMemoryStore

from api.agent_loader import AgentLoader
from api.history import router


class AgentSessionManagementTests(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self) -> None:
        self.loader = AgentLoader()
        self.loader._initialized = True
        self.loader._store = InMemoryStore()
        self.loader._history_reader = SimpleNamespace(get_messages=AsyncMock(return_value=[]))
        self.enterContext(patch("api.history.agent_loader", self.loader))
        self.enterContext(patch("api.auth.require_http_user", AsyncMock(return_value={"user_id": "owner"})))
        app = FastAPI()
        app.include_router(router)
        self.client = await self.enterAsyncContext(AsyncClient(transport=ASGITransport(app=app), base_url="http://test"))

    async def test_owner_can_rename_and_auto_title_keeps_manual_new_chat_title(self) -> None:
        created = (await self.client.post("/history")).json()
        thread_id = created["thread_id"]
        response = await self.client.patch(f"/history/{thread_id}", json={"title": " 新对话 "})
        self.assertEqual(response.status_code, 200)
        self.assertEqual(response.json()["title"], "新对话")
        await self.loader.save_session("owner", thread_id, "自动生成的标题")
        sessions = (await self.client.get("/history")).json()["sessions"]
        self.assertEqual(sessions[0]["title"], "新对话")

    async def test_forged_owner_and_blank_title_are_rejected(self) -> None:
        await self.loader.save_session("another-owner", "private", "原名")
        response = await self.client.patch("/history/private?user_id=another-owner", json={"title": "冒名修改"})
        self.assertEqual(response.status_code, 404)
        self.assertEqual((await self.loader.get_session("another-owner", "private"))["title"], "原名")

        created = (await self.client.post("/history")).json()
        response = await self.client.patch(f"/history/{created['thread_id']}", json={"title": " "})
        self.assertEqual(response.status_code, 422)

    async def test_sidebar_can_read_titles_without_loading_message_history(self) -> None:
        await self.loader.save_session("owner", "first", "第一条")
        await self.loader.save_session("owner", "second", "第二条")

        response = await self.client.get("/history?include_message_counts=false")

        self.assertEqual(response.status_code, 200)
        self.assertEqual({item["title"] for item in response.json()["sessions"]}, {"第一条", "第二条"})
        self.loader._history_reader.get_messages.assert_not_awaited()
