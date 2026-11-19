"""巡检工具：提交巡检、查询巡检历史。

巡检是闭环的收口动作——提交一条记录会同时推进器材的检验日期并关闭对应待办，
因此它不是"填个表"，而是让台账与实际重新对齐。
"""

from typing import Optional

from fastmcp import FastMCP, Context

from mcp_server.http_base import request_erp


def register_inspection_tools(mcp: FastMCP):
    """注册巡检分组工具"""

    @mcp.tool(name="inspection_submit")
    async def submit_inspection(
        equipment_id: int,
        result: int,
        anomaly_desc: Optional[str] = None,
        inspector_id: Optional[int] = None,
        ctx: Context = None,
    ) -> dict:
        """提交一条巡检结果。

        结果正常：器材的下次检验日期按型号周期顺延，对应的检验待办自动关闭。
        结果异常：器材转入"待报废"，同样关闭待办，并留下两条履历（巡检 + 待报废）。

        只有"在用"器材可以巡检。判定异常时必须说明问题，否则无法追溯。

        Args:
            equipment_id: 器材ID
            result: 1 表示正常，2 表示异常
            anomaly_desc: 异常描述，result=2 时必填，例如"压力表指针落入红区"
            inspector_id: 巡检人ID
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        payload = {"itemId": equipment_id, "result": result, "source": "AGENT_DRAFT"}
        if anomaly_desc:
            payload["anomalyDesc"] = anomaly_desc
        if inspector_id is not None:
            payload["inspectorId"] = inspector_id

        return await request_erp(http_client, "POST", "/inspections/create", json=payload) or {}

    @mcp.tool(name="inspection_history")
    async def query_inspection_history(
        equipment_id: Optional[int] = None,
        result: Optional[int] = None,
        current: int = 1,
        size: int = 20,
        ctx: Context = None,
    ) -> dict:
        """查询巡检历史。

        Args:
            equipment_id: 限定某台器材；不传表示查全部
            result: 1 只看正常，2 只看异常
            current: 页码
            size: 每页条数
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"current": current, "size": size}
        if equipment_id is not None:
            params["itemId"] = equipment_id
        if result is not None:
            params["result"] = result

        data = await request_erp(http_client, "GET", "/inspections/page", params=params) or {}
        return {"total": data.get("total", 0), "records": data.get("records", [])}
