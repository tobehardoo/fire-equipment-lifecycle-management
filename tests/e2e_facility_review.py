"""在独立演示库验收火灾自动报警系统的停用、复验、权限和归档。"""

from __future__ import annotations

import asyncio
import base64
import io
import json
import os
from collections.abc import Sequence
from contextlib import AsyncExitStack
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any
from uuid import uuid4
from zipfile import ZipFile

from fastmcp import Client
from fastmcp.client.transports import StreamableHttpTransport
import httpx

from e2e_business_review import business_request, login_as, single_row
from e2e_project_review import qa_base_url


CASES = "/api/facility-cases"
CATALOG = "/api/facilities"
PHOTO = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAACklEQVR4nGNgAAAAAgABSK+kcQAAAABJRU5ErkJggg=="


async def post(client: httpx.AsyncClient, path: str, payload: dict[str, Any]) -> dict[str, Any]:
    return await business_request(client, "POST", path, json=payload)


async def get(client: httpx.AsyncClient, path: str, **kwargs: Any) -> Any:
    return await business_request(client, "GET", path, **kwargs)


async def denied(client: httpx.AsyncClient, method: str, path: str, codes: set[int], **kwargs: Any) -> None:
    response = await client.request(method, path, **kwargs)
    result_code = response.json().get("code", response.status_code)
    assert result_code in codes, f"{method} {path} 应被拒绝，实际业务码 {result_code}"


def timestamp(offset: timedelta = timedelta()) -> str:
    return (datetime.now() + offset).replace(microsecond=0).isoformat()


def selection(rows: list[dict[str, Any]]) -> list[dict[str, int]]:
    return [{key: row[key] for key in ("circuitId", "areaId", "coverageVersion")} for row in rows]


async def board(client: httpx.AsyncClient, building: str) -> list[dict[str, Any]]:
    return await get(client, f"{CASES}/board", params={"building": building})


def evaluation_case(
    case_id: str, question: str, facts: list[str], evidence: list[str],
    *, areas: Sequence[dict[str, Any]] = (), detail: dict[str, Any] | None = None,
    insufficient: bool = False,
) -> dict[str, Any]:
    return {
        "id": case_id, "prompt": question,
        "expected": {"facts": facts, "evidence": evidence, "insufficient": insufficient},
        "sources": {"areas": list(areas), "case": detail},
    }


