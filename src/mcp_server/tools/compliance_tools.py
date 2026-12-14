"""只读器材合规与消防设施运营查询。"""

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
        region_id: Annotated[int, Field(gt=0)] | None = None,
        building: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
        floor: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
        risk_level: Literal["ok", "soon", "over", "aged", "noloc"] | None = None,
        due_window: Literal[7, 15, 30] | None = None,
        current: Annotated[int, Field(ge=1)] = 1,
        size: Annotated[int, Field(ge=1, le=100)] = 10,
    ) -> dict[str, Any]:
        """查询当前风险概况、临期分布、点位统计及器材明细。

        model_id、location_id、region_id、building、floor 限定统计范围。risk_level 和 due_window 择一，
        用于明细下钻，汇总仍覆盖整个范围。需要器材编号时翻查 items.records，
        明细总数取 items.total，风险汇总取 riskCounts，统计日期取 asOf。
        locations[].overdueCount 是各点位的超期器材数，attentionCount 是所有非正常器材数。
        """
        scope = {
            "modelId": model_id,
            "locationId": location_id,
            "regionId": region_id,
            "building": building,
            "floor": floor,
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
        region_id: Annotated[int, Field(gt=0)] | None = None,
        building: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
        floor: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
        current: Annotated[int, Field(ge=1)] = 1,
        size: Annotated[int, Field(ge=1, le=100)] = 20,
    ) -> dict[str, Any]:
        """查询超期且尚未关闭的巡检整改，返回器材、点位、负责人、应完成日期和分页总数。"""
        params: dict[str, Any] = {"open": "true", "overdue": "true", "current": current, "size": size}
        if region_id is not None:
            params["regionId"] = region_id
        if building is not None:
            params["building"] = building
        if floor is not None:
            params["floor"] = floor
        client = ctx.request_context.lifespan_context["http_client"]
        return await request_erp(client, "GET", "/remediations/page", params=params)

    @mcp.tool(name="location_coverage")
    async def location_coverage(
        ctx: Context,
        location_id: Annotated[int, Field(gt=0)] | None = None,
        region_id: Annotated[int, Field(gt=0)] | None = None,
        building: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
        floor: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
    ) -> dict[str, Any]:
        """获取当前点位应配、可用和缺口台数；支持按点位/片区/楼栋/楼层筛选。"""
        filters = {"locationId": location_id, "regionId": region_id, "building": building, "floor": floor}
        params = {key: value for key, value in filters.items() if value is not None}
        client = ctx.request_context.lifespan_context["http_client"]
        return await request_erp(client, "GET", "/compliance/coverage", params=params)

    @mcp.tool(name="compliance_trends")
    async def compliance_trends(
        ctx: Context,
        days: Annotated[int, Field(ge=1, le=90)] = 30,
        location_id: Annotated[int, Field(gt=0)] | None = None,
        region_id: Annotated[int, Field(gt=0)] | None = None,
        building: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
        floor: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
    ) -> dict[str, Any]:
        """读取合规历史快照；缺失日期表示没有采集到数据。"""
        filters = {
            "days": days, "locationId": location_id, "regionId": region_id,
            "building": building, "floor": floor,
        }
        params = {key: value for key, value in filters.items() if value is not None}
        client = ctx.request_context.lifespan_context["http_client"]
        return await request_erp(client, "GET", "/compliance/trends", params=params)

    @mcp.tool(name="facility_outage_board")
    async def facility_outage_board(
        ctx: Context,
        region_id: Annotated[int, Field(gt=0)] | None = None,
        building: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
        floor: Annotated[str, Field(min_length=1, max_length=50)] | None = None,
        area_id: Annotated[int, Field(gt=0)] | None = None,
    ) -> dict[str, Any]:
        """查询设施现场状态、区域尚未解除的影响来源、处置负责人和各记录的审批进度。"""
        filters = {"regionId": region_id, "building": building, "floor": floor, "areaId": area_id}
        client = ctx.request_context.lifespan_context["http_client"]
        areas = await request_erp(client, "GET", "/facility-cases/board",
                                  params={key: value for key, value in filters.items() if value is not None})
        return {"areas": areas}

    @mcp.tool(name="facility_outage_detail")
    async def facility_outage_detail(
        ctx: Context,
        case_id: Annotated[int, Field(gt=0)],
    ) -> dict[str, Any]:
        """按设施停用事项 ID 查询实际影响、方案版本和复验证据。

        FAULT 的实际影响依据 summary.actualStartedAt 和 impacts，方案 executedAt 为空是正常的。
        PLANNED 的版本 executedAt 记录实际执行，批准本身不改变现场状态。
        """
        client = ctx.request_context.lifespan_context["http_client"]
        return await request_erp(client, "GET", f"/facility-cases/{case_id}")
