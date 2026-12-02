"""将异步任务的轮询交给会话任务卡片。"""

from collections.abc import Awaitable, Callable

from langchain.agents.middleware import AgentMiddleware, ModelRequest, ModelResponse
from langchain_core.messages import HumanMessage, ToolMessage


_STATUS_TOOLS = frozenset({"check_async_task", "list_async_tasks"})
_ASYNC_TASK_TOOLS = _STATUS_TOOLS | {"start_async_task"}


def _limit_status_tools(request: ModelRequest) -> ModelRequest:
    for message in reversed(request.messages):
        if isinstance(message, HumanMessage):
            break
        if isinstance(message, ToolMessage) and message.name in _ASYNC_TASK_TOOLS:
            return request.override(tools=[
                tool for tool in request.tools if getattr(tool, "name", None) not in _STATUS_TOOLS
            ])
    return request


class AsyncTaskStatusVisibilityMiddleware(AgentMiddleware):
    """每轮提交或查询异步任务一次后隐藏状态查询工具。"""

    name = "async_task_status_visibility"

    def wrap_model_call(
        self,
        request: ModelRequest,
        handler: Callable[[ModelRequest], ModelResponse],
    ) -> ModelResponse:
        return handler(_limit_status_tools(request))

    async def awrap_model_call(
        self,
        request: ModelRequest,
        handler: Callable[[ModelRequest], Awaitable[ModelResponse]],
    ) -> ModelResponse:
        return await handler(_limit_status_tools(request))
