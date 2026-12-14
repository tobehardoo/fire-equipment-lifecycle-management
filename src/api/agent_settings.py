"""管理员管理全站 Agent 连接配置。"""

from __future__ import annotations

import asyncio
import json

import httpx
import psycopg
from fastapi import APIRouter, HTTPException, Request, Response
from pydantic import BaseModel

from agent.connection_settings import (
    AgentConnectionSettings,
    AgentSettingsPatch,
    ConnectionService,
    read_agent_settings,
    update_agent_settings,
)
from agent.tools.mcp_client import load_chart_mcp_tools, load_mcp_tools
from api.auth import audit_agent_settings_change, is_admin_user, require_http_user


router = APIRouter(prefix="/agent-settings", tags=["Agent 设置"])


class ModelStatus(BaseModel):
    model: str
    base_url: str
    key_configured: bool


class McpStatus(BaseModel):
    url: str
    token_configured: bool


class AgentSettingsStatus(BaseModel):
    deepseek: ModelStatus
    search: McpStatus
    chart: McpStatus


class ConnectionCheck(BaseModel):
    ok: bool
    message: str


class ConnectionFailure(ValueError):
    """可在设置页展示的连接失败原因。"""


def _status(settings: AgentConnectionSettings) -> AgentSettingsStatus:
    return AgentSettingsStatus(
        deepseek=ModelStatus(
            model=settings.deepseek_model,
            base_url=settings.deepseek_base_url,
            key_configured=bool(settings.deepseek_key),
        ),
        search=McpStatus(url=settings.search_url, token_configured=bool(settings.modelscope_token)),
        chart=McpStatus(url=settings.chart_url, token_configured=bool(settings.modelscope_token)),
    )


async def _require_admin(request: Request) -> dict:
    user = await require_http_user(request)
    if not await is_admin_user(user):
        raise HTTPException(status_code=403, detail="仅管理员可以管理 Agent 设置")
    return user


async def _draft(request: Request) -> AgentSettingsPatch:
    # 手动解码请求以防 FastAPI 默认校验错误回显包含密钥的 input。
    payload = bytearray()
    async for chunk in request.stream():
        if len(payload) + len(chunk) > 16_384:
            raise HTTPException(status_code=413, detail="连接设置过长")
        payload.extend(chunk)
    try:
        return AgentSettingsPatch.model_validate(json.loads(payload) if payload else {})
    except (ValueError, UnicodeError, RecursionError):
        raise HTTPException(status_code=422, detail="Agent 连接设置格式无效") from None


async def check_connection(service: ConnectionService, settings: AgentConnectionSettings) -> str:
    """测试实际部署使用的端点、模型或工具能力。"""
    if service == "deepseek":
        if not settings.deepseek_key:
            raise ConnectionFailure("请先填写 DeepSeek API Key")
        async with httpx.AsyncClient(timeout=8.0, follow_redirects=False) as client:
            result = await client.post(
                f"{settings.deepseek_base_url.rstrip('/')}/chat/completions",
                headers={"Authorization": f"Bearer {settings.deepseek_key}"},
                json={"model": settings.deepseek_model, "messages": [{"role": "user", "content": "OK"}],
                      "max_tokens": 1, "thinking": {"type": "disabled"}},
            )
            if result.status_code == 401:
                raise ConnectionFailure("DeepSeek API Key 验证失败")
            if result.status_code == 402:
                raise ConnectionFailure("DeepSeek 账户余额不足")
            if result.status_code in (400, 404, 422):
                raise ConnectionFailure("DeepSeek 未接受当前模型，请核对模型名称")
            result.raise_for_status()
        try:
            payload = result.json()
        except ValueError:
            raise ConnectionFailure("DeepSeek 返回了无效响应") from None
        match payload:
            case {"choices": [{"message": {"role": "assistant"}}, *_]}:
                return "DeepSeek 模型可用"
            case _:
                raise ConnectionFailure("DeepSeek 返回了无效响应")

    if service == "search":
        if not settings.search_url:
            raise ConnectionFailure("请先填写搜索 MCP 地址")
        tools, _ = await load_mcp_tools(order_server_config={}, settings=settings)
        if not any(tool.name == "web_search" for tool in tools):
            raise ConnectionFailure("搜索 MCP 未提供网页搜索工具")
        return "搜索 MCP 已连接"

    if not settings.chart_url:
        raise ConnectionFailure("请先填写图表 MCP 地址")
    tools = await load_chart_mcp_tools(settings=settings)
    if not any(tool.name.startswith("generate_") for tool in tools):
        raise ConnectionFailure("图表 MCP 未提供图表生成工具")
    return "图表 MCP 已连接"


@router.get("", response_model=AgentSettingsStatus)
async def get_agent_settings(request: Request, response: Response) -> AgentSettingsStatus:
    await _require_admin(request)
    response.headers["Cache-Control"] = "no-store"
    try:
        return _status(await asyncio.to_thread(read_agent_settings))
    except RuntimeError:
        raise HTTPException(status_code=503, detail="暂时无法读取 Agent 连接设置") from None


@router.patch("", response_model=AgentSettingsStatus)
async def save_agent_settings(request: Request, response: Response) -> AgentSettingsStatus:
    user = await _require_admin(request)
    patch = await _draft(request)
    response.headers["Cache-Control"] = "no-store"
    try:
        updated = await asyncio.to_thread(update_agent_settings, patch)
        await audit_agent_settings_change(user, sorted(patch.model_fields_set))
        return _status(updated)
    except ValueError:
        raise HTTPException(status_code=422, detail="搜索与图表共用同一个魔搭令牌") from None
    except RuntimeError:
        raise HTTPException(status_code=503, detail="暂时无法保存 Agent 连接设置") from None
    except psycopg.Error:
        raise HTTPException(status_code=503, detail="设置可能已保存，但审计写入失败；请刷新设置核对") from None


@router.post("/test/{service}", response_model=ConnectionCheck)
async def test_agent_connection(service: ConnectionService, request: Request, response: Response) -> ConnectionCheck:
    await _require_admin(request)
    patch = await _draft(request)
    response.headers["Cache-Control"] = "no-store"
    try:
        settings = await asyncio.to_thread(read_agent_settings, patch)
        message = await asyncio.wait_for(check_connection(service, settings), timeout=12)
    except ConnectionFailure as error:
        return ConnectionCheck(ok=False, message=str(error))
    except TimeoutError:
        return ConnectionCheck(ok=False, message="连接测试超时")
    except (ValueError, RuntimeError, httpx.HTTPError):
        return ConnectionCheck(ok=False, message="连接测试未通过，请检查地址和凭据")
    return ConnectionCheck(ok=True, message=message)
