"""Request-local identity and approval grants for ERP tool calls."""

from __future__ import annotations

from collections.abc import Awaitable, Callable, Iterable
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass, field
from http.cookies import CookieError, SimpleCookie
from typing import Any, Iterator

from langchain_mcp_adapters.interceptors import MCPToolCallRequest, MCPToolCallResult
from langchain_core.tools import ToolException

from agent.erp_read_grants import erp_mcp_token, issue_read_grant

APPROVAL_TOOLS = frozenset({
    "equipment_enable", "equipment_transfer", "equipment_pending_scrap", "equipment_scrap",
    "inspection_submit", "purchase_request_create", "purchase_order_convert", "purchase_order_receive",
})
WRITE_TOOLS = APPROVAL_TOOLS


@dataclass
class ErpRun:
    cookie: str
    thread_id: str
    message_id: str | None
    approved_actions: list[tuple[str, dict[str, Any]]] = field(default_factory=list)
    read_grant: str | None = None
    is_admin: bool = False


_current_run: ContextVar[ErpRun | None] = ContextVar("erp_run", default=None)


@contextmanager
def erp_run(run: ErpRun) -> Iterator[None]:
    token = _current_run.set(run)
    try:
        yield
    finally:
        _current_run.reset(token)


def require_admin_run() -> None:
    """仅允许平台管理员在已认证会话中执行技能管理写操作。"""
    run = _current_run.get()
    if run is None or not run.is_admin:
        raise PermissionError("仅平台管理员可以管理技能")


def approved_actions(interrupts: Iterable[Any], resume: dict[str, Any]) -> list[tuple[str, dict[str, Any]]]:
    """Take approvals only from the corresponding persisted action requests."""
    pending = list(interrupts)
    approved = []
    for interrupt in pending:
        value = getattr(interrupt, "value", None)
        if not isinstance(value, dict) or not isinstance(actions := value.get("action_requests"), list):
            continue
        decision = resume.get(interrupt.id)
        if decision is None and len(pending) == 1 and "decisions" in resume:
            decision = resume
        if not isinstance(decision, dict) or not isinstance(decisions := decision.get("decisions"), list):
            continue
        if len(actions) != len(decisions):
            continue
        for action, choice in zip(actions, decisions, strict=True):
            if isinstance(choice, dict) and choice.get("type") == "approve":
                approved.append((action["name"], _canonical_args(action["args"])))
    return approved


def _canonical_args(args: dict[str, Any]) -> dict[str, Any]:
    return {key: value for key, value in args.items() if value is not None}


def make_background_read_grant() -> str | None:
    run = _current_run.get()
    if run is None or not run.cookie:
        return None
    try:
        cookie = SimpleCookie(run.cookie).get("myagent_session")
    except CookieError:
        return None
    return issue_read_grant(cookie.value) if cookie else None


async def apply_erp_access(
    request: MCPToolCallRequest,
    handler: Callable[[MCPToolCallRequest], Awaitable[MCPToolCallResult]],
) -> MCPToolCallResult:
    token = erp_mcp_token()
    if not token:
        raise ToolException("ERP 工具连接尚未配置。")
    headers = {"X-Firesafety-Mcp": token}
    run = _current_run.get()
    if run and run.cookie:
        headers["Cookie"] = run.cookie
    elif run and run.read_grant:
        headers["X-Firesafety-Read-Grant"] = run.read_grant
    if request.name in WRITE_TOOLS:
        if run is None or not run.cookie:
            raise ToolException("登录后才能执行 ERP 写操作。")
        if request.name in APPROVAL_TOOLS:
            approved_action = (request.name, _canonical_args(request.args))
            if approved_action not in run.approved_actions:
                raise ToolException("这项操作尚未获得人工确认。")
            run.approved_actions.remove(approved_action)
            headers["X-Firesafety-Approved"] = "1"
        headers.update({
            "X-Firesafety-Agent-Tool": request.name,
            "X-Firesafety-Thread": run.thread_id,
        })
        if run.message_id:
            headers["X-Firesafety-Message"] = run.message_id
        call_id = getattr(request.runtime, "tool_call_id", None)
        if call_id:
            headers["X-Firesafety-Tool-Call"] = call_id
    return await handler(request.override(headers=headers))
