"""显式运行的真实服务回归；不会被 unittest discover 自动执行。

使用演示测试身份，只执行沙箱计算、补充信息及合成数据图表，不写 ERP 订单。
"""

from __future__ import annotations

import asyncio
import json
import os
import re
from contextlib import AsyncExitStack
from dataclasses import dataclass, field
from typing import Any

import httpx


@dataclass(frozen=True)
class Credentials:
    account: str = field(repr=False)
    password: str = field(repr=False)


def credentials_for(name: str, *, optional: bool = False) -> Credentials | None:
    account_var = f"FIRESAFETY_QA_{name}_ACCOUNT"
    password_var = f"FIRESAFETY_QA_{name}_PASSWORD"
    account, password = os.getenv(account_var), os.getenv(password_var)
    if optional and account is None and password is None:
        return None
    if not account or not password:
        raise SystemExit(f"请同时设置 {account_var} 和 {password_var}。")
    return Credentials(account, password)


def qa_base_url() -> httpx.URL:
    raw = os.getenv("FIRESAFETY_QA_BASE_URL", "http://127.0.0.1")
    try:
        url = httpx.URL(raw)
    except httpx.InvalidURL:
        raise SystemExit("FIRESAFETY_QA_BASE_URL 必须是同源部署入口。") from None
    is_loopback = url.host in {"127.0.0.1", "localhost", "::1"}
    if (not url.host or not (url.scheme == "https" or (is_loopback and url.scheme == "http"))
            or url.username or url.password or url.path not in {"", "/"} or url.query or url.fragment):
        raise SystemExit("FIRESAFETY_QA_BASE_URL 必须是本地 HTTP 或 HTTPS 的同源入口，不带路径或凭据。")
    return url


async def login(client: httpx.AsyncClient, name: str, credentials: Credentials) -> dict[str, Any]:
    response = await client.post("/auth/login", json={
        "account": credentials.account,
        "password": credentials.password,
    })
    if response.status_code != 200:
        raise SystemExit(f"验收角色 {name} 登录失败，HTTP {response.status_code}。")
    session = await client.get("/auth/me")
    if session.status_code != 200:
        raise SystemExit(f"验收角色 {name} 未建立 Cookie 会话，HTTP {session.status_code}。")
    return session.json()


def within_origin(base: httpx.URL, link: str) -> httpx.URL:
    target = base.join(link)
    if (target.scheme, target.host, target.port) != (base.scheme, base.host, base.port):
        raise AssertionError("验收资源链接必须留在同一服务。")
    return target


async def check_frontend(client: httpx.AsyncClient, path: str) -> None:
    index = await client.get(path)
    index.raise_for_status()
    asset = re.search(r'<script\b[^>]*\bsrc="([^"]+\.js)"', index.text)
    assert asset, f"{path} 未包含构建脚本"
    response = await client.get(within_origin(index.url, asset.group(1)))
    response.raise_for_status()
    assert "javascript" in response.headers.get("content-type", ""), "JS 路径返回了非脚本资源"


async def stream_events(client: httpx.AsyncClient, path: str, payload: dict) -> list[dict]:
    """
    读取服务端的真实 SSE 事件，错误事件使验收立即失败。
    """
    events = []
    async with client.stream("POST", path, json=payload) as response:
        response.raise_for_status()
        async for line in response.aiter_lines():
            if line.startswith("data:"):
                event = json.loads(line[5:].strip())
                if event["type"] == "error":
                    raise AssertionError(event.get("message", "SSE error"))
                events.append(event)
    assert any(event["type"] in {"done", "interrupt"} for event in events), events
    return events