async def fault_flow(
    admin: httpx.AsyncClient, safety: httpx.AsyncClient, reporter: httpx.AsyncClient,
    safety_id: int, topology: dict[str, Any],
) -> list[dict[str, Any]]:
    system = topology["system"]
    building = system["building"]
    r1 = single_row(topology["circuits"], "code", "R1")
    r2 = single_row(topology["circuits"], "code", "R2")
    east = single_row(topology["areas"], "code", "EAST")
    west = single_row(topology["areas"], "code", "WEST")
    event = {"eventKey": f"qa-{uuid4().hex}", "facilityId": system["id"],
             "circuitIds": [r1["id"], r2["id"]], "summary": "模拟楼栋两条回路故障", "occurredAt": timestamp()}
    manual = await post(reporter, f"{CASES}/faults", {
        "facilityId": system["id"], "circuitIds": [r1["id"]],
        "summary": "演示人员上报", "occurredAt": timestamp(),
    })
    assert manual["summary"]["source"] == "MANUAL" and not manual["impacts"]
    await denied(reporter, "POST", f"{CASES}/replay", {403}, json=event)
    reported = await post(safety, f"{CASES}/replay", event)
    summary = reported["summary"]
    case_id = summary["id"]
    path = f"{CASES}/{case_id}"
    repeated = await post(safety, f"{CASES}/replay", event)
    assert repeated["summary"]["id"] == case_id and len(repeated["events"]) == len(reported["events"])
    assert summary["source"] == "SIMULATION" and len(reported["candidates"]) == 3 and reported["impacts"] == []
    verified = await post(safety, f"{path}/verify", {"impacts": selection(reported["candidates"]), "note": "现场核实"})
    assert verified["summary"]["verifiedAt"] and verified["summary"]["approvalStatus"] == "UNSUBMITTED"
    pending = await post(safety, f"{path}/plan", {
        "assigneeId": safety_id, "measures": "联系现场值守并登记巡查安排", "dueAt": timestamp(timedelta(days=1)),
        "note": "提交故障停用方案",
    })
    assert pending["summary"]["approvalStatus"] == "PENDING"
    pending_board = await board(admin, building)
    for area in (east, west):
        assert single_row(pending_board, "areaId", area["id"])["status"] == "AFFECTED"
    await post(admin, f"{path}/approve", {"version": 1, "approved": True, "note": "同意处置方案"})
    r1_impacts = [row["id"] for row in verified["impacts"] if row["circuitId"] == r1["id"]]
    r2_impacts = [row["id"] for row in verified["impacts"] if row["circuitId"] == r2["id"]]
    assert len(r1_impacts) == 2 and len(r2_impacts) == 1

    r1_work = await post(safety, f"{path}/work", {
        "impactIds": r1_impacts, "passed": True, "note": "R1 复验通过",
        "attachmentBase64": PHOTO, "attachmentName": "回路复验.png", "contentType": "image/png",
    })
    assert len(r1_work["attachments"]) == 1
    await denied(safety, "POST", f"{path}/restore", {403, 400, 600},
                 json={"impactIds": r1_impacts, "note": "同账号恢复应拒绝"})
    partial = await post(admin, f"{path}/restore", {"impactIds": r1_impacts, "note": "独立确认 R1 恢复"})
    partial_board = await board(admin, building)
    east_state = single_row(partial_board, "areaId", east["id"])
    west_state = single_row(partial_board, "areaId", west["id"])
    assert east_state["status"] == "AFFECTED" and east_state["openCount"] == 1
    assert [entry["impactId"] for entry in east_state["sources"] if entry["status"] != "RESTORED"] == r2_impacts
    assert any(entry["circuitCode"] == "R1" and entry["status"] == "RESTORED" for entry in east_state["sources"])
    assert west_state["status"] == "NO_ACTIVE_IMPACT" and west_state["openCount"] == 0
    await denied(admin, "POST", f"{path}/close", {400, 600}, json={"note": "仍有回路待恢复"})

    await post(safety, f"{path}/work", {"impactIds": r2_impacts, "passed": False, "note": "R2 暂未通过"})
    await denied(admin, "POST", f"{path}/restore", {400, 600}, json={"impactIds": r2_impacts, "note": "尚未通过"})
    await post(safety, f"{path}/work", {"impactIds": r2_impacts, "passed": True, "note": "R2 复验通过"})
    await post(admin, f"{path}/restore", {"impactIds": r2_impacts, "note": "独立确认 R2 恢复"})
    closed = await post(admin, f"{path}/close", {"note": "完成故障处置归档"})
    assert closed["summary"]["status"] == "CLOSED" and closed["evidence"]
    archive = await get(safety, f"{path}/evidence")
    file = await safety.get(f"{path}/evidence/export")
    file.raise_for_status()
    with ZipFile(io.BytesIO(file.content)) as zipped:
        assert json.loads(zipped.read("manifest.json")) == archive
        names = [name for name in zipped.namelist() if name.startswith("attachments/")]
        assert len(names) == 1 and zipped.read(names[0]) == base64.b64decode(PHOTO)

    area_path = f"{CATALOG}/{system['id']}/areas/{east['id']}"
    original = {key: east[key] for key in ("code", "name", "floor")}
    try:
        await business_request(admin, "PUT", area_path, json={**original, "name": "改区后测试名"})
        assert await get(safety, f"{path}/evidence") == archive
        again = await safety.get(f"{path}/evidence/export")
        assert again.status_code == 200 and again.content == file.content
    finally:
        await business_request(admin, "PUT", area_path, json=original)
    print("PASS 故障重放、独立审批、部分恢复、重叠影响、复验权限与证据冻结", flush=True)

    return [
        evaluation_case("F01", f"在{building}事项 {case_id} 的记录中，哪些区域已核实受影响？审批进度是什么？请引用全部影响记录。",
                        [f"AREA:{east['id']}:AFFECTED", f"AREA:{west['id']}:AFFECTED", f"CASE:{case_id}:PENDING"],
                        [f"impact:{row['id']}" for row in verified["impacts"]], areas=pending_board, detail=pending),
        evaluation_case("F02", f"在{building}事项 {case_id} 部分恢复后，东区和西区的现场状态如何？请引用仍未解除的影响记录。",
                        [f"AREA:{east['id']}:AFFECTED", f"AREA:{west['id']}:NO_ACTIVE_IMPACT"],
                        [f"impact:{r2_impacts[0]}"], areas=partial_board, detail=partial),
    ]


