"""MCP access to cited, read-only regulation retrieval."""

from datetime import date
from typing import Annotated

from fastmcp import FastMCP
from pydantic import Field

from services.regulation_search import RegulationSearchResult, search_regulations


def register_regulation_tools(mcp: FastMCP) -> None:
    @mcp.tool(name="regulation_search")
    def regulation_search(
        query: Annotated[str, Field(min_length=1, max_length=400)],
        limit: Annotated[int, Field(ge=1, le=5)] = 3,
        as_of: date | None = None,
    ) -> RegulationSearchResult:
        """查询已核验的中国大陆消防法规与标准条款。

        query 保留具体器材、场所、条文号和标准版本。用户指定适用日期时传 as_of
        （YYYY-MM-DD），默认按中国大陆当天查询。引用时保留文件、版本、条款、
        适用范围和来源链接。no_match 或 unavailable 时说明无法核实。
        """
        return search_regulations(query, limit, as_of)
