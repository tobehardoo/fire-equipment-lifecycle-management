"""主会话的异步任务交给任务卡片更新，模型无需反复轮询。"""

from __future__ import annotations

import unittest
from collections.abc import Sequence
from typing import Any

from langchain.agents import create_agent
from langchain_core.language_models.fake_chat_models import FakeMessagesListChatModel
from langchain_core.messages import AIMessage, HumanMessage
from langchain_core.tools import BaseTool, tool
from langgraph.checkpoint.memory import InMemorySaver
from pydantic import Field

from agent.middlewares.async_task_status_visibility import AsyncTaskStatusVisibilityMiddleware


class RecordingModel(FakeMessagesListChatModel):
    tool_lists: list[set[str]] = Field(default_factory=list)

    def bind_tools(self, tools: Sequence[BaseTool], **kwargs: Any) -> RecordingModel:
        self.tool_lists.append({available.name for available in tools})
        return self


class AsyncTaskStatusVisibilityTests(unittest.IsolatedAsyncioTestCase):
    async def test_only_first_status_query_available_each_turn_and_never_after_launch(self) -> None:
        @tool
        def start_async_task() -> str:
            """开始一次异步合规巡检。"""
            return "已提交，任务卡片将更新。"

        @tool
        def list_async_tasks() -> str:
            """查看用户的任务状态。"""
            return "图表生成中。"

        @tool
        def check_async_task() -> str:
            """查看单个任务状态。"""
            return "图表生成中。"

        model = RecordingModel(responses=[
            AIMessage(content="", tool_calls=[{"name": "start_async_task", "args": {}, "id": "start"}]),
            AIMessage(content="请查看任务卡片。"),
            AIMessage(content="", tool_calls=[{"name": "list_async_tasks", "args": {}, "id": "check"}]),
            AIMessage(content="仍在生成。"),
        ])
        graph = create_agent(
            model,
            tools=[start_async_task, list_async_tasks, check_async_task],
            middleware=[AsyncTaskStatusVisibilityMiddleware()],
            checkpointer=InMemorySaver(),
        )
        config = {"configurable": {"thread_id": "test"}}
        await graph.ainvoke({"messages": [HumanMessage(content="生成图表")]}, config)
        await graph.ainvoke({"messages": [HumanMessage(content="查看任务进度")]}, config)

        all_tools = {"start_async_task", "list_async_tasks", "check_async_task"}
        self.assertEqual(model.tool_lists, [all_tools, {"start_async_task"}, all_tools, {"start_async_task"}])
