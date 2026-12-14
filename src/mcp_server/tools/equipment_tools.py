"""器材台账工具：查询、可用台数、启用、调拨、报废。

所有写操作都对应一个业务动词，而不是"改状态字段"——Agent 能做的动作边界，
与人在页面上能点的按钮保持一致。
"""

from typing import Optional

from fastmcp import FastMCP, Context

from mcp_server.http_base import request_erp

# 生命周期阶段编码，供模型理解 status 参数
STATUS_LEGEND = (
    "阶段编码：10 待入库、20 在库、30 在用、40 维保中、50 待报废、60 已报废。"
    "只有「在用」器材计入可用台数，也只有在用器材需要巡检。"
)


def register_equipment_tools(mcp: FastMCP):
    """注册器材台账分组工具"""

    @mcp.tool(name="equipment_search")
    async def search_equipment(
        keyword: Optional[str] = None,
        model_id: Optional[int] = None,
        location_id: Optional[int] = None,
        region_id: Optional[int] = None,
        building: Optional[str] = None,
        floor: Optional[str] = None,
        status: Optional[int] = None,
        current: int = 1,
        size: int = 10,
        ctx: Context = None,
    ) -> dict:
        """查询器材台账。

        Args:
            keyword: 器材编号或出厂序列号，支持模糊匹配
            model_id: 型号ID，查某型号的全部器材时使用
            location_id: 点位ID，查某个位置上有哪些器材
            region_id: 片区ID筛选
            building: 楼栋筛选
            floor: 楼层筛选
            status: 生命周期阶段编码。10 待入库、20 在库、30 在用、40 维保中、50 待报废、60 已报废
            current: 页码，从 1 开始
            size: 每页条数

        Returns:
            {"total": 总数, "records": [器材,...]}
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"current": current, "size": size}
        if keyword:
            params["keyword"] = keyword
        if model_id is not None:
            params["modelId"] = model_id
        if location_id is not None:
            params["locationId"] = location_id
        if region_id is not None:
            params["regionId"] = region_id
        if building:
            params["building"] = building
        if floor:
            params["floor"] = floor
        if status is not None:
            params["status"] = status

        data = await request_erp(http_client, "GET", "/equipment-items/page", params=params) or {}
        return {"total": data.get("total", 0), "records": data.get("records", [])}

    @mcp.tool(name="equipment_detail")
    async def get_equipment_detail(equipment_id: int, ctx: Context) -> dict:
        """查询单台器材的完整情况：器材信息、所属型号、所在点位、全部履历。

        回答"这台器材经历过什么"必须用这个工具，不要用列表拼凑。

        Args:
            equipment_id: 器材ID
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        return await request_erp(http_client, "GET", f"/equipment-items/get/{equipment_id}") or {}

    @mcp.tool(name="equipment_availability")
    async def query_availability(
        model_id: int,
        location_id: Optional[int] = None,
        ctx: Context = None,
    ) -> dict:
        """统计某型号当前有多少台可用（在用）器材。

        系统没有"库存数量"字段，这个数字是按型号与阶段实时聚合的，
        因此它是可信的当前值，不是缓存。

        Args:
            model_id: 型号ID
            location_id: 限定某个点位；不传表示全部点位
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"modelId": model_id}
        if location_id is not None:
            params["locationId"] = location_id
        return await request_erp(http_client, "GET", "/equipment-items/availability", params=params) or {}

    @mcp.tool(name="equipment_enable")
    async def enable_equipment(equipment_id: int, location_id: int, ctx: Context) -> dict:
        """启用器材：把"在库"器材挂到某个点位上，成为"在用"。

        启用后系统会按型号的检验周期自动推导下次检验日期，器材从此刻起有合规义务。
        只有"在库"器材可以启用。

        Args:
            equipment_id: 器材ID
            location_id: 目标点位ID
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        return await request_erp(
            http_client, "POST", f"/equipment-items/{equipment_id}/enable",
            json={"locationId": location_id},
        ) or {}

    @mcp.tool(name="equipment_transfer")
    async def transfer_equipment(equipment_id: int, location_id: int, ctx: Context) -> dict:
        """调拨器材：把"在用"器材从一个点位换到另一个点位。

        调拨不改变器材编号与履历，只改变归属。只有"在用"器材可以调拨。

        Args:
            equipment_id: 器材ID
            location_id: 目标点位ID
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        return await request_erp(
            http_client, "POST", f"/equipment-items/{equipment_id}/transfer",
            json={"locationId": location_id},
        ) or {}

    @mcp.tool(name="equipment_pending_scrap")
    async def mark_equipment_pending_scrap(
        equipment_id: int, reason: str, ctx: Context
    ) -> dict:
        """把器材标记为"待报废"，进入报废审批流程。

        这一步不可逆地改变器材用途意向，但仍未报废。真正报废需要再走一次人工确认。
        适用于：巡检异常、超出使用年限、损坏无法修复。

        Args:
            equipment_id: 器材ID
            reason: 判定理由，例如"压力表指针落入红区"
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        return await request_erp(
            http_client, "POST", f"/equipment-items/{equipment_id}/pending-scrap",
            json={"reason": reason},
        ) or {}

    @mcp.tool(name="equipment_scrap")
    async def scrap_equipment(equipment_id: int, reason: str, ctx: Context) -> dict:
        """报废器材：终态，不可撤销。

        只有已经是"待报废"的器材可以报废。器材报废后不再归属任何点位，
        也不再产生待办。调用前必须已获得人工确认。

        Args:
            equipment_id: 器材ID
            reason: 报废理由
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        return await request_erp(
            http_client, "POST", f"/equipment-items/{equipment_id}/scrap",
            json={"reason": reason},
        ) or {}