async def main() -> None:
    """
    检查静态资源、归属校验、上下文、审批恢复和异步图表实际交付。
    """
    if not __debug__:
        raise SystemExit("请使用默认 Python 模式运行验收断言。")
    agent_credentials = credentials_for("AGENT")
    other_credentials = credentials_for("OTHER", optional=True)
    assert agent_credentials is not None
    origin = qa_base_url()
    async with AsyncExitStack() as stack:
        client = await stack.enter_async_context(httpx.AsyncClient(base_url=origin, timeout=300, trust_env=False))
        await check_frontend(client, "/")
        await check_frontend(client, "/admin/")
        print("PASS built Agent and admin frontend assets", flush=True)

        actor = await login(client, "AGENT", agent_credentials)
        assert actor.get("business_user_id") is None, "Agent 只读回归应使用未绑定业务人员的账号"
        user_id = actor["user_id"]
        foreign = None
        if other_credentials is not None:
            foreign = await stack.enter_async_context(httpx.AsyncClient(base_url=origin, timeout=30, trust_env=False))
            other_actor = await login(foreign, "OTHER", other_credentials)
            assert other_actor.get("business_user_id") is None, "第二个验收账号也应是未绑定账号"
            assert other_actor["user_id"] != user_id, "两个验收用户应使用不同认证账号"

        session = await client.post("/history")
        session.raise_for_status()
        thread_id = session.json()["thread_id"]
        print(json.dumps({"thread_id": thread_id}), flush=True)
        request = {"user_id": user_id, "username": actor["username"], "thread_id": thread_id}
        history_path = f"/history/{thread_id}/messages"
        if foreign is not None:
            denied = await foreign.get(history_path)
            assert denied.status_code == 404, f"异账号读取会话预期 404，实际 {denied.status_code}"
            print("PASS foreign thread rejected", flush=True)
        else:
            print("SKIP foreign ownership (no second test account)", flush=True)

        events = await stream_events(client, "/chat/stream", {
            **request,
            "user_id": "project-review-declared-id",
            "message": "请从运行时上下文读取当前 user_id，只回复该值，不调用工具。",
        })
        answer = "".join(event.get("content", "") for event in events if event["type"] == "token")
        assert user_id in answer, events
        print("PASS runtime identity and SSE", flush=True)

        events = await stream_events(client, "/chat/stream", {
            **request,
            "message": "这是人工中断回归。请立即调用 request_additional_info，information_needed='请输入验收编号'，context='仅测试，不涉及订单写入'。收到补充后只复述验收编号。",
        })
        interrupt = next((event for event in events if event["type"] == "interrupt"), None)
        assert interrupt, events
        history = await client.get(history_path)
        history.raise_for_status()
        assert history.json().get("interrupt"), history.json()
        events = await stream_events(client, f"/chat/{thread_id}/resume", {
            "user_id": user_id, "username": actor["username"],
            "resume": {interrupt["interrupt_id"]: {"information": "REVIEW-42"}},
        })
        answer = "".join(event.get("content", "") for event in events if event["type"] == "token")
        assert "REVIEW-42" in answer, events
        print("PASS interrupt persisted and resumed", flush=True)

        events = await stream_events(client, "/chat/stream", {
            **request,
            "message": "这是台账子 Agent 中断恢复验收。请委派 equipment_ledger 处理一次器材调拨；目前没有器材编号也没有目标点位，请它调用 request_additional_info 索取缺失信息。不查询或修改台账。",
        })
        delegation = next((event for event in events
                           if event["type"] == "tool_start" and event.get("tool_name") == "task"), None)
        interrupt = next((event for event in events if event["type"] == "interrupt"), None)
        assert delegation and interrupt, events
        history = await client.get(history_path)
        history.raise_for_status()
        assert history.json().get("interrupt", {}).get("interrupt_id") == interrupt["interrupt_id"], history.json()
        events = await stream_events(client, f"/chat/{thread_id}/resume", {
            "user_id": user_id, "username": actor["username"],
            "resume": {interrupt["interrupt_id"]: {
                "information": "取消本次调拨。这只是中断恢复测试，验收编号 NESTED-42。请结束子任务，不再追问，不查询或修改台账。",
            }},
        })
        assert not any(event["type"] == "interrupt" for event in events), events
        assert any(event["type"] == "tool_result" and event.get("tool_call_id") == delegation["tool_call_id"]
                   for event in events), events
        history_response = await client.get(history_path)
        history_response.raise_for_status()
        history = history_response.json()
        assert history.get("interrupt") is None, history
        print("PASS nested subagent interrupt durable, resumed by ID and card completed", flush=True)

        events = await stream_events(client, "/chat/stream", {
            **request,
            "message": "请通过 start_async_task 委派 compliance_inspector，用合成测试数据生成柱状图：A=2、B=5、C=3，标题为项目验收图。最终答复中写出数量最多的点位及台数。不查询或修改台账。",
        })
        launch = next((event for event in events if event["type"] == "tool_result"
                       and event.get("tool_name") == "start_async_task" and event.get("async_task_id")), None)
        assert launch, events
        task_id = launch["async_task_id"]
        print(json.dumps({"task_id": task_id}), flush=True)
        events = await stream_events(client, "/chat/stream", {
            **request,
            "message": "请立即调用 list_async_tasks 查询当前异步任务状态，只简短说明查询到的状态。",
        })
        assert any(event["type"] == "tool_result" and event.get("tool_name") == "list_async_tasks"
                   for event in events), events
        print("PASS running async task is visible to main agent", flush=True)
        task_path = f"/async-tasks/{task_id}"
        if foreign is not None:
            denied = await foreign.get(task_path, params={"user_id": user_id})
            assert denied.status_code == 404, f"异账号读取异步任务预期 404，实际 {denied.status_code}"
            print("PASS foreign async task rejected", flush=True)
        for _ in range(90):
            response = await client.get(task_path, params={"user_id": user_id})
            response.raise_for_status()
            status = response.json()
            if status["done"]:
                assert status["status"] == "success", status
                if status["delivered"]:
                    break
            await asyncio.sleep(2)
        else:
            raise AssertionError("图表任务未在验收时间内交付")
        visualization = status.get("visualization")
        assert visualization and visualization.get("artifact_id") and visualization.get("png_available"), status
        conclusion = status.get("result") or ""
        assert re.search(r"B.{0,32}(?:5|五)", conclusion), status
        artifact_url = within_origin(origin, visualization["src"])
        artifact = await client.get(artifact_url)
        artifact.raise_for_status()
        assert "text/html" in artifact.headers.get("content-type", ""), artifact.headers
        assert len(artifact.content) > 200, "图表 HTML 缺失"
        assert "sandbox" in artifact.headers.get("content-security-policy", "")
        html_download = await client.get(artifact_url, params={"download": 1})
        html_download.raise_for_status()
        assert "attachment" in html_download.headers.get("content-disposition", ""), html_download.headers
        assert html_download.content == artifact.content, "预览与下载的 HTML 内容不一致"
        png = await client.get(artifact_url.copy_with(path=f"{artifact_url.path}/png"))
        png.raise_for_status()
        assert png.headers.get("content-type") == "image/png", png.headers
        assert png.content.startswith(b"\x89PNG\r\n\x1a\n"), "PNG 签名缺失"
        history_response = await client.get(history_path)
        history_response.raise_for_status()
        history = history_response.json()
        delivered = [message for message in history["messages"] if message.get("async_task_id") == task_id]
        assert any(message.get("visualization") for message in delivered), history
        print(json.dumps({"artifact_id": visualization["artifact_id"], "html_bytes": len(artifact.content)}), flush=True)
        print("PASS async conclusion, history, HTML preview/download and PNG export", flush=True)


if __name__ == "__main__":
    asyncio.run(main())
