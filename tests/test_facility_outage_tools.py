"""The Agent reads the same scoped facility operations data as the Admin app."""

from __future__ import annotations

from collections.abc import AsyncIterator, Awaitable, Callable
from contextlib import asynccontextmanager
import unittest

from fastmcp import Client, FastMCP
import httpx

from mcp_server.tools.compliance_tools import register_compliance_tools


def _server(handler: Callable[[httpx.Request], Awaitable[httpx.Response]]) -> FastMCP:
    @asynccontextmanager
    async def lifespan(_: FastMCP) -> AsyncIterator[dict[str, httpx.AsyncClient]]:
        async with httpx.AsyncClient(base_url="http://erp.invalid/api", transport=httpx.MockTransport(handler)) as client:
            yield {"http_client": client}

    server = FastMCP("facility-outage-test", lifespan=lifespan)
    register_compliance_tools(server)
    return server


class FacilityOutageToolTests(unittest.IsolatedAsyncioTestCase):
    async def test_board_uses_the_erp_filters_and_preserves_active_sources(self) -> None:
        areas = [{"areaId": 8, "status": "AFFECTED", "sources": [{"impactId": 81, "circuitCode": "R2"}]}]

        async def respond(request: httpx.Request) -> httpx.Response:
            self.assertEqual(request.method, "GET")
            self.assertEqual(request.url.path, "/api/facility-cases/board")
            self.assertEqual(dict(request.url.params), {"building": "一号楼", "areaId": "8"})
            return httpx.Response(200, json={"code": 200, "data": areas})

        async with Client(_server(respond)) as client:
            result = await client.call_tool("facility_outage_board", {"building": "一号楼", "area_id": 8})
        self.assertEqual(result.data, {"areas": areas})

    async def test_detail_preserves_case_and_evidence_identifiers(self) -> None:
        detail = {"header": {"id": 17}, "events": [{"id": 81, "type": "RESTORED"}], "archiveExists": True}

        async def respond(request: httpx.Request) -> httpx.Response:
            self.assertEqual(request.method, "GET")
            self.assertEqual(request.url.path, "/api/facility-cases/17")
            return httpx.Response(200, json={"code": 200, "data": detail})

        async with Client(_server(respond)) as client:
            detail_tool = next(tool for tool in await client.list_tools() if tool.name == "facility_outage_detail")
            self.assertIn("FAULT 的实际影响依据 summary.actualStartedAt", detail_tool.description or "")
            result = await client.call_tool("facility_outage_detail", {"case_id": 17})
        self.assertEqual(result.data, detail)
