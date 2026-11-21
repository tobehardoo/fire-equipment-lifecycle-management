"""风险报表 MCP 工具使用同一台账统计接口。"""

from __future__ import annotations

from collections.abc import AsyncIterator
from contextlib import asynccontextmanager
import unittest

from fastmcp import Client, FastMCP
import httpx

from mcp_server.tools.compliance_tools import register_compliance_tools


class RiskReportToolTests(unittest.IsolatedAsyncioTestCase):
    async def test_scope_totals_and_drilldown_are_forwarded_from_erp(self) -> None:
        report = {
            "asOf": "2026-11-21",
            "scope": {"locationId": 8, "modelId": None},
            "total": 24,
            "riskCounts": {"over": 11, "ok": 13, "aged": 0, "soon": 0, "noloc": 0},
            "items": {"total": 11, "records": [{"equipmentNo": "FE-2026-0141"}]},
        }

        async def get_report(request: httpx.Request) -> httpx.Response:
            self.assertEqual(request.method, "GET")
            self.assertEqual(request.url.path, "/api/compliance/risk-report")
            self.assertEqual(
                dict(request.url.params),
                {"locationId": "8", "riskLevel": "over", "current": "2", "size": "10"},
            )
            return httpx.Response(200, json={"code": 200, "data": report})

        @asynccontextmanager
        async def lifespan(_: FastMCP) -> AsyncIterator[dict[str, httpx.AsyncClient]]:
            async with httpx.AsyncClient(
                base_url="http://erp.invalid/api", transport=httpx.MockTransport(get_report),
            ) as client:
                yield {"http_client": client}

        server = FastMCP("risk-test", lifespan=lifespan)
        register_compliance_tools(server)
        async with Client(server) as client:
            result = await client.call_tool("risk_report", {
                "location_id": 8, "risk_level": "over", "current": 2,
            })
        self.assertEqual(result.data, report)