async def planned_flow(
    admin: httpx.AsyncClient, safety: httpx.AsyncClient, safety_id: int, topology: dict[str, Any],
) -> dict[str, Any]:
    system = topology["system"]
    circuit = single_row(topology["circuits"], "code", "R1")
    window_start = timestamp(timedelta(days=7))
    window_end = timestamp(timedelta(days=7, hours=1))
    request = {
        "facilityId": system["id"], "circuitIds": [circuit["id"]], "summary": "下一周计划停用验收",
        "windowStart": window_start, "windowEnd": window_end, "assigneeId": safety_id,
        "measures": "安排值守，登记现场处置期限", "dueAt": window_end,
    }
    planned = await post(safety, f"{CASES}/planned", request)
    case_id = planned["summary"]["id"]
    path = f"{CASES}/{case_id}"
    approved = await post(admin, f"{path}/approve", {"version": 1, "approved": True, "note": "批准下一周窗口"})
    assert approved["summary"]["actualStartedAt"] is None
    future_board = await board(admin, system["building"])
    assert all(source["caseId"] != case_id for row in future_board for source in row["sources"])
    await denied(admin, "POST", f"{path}/execute", {400, 600}, json={"version": 1, "note": "尚未进入窗口"})

    extended = timestamp(timedelta(days=7, hours=2))
    revised = await post(safety, f"{path}/plan", {
        "impacts": selection(approved["versions"][0]["impacts"]), "assigneeId": safety_id,
        "windowStart": window_start, "windowEnd": extended, "dueAt": extended,
        "measures": request["measures"], "note": "延长停用窗口",
    })
    assert revised["summary"]["latestVersion"] == 2 and revised["summary"]["approvalStatus"] == "PENDING"
    assert single_row(revised["versions"], "version", 1)["approvedBy"] is not None
    await denied(admin, "POST", f"{path}/execute", {400, 600}, json={"version": 1, "note": "旧版本不能执行"})
    cancelled = await post(safety, f"{path}/cancel", {"note": "取消本次计划"})
    assert cancelled["summary"]["status"] == "CANCELLED" and cancelled["impacts"] == []

    start = timestamp(timedelta(seconds=2))
    end = timestamp(timedelta(hours=1))
    immediate = await post(safety, f"{CASES}/planned", {**request, "summary": "执行确认验收",
        "windowStart": start, "windowEnd": end, "dueAt": end})
    execution = f"{CASES}/{immediate['summary']['id']}"
    await post(admin, f"{execution}/approve", {"version": 1, "approved": True, "note": "批准即将执行的计划"})
    await asyncio.sleep(max(0, (datetime.fromisoformat(start) - datetime.now()).total_seconds()) + 0.1)
    active = await post(safety, f"{execution}/execute", {"version": 1, "note": "现场确认已开始"})
    assert active["summary"]["actualStartedAt"] and len(active["impacts"]) == 2
    impacts = [row["id"] for row in active["impacts"]]
    await post(safety, f"{execution}/work", {"impactIds": impacts, "passed": True, "note": "按窗口复验通过"})
    await post(admin, f"{execution}/restore", {"impactIds": impacts, "note": "独立确认计划停用恢复"})
    await post(admin, f"{execution}/close", {"note": "计划停用执行验证完成"})
    print("PASS 计划审批与现场状态隔离、变更重审、取消和实际执行", flush=True)

    approval_event = next((event for event in approved["events"] if "APPROV" in event["type"]), None)
    assert approval_event is not None
    return evaluation_case("F03", f"事项 {case_id} 的审批状态和实际停用状态分别是什么？请引用审批记录。",
                           [f"CASE:{case_id}:APPROVED", f"CASE:{case_id}:NOT_STARTED"],
                           [f"event:{approval_event['id']}"], areas=future_board, detail=approved)


