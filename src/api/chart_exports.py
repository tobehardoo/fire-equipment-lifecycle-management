"""授权用户可从会话图表的数据按需导出 PNG。"""

from __future__ import annotations

import asyncio
from pathlib import Path

from fastapi import APIRouter, HTTPException, Request, Response

from api.agent_loader import agent_loader
from api.auth import require_http_user
from services.chart_png import render_chart_png
from services.visualization_artifacts import (
    get_chart_export_spec,
    get_visualization_path,
    get_visualization_task_id,
)


router = APIRouter()


async def get_owned_visualization_path(artifact_id: str, user_id: str) -> Path | None:
    """图表预览、下载和导出以同一会话归属为准。"""
    path = get_visualization_path(artifact_id)
    task_id = get_visualization_task_id(path) if path is not None else None
    binding = await agent_loader.get_async_task_binding(task_id) if task_id is not None else None
    if (
        path is None
        or binding is None
        or binding.user_id != user_id
        or await agent_loader.get_session(user_id, binding.thread_id) is None
    ):
        return None
    return path


@router.get("/visualizations/{artifact_id}/png", include_in_schema=False)
async def export_chart_png(artifact_id: str, request: Request) -> Response:
    user_id = (await require_http_user(request))["user_id"]
    path = await get_owned_visualization_path(artifact_id, user_id)
    if path is None:
        raise HTTPException(status_code=404, detail="图表资源不可用")
    spec = get_chart_export_spec(path)
    if spec is None:
        raise HTTPException(status_code=404, detail="此图表没有可导出的 PNG 数据")
    png = await asyncio.to_thread(render_chart_png, spec)
    return Response(
        content=png,
        media_type="image/png",
        headers={
            "Content-Disposition": f'attachment; filename="chart-{artifact_id}.png"',
            "X-Content-Type-Options": "nosniff",
            "Cache-Control": "private, no-store",
        },
    )
