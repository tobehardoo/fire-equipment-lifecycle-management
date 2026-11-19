"""待办工具：到期清单、超期清单、待办总量。

待办是系统"主动"的体现：定时巡检把到期与超期写成待办，
人打开系统时它已经在那里。这里只读，处理待办由人决定。
"""

from datetime import date
from typing import Optional

from fastmcp import FastMCP, Context

from mcp_server.http_base import request_erp


def _today_iso() -> str:
    return date.today().isoformat()


def register_todo_tools(mcp: FastMCP):
    """注册待办分组工具"""

    @mcp.tool(name="todo_due_list")
    async def list_due_todos(
        todo_type: Optional[str] = None,
        size: int = 30,
        ctx: Context = None,
    ) -> dict:
        """查询待处理的待办，按优先级与到期日排序。

        Args:
            todo_type: INSPECTION 检验、MAINTENANCE 维保、SCRAP 报废；不传表示全部
            size: 最多返回多少条
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"status": 0, "size": size}
        if todo_type:
            params["todoType"] = todo_type

        data = await request_erp(http_client, "GET", "/todos/page", params=params) or {}
        return {"total": data.get("total", 0), "records": data.get("records", [])}

    @mcp.tool(name="todo_overdue_list")
    async def list_overdue_todos(
        size: int = 50,
        ctx: Context = None,
    ) -> dict:
        """查询已经超期的待办——应做而未做，属于合规事件。

        超期条目必须优先处理，汇报时也要单独说明，不能和"还有几天到期"混在一起。

        Args:
            size: 最多返回多少条
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        data = await request_erp(
            http_client, "GET", "/todos/page", params={"status": 0, "size": size}
        ) or {}

        today = _today_iso()
        records = [
            item for item in (data.get("records") or [])
            if (item.get("dueDate") or "") and item["dueDate"] < today
        ]
        return {"total": len(records), "today": today, "records": records}

    @mcp.tool(name="todo_count")
    async def count_pending_todos(ctx: Context) -> dict:
        """查询待处理待办总数，用于快速回答"现在有多少事要做"。"""
        http_client = ctx.request_context.lifespan_context.get("http_client")
        return await request_erp(http_client, "GET", "/todos/count") or {}