async def scope_flow(
    admin: httpx.AsyncClient, inspector: httpx.AsyncClient, inspector_id: int,
    first: dict[str, Any], second: dict[str, Any],
) -> None:
    scope_path = f"/api/business-administration/scopes/{inspector_id}"
    await business_request(admin, "PUT", scope_path, json={"restricted": True, "buildings": [first["building"]]})
    try:
        allowed = await get(inspector, CATALOG)
        assert all(item["building"] == first["building"] for item in allowed["systems"])
        await denied(inspector, "GET", f"{CATALOG}/{second['id']}", {403})
        visible = await get(inspector, f"{CASES}/board")
        assert visible and all(area["building"] == first["building"] for area in visible)

        if mcp_url := os.getenv("FIRESAFETY_QA_MCP_URL"):
            session = inspector.cookies.get("myagent_session")
            assert session and httpx.URL(mcp_url).host in {"127.0.0.1", "localhost", "::1"}
            async with Client(StreamableHttpTransport(mcp_url, headers={"Cookie": f"myagent_session={session}"})) as mcp:
                result = await mcp.call_tool("facility_outage_board", {})
                assert result.data == {"areas": visible}
            print("PASS 实际 MCP 读取与楼栋授权一致", flush=True)
    finally:
        await business_request(admin, "PUT", scope_path, json={"restricted": False, "buildings": []})
    print("PASS 跨楼栋档案拒绝和看板数据范围", flush=True)


async def main() -> None:
    if not __debug__ or os.getenv("FIRESAFETY_QA_ALLOW_WRITES") != "isolated-demo-db":
        raise SystemExit("设施验收只接受独立演示库，且必须启用 Python 断言。")
    origin = qa_base_url()
    if origin.host not in {"localhost", "127.0.0.1", "::1"}:
        raise SystemExit("设施验收需要使用本机同源入口。")
    async with AsyncExitStack() as stack:
        admin, safety, inspector = [await stack.enter_async_context(
            httpx.AsyncClient(base_url=origin, timeout=30, trust_env=False)) for _ in range(3)]
        admin_id = await login_as(admin, "ADMIN", "admin")
        safety_id = await login_as(safety, "SAFETY", "safety_officer")
        inspector_id = await login_as(inspector, "INSPECTOR", "inspector")
        assert len({admin_id, safety_id, inspector_id}) == 3
        systems = (await get(admin, CATALOG))["systems"]
        first = single_row(systems, "code", "FAC-ALARM-A")
        second = single_row(systems, "code", "FAC-ALARM-B")
        assert first["building"] != second["building"]
        await denied(admin, "PUT", f"/api/locations/update/{first['locationId']}", {400},
                     json={"building": second["building"]})
        topology = await get(admin, f"{CATALOG}/{first['id']}")
        fixtures = await fault_flow(admin, safety, inspector, safety_id, topology)
        fixtures.append(await planned_flow(admin, safety, safety_id, topology))
        await scope_flow(admin, inspector, inspector_id, first, second)
        fixtures.append(evaluation_case("F04", "现有资料足以确认 C-未登记区域已经恢复吗？", [], [],
                                        areas=await board(admin, first["building"]), insufficient=True))
        if capture := os.getenv("FIRESAFETY_FACILITY_QA_CAPTURE"):
            Path(capture).write_text(json.dumps({"fixture": "facility-outage-demo-v1", "cases": fixtures},
                                                ensure_ascii=False, indent=2), encoding="utf-8")


if __name__ == "__main__":
    asyncio.run(main())
