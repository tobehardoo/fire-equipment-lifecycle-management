"""采购链路工具：申请 → 转单 → 收货。

链路是单向的，每一步都只接受确定的前置状态。收货是最重的一步：
它把金额变成资产，一次点击会生成 N 台器材，因此必须人工确认。
"""

from typing import Optional, TypedDict

from fastmcp import FastMCP, Context

from mcp_server.http_base import request_erp


class ReceiptLine(TypedDict):
    lineId: int
    producedAt: str


def register_purchase_tools(mcp: FastMCP):
    """注册采购链路分组工具"""

    @mcp.tool(name="purchase_request_create")
    async def create_purchase_request(
        model_id: int,
        quantity: int,
        reason: int = 1,
        target_location_id: Optional[int] = None,
        remark: Optional[str] = None,
        applicant_id: Optional[int] = None,
        ctx: Context = None,
    ) -> dict:
        """发起采购申请。

        申请只是意图表达："某型号还缺几台"。它不承诺金额，也不选定供应商，
        批准之后才能转成采购单。

        Args:
            model_id: 型号ID
            quantity: 申请数量
            reason: 事由，1 补库、2 新增点位、3 报废替换
            target_location_id: 目标点位ID，事由为"新增点位"时填写
            remark: 备注
            applicant_id: 申请人ID
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        payload = {"modelId": model_id, "quantity": quantity, "reason": reason}
        if target_location_id is not None:
            payload["targetLocationId"] = target_location_id
        if remark:
            payload["remark"] = remark
        if applicant_id is not None:
            payload["applicantId"] = applicant_id

        return await request_erp(http_client, "POST", "/purchase-requests/create", json=payload) or {}

    @mcp.tool(name="purchase_order_convert")
    async def convert_to_order(
        request_id: int,
        supplier_id: int,
        created_by: Optional[int] = None,
        ctx: Context = None,
    ) -> dict:
        """把已批准的采购申请转成采购单。

        只有"已批准"的申请可以转单。同一申请重复转单会返回原采购单，不会重复下单。

        Args:
            request_id: 采购申请ID
            supplier_id: 供应商ID
            created_by: 创建人ID
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"supplierId": supplier_id}
        if created_by is not None:
            params["createdBy"] = created_by

        return await request_erp(
            http_client, "POST", f"/purchase-requests/{request_id}/convert", params=params
        ) or {}

    @mcp.tool(name="purchase_order_receive")
    async def receive_order(order_id: int, lines: list[ReceiptLine], ctx: Context) -> dict:
        """确认收货：把采购单逐台实体化为器材并入库。

        这是唯一的"生成资产"动作——一张采购单 3 台，会生成 3 个独立编号的器材，
        各自带报废期限与履历。执行前必须确认数量与型号无误，并且已经获得人工同意。

        Args:
            order_id: 采购单ID
            lines: 每条待入库明细的 lineId 和铭牌生产日期 producedAt（YYYY-MM-DD）
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        return await request_erp(
            http_client, "POST", f"/purchase-orders/{order_id}/receive", json={"lines": lines}
        ) or {}

    @mcp.tool(name="purchase_order_query")
    async def query_orders(
        status: Optional[int] = None,
        current: int = 1,
        size: int = 10,
        ctx: Context = None,
    ) -> dict:
        """查询采购单，用于确认某张单是否已收货。

        Args:
            status: 30 采购中、40 已入库；不传表示全部
            current: 页码
            size: 每页条数
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"current": current, "size": size}
        if status is not None:
            params["status"] = status

        data = await request_erp(http_client, "GET", "/purchase-orders/page", params=params) or {}
        return {"total": data.get("total", 0), "records": data.get("records", [])}

    @mcp.tool(name="purchase_order_lines")
    async def query_order_lines(order_id: int, ctx: Context) -> list:
        """查询采购单明细行，含每行数量与已入库数量。

        收货前用它核对"这张单到底要收几台什么型号"。

        Args:
            order_id: 采购单ID
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        return await request_erp(http_client, "GET", f"/purchase-orders/{order_id}/lines") or []
