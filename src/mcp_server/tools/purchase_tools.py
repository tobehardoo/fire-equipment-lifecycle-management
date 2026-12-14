"""采购链路工具：申请 → 转单 → 收货。

链路是单向的，每一步都只接受确定的前置状态。收货是最重的一步：
它把金额变成资产，一次点击会生成 N 台器材，因此必须人工确认。
"""

from typing import Optional, TypedDict

from fastmcp import FastMCP, Context
from fastmcp.server.dependencies import get_http_headers

from mcp_server.http_base import request_erp


class ReceiptLine(TypedDict):
    lineId: int
    producedAt: str


class ReceiptBatch(TypedDict, total=False):
    lineId: int
    producedAt: str
    acceptedQuantity: int
    rejectedQuantity: int
    rejectionReason: str


def register_purchase_tools(mcp: FastMCP):
    """注册采购链路分组工具"""

    @mcp.tool(name="purchase_request_query")
    async def query_purchase_requests(
        status: Optional[int] = None,
        current: int = 1,
        size: int = 10,
        ctx: Context = None,
    ) -> dict:
        """查询采购申请列表及审批状态。

        Args:
            status: 10 待审批、20 已批准、30 已驳回、40 已转单、50 已撤回；不传表示全部
            current: 页码
            size: 每页条数
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"current": current, "size": size}
        if status is not None:
            params["status"] = status

        data = await request_erp(http_client, "GET", "/purchase-requests/page", params=params) or {}
        return {"total": data.get("total", 0), "records": data.get("records", [])}

    @mcp.tool(name="purchase_request_create")
    async def create_purchase_request(
        model_id: int,
        quantity: int,
        reason: int = 1,
        target_location_id: Optional[int] = None,
        remark: Optional[str] = None,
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
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        payload = {"modelId": model_id, "quantity": quantity, "reason": reason}
        if target_location_id is not None:
            payload["targetLocationId"] = target_location_id
        if remark:
            payload["remark"] = remark

        return await request_erp(http_client, "POST", "/purchase-requests/create", json=payload) or {}

    @mcp.tool(name="purchase_order_convert")
    async def convert_to_order(
        request_id: int,
        supplier_id: int,
        ctx: Context = None,
    ) -> dict:
        """把已批准的采购申请转成采购单。

        只有"已批准"的申请可以转单。同一申请重复转单会返回原采购单，不会重复下单。

        Args:
            request_id: 采购申请ID
            supplier_id: 供应商ID
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"supplierId": supplier_id}

        return await request_erp(
            http_client, "POST", f"/purchase-requests/{request_id}/convert", params=params
        ) or {}

    @mcp.tool(name="purchase_order_receive")
    async def receive_order(
        order_id: int,
        lines: Optional[list[ReceiptLine]] = None,
        batches: Optional[list[ReceiptBatch]] = None,
        receipt_key: Optional[str] = None,
        ctx: Context = None,
    ) -> dict:
        """确认收货：把采购单逐台实体化为器材并入库。

        这是唯一的"生成资产"动作——一张采购单 3 台，会生成 3 个独立编号的器材，
        各自带报废期限与履历。执行前必须确认数量与型号无误，并且已经获得人工同意。

        Args:
            order_id: 采购单ID
            lines: 整行入库明细（lineId 和 producedAt YYYY-MM-DD）
            batches: 分批/拒收入库明细（含 lineId、producedAt、acceptedQuantity、rejectedQuantity、rejectionReason）
            receipt_key: 幂等键；未传入时自动从当前工具调用标识派生
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        headers = {k.lower(): v for k, v in get_http_headers().items()}
        resolved_key = (
            receipt_key
            or headers.get("x-firesafety-tool-call")
            or (f"agent-{order_id}-{headers['x-firesafety-thread']}" if "x-firesafety-thread" in headers else None)
        )
        payload: dict = {}
        if resolved_key:
            payload["receiptKey"] = resolved_key
        if batches:
            payload["batches"] = batches
        elif lines:
            payload["lines"] = lines
        return await request_erp(
            http_client, "POST", f"/purchase-orders/{order_id}/receive", json=payload
        ) or {}

    @mcp.tool(name="purchase_order_query")
    async def query_orders(
        status: Optional[int] = None,
        region_id: Optional[int] = None,
        building: Optional[str] = None,
        floor: Optional[str] = None,
        current: int = 1,
        size: int = 10,
        ctx: Context = None,
    ) -> dict:
        """查询采购单，用于确认某张单是否已收货。

        Args:
            status: 30 采购中、40 已入库、50 已取消；不传表示全部
            region_id: 片区ID筛选
            building: 楼栋筛选
            floor: 楼层筛选
            current: 页码
            size: 每页条数
        """
        http_client = ctx.request_context.lifespan_context.get("http_client")
        params = {"current": current, "size": size}
        if status is not None:
            params["status"] = status
        if region_id is not None:
            params["regionId"] = region_id
        if building:
            params["building"] = building
        if floor:
            params["floor"] = floor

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
