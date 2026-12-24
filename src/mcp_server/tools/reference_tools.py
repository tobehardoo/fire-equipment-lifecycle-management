"""基础档案工具：型号、点位、供应商。

这三个是"参数来源"——Agent 在调用台账工具前，先用它们把用户口中的
"A区灭火器"翻译成具体的 modelId 与 locationId。
"""

from typing import Optional

from fastmcp import FastMCP, Context

from mcp_server.http_base import request_erp


def register_reference_tools(mcp: FastMCP):
    """注册基础档案分组工具"""

    @mcp.tool(name="model_query")
    async def query_models(
        keyword: Optional[str] = None,
        category: Optional[str] = None,
        current: int = 1,
        size: int = 20,
        ctx: Context = None,
    ) -> dict:
        """查询器材型号及其检验周期配置。

        型号是检验规则的载体：每类器材多久检一次、用多少年必须报废，都配在型号上。
        需要回答"这类器材多久检一次"时先查这里。

        Args:
            keyword: 型号编码或名称，支持模糊匹配
            category: 器材类别（灭火器/消火栓/火灾探测/应急照明/防火门/防烟面罩）
            current: 页码
            size: 每页条数

        Returns:
            {"total": 总数, "records": [型号,...]}
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"current": current, "size": size}
        if keyword:
            params["keyword"] = keyword
        if category:
            params["category"] = category

        data = await request_erp(http_client, "GET", "/equipment-models/page", params=params) or {}
        return {"total": data.get("total", 0), "records": data.get("records", [])}

    @mcp.tool(name="location_query")
    async def query_locations(
        keyword: Optional[str] = None,
        building: Optional[str] = None,
        ctx: Context = None,
    ) -> list:
        """查询点位列表，用于把"A区""3楼走廊"这类说法对应到具体点位ID。

        Args:
            keyword: 点位编码或名称，支持模糊匹配
            building: 楼栋筛选
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        if not keyword and not building:
            return await request_erp(http_client, "GET", "/locations/list") or []
        params = {}
        if keyword:
            params["keyword"] = keyword
        if building:
            params["building"] = building
        data = await request_erp(http_client, "GET", "/locations/page", params=params) or {}
        return data.get("records", [])

    @mcp.tool(name="supplier_query")
    async def query_suppliers(
        keyword: Optional[str] = None,
        current: int = 1,
        size: int = 20,
        ctx: Context = None,
    ) -> dict:
        """查询供应商，用于采购转单时确定 supplier_id。

        Args:
            keyword: 供应商名称，支持模糊匹配
            current: 页码
            size: 每页条数
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"current": current, "size": size}
        if keyword:
            params["name"] = keyword
        data = await request_erp(http_client, "GET", "/suppliers/page", params=params) or {}
        return {"total": data.get("total", 0), "records": data.get("records", [])}

    @mcp.tool(name="spatial_tree")
    async def query_spatial_tree(ctx: Context = None) -> dict:
        """查询片区(site_region) → 楼栋(site_building) → 楼层 → 点位(placement_location) 三级空间树。"""
        http_client = ctx.request_context.lifespan_context.get("http_client")
        regions = await request_erp(http_client, "GET", "/spatial/tree") or []
        return {"regions": regions}
