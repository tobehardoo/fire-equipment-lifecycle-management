"""只读台账风险快照与器材明细。"""

from typing import Annotated, Any, Literal

from fastmcp import Context, FastMCP
from pydantic import Field

from mcp_server.http_base import request_erp


def register_compliance_tools(mcp: FastMCP) -> None:
    @mcp.tool(name="risk_report")
    async def risk_report(
        ctx: Context,
        model_id: Annotated[int, Field(gt=0)] | None = None,
        location_id: Annotated[int, Field(gt=0)] | None = None,
        risk_level: Literal["ok", "soon", "over", "aged", "noloc"] | None = None,
        due_window: Literal[7, 15, 30] | None = None,
        current: Annotated[int, Field(ge=1)] = 1,
        size: Annotated[int, Field(ge=1, le=100)] = 10,
    ) -> dict[str, Any]:
        """查询当前风险概况、临期分布、点位统计及器材明细。

        model_id 和 location_id 限定统计范围。risk_level 和 due_window 择一，
        用于明细下钻，汇总仍覆盖整个范围。需要器材编号时翻查 items.records，
        明细总数取 items.total，风险汇总取 riskCounts，统计日期取 asOf。
        """
        scope = {
            "modelId": model_id,
            "locationId": location_id,
            "riskLevel": risk_level,
            "dueWindow": due_window,
        }
        params = {key: value for key, value in scope.items() if value is not None}
        params.update(current=current, size=size)
        http_client = ctx.request_context.lifespan_context["http_client"]
        return await request_erp(http_client, "GET", "/compliance/risk-report", params=params)

    @mcp.tool(name="remediation_overdue_list")
    async def remediation_overdue_list(
        ctx: Context,
        current: Annotated[int, Field(ge=1)] = 1,
        size: Annotated[int, Field(ge=1, le=100)] = 20,
    ) -> dict[str, Any]:
        """查询超期且尚未关闭的巡检整改，返回器材、点位、负责人、应完成日期和分页总数。"""
        client = ctx.request_context.lifespan_context["http_client"]
        return await request_erp(client, "GET", "/remediations/page", params={
            "open": "true", "overdue": "true", "current": current, "size": size,
        })

    @mcp.tool(name="location_coverage")
    async def location_coverage(
        ctx: Context,
        location_id: Annotated[int, Field(gt=0)] | None = None,
    ) -> dict[str, Any]:
        """获取当前点位应配、可用和缺口台数；可选点位 ID。"""
        client = ctx.request_context.lifespan_context["http_client"]
        return await request_erp(client, "GET", "/compliance/coverage",
                                 params={"locationId": location_id} if location_id is not None else {})

    @mcp.tool(name="compliance_trends")
    async def compliance_trends(
        ctx: Context,
        days: Annotated[int, Field(ge=1, le=90)] = 30,
        location_id: Annotated[int, Field(gt=0)] | None = None,
    ) -> dict[str, Any]:
        """读取合规历史快照；缺失日期表示没有采集到数据。"""
        params = {"days": days}
        if location_id is not None:
            params["locationId"] = location_id
        client = ctx.request_context.lifespan_context["http_client"]
        return await request_erp(client, "GET", "/compliance/trends", params=params)
