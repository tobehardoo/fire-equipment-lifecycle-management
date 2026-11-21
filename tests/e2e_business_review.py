"""使用独立演示库验收 ERP 的采购、入库与到期巡检流程。"""

from __future__ import annotations

import asyncio
import os
from contextlib import AsyncExitStack
from datetime import date
from typing import Any
from uuid import uuid4

import httpx

from e2e_project_review import credentials_for, login, qa_base_url


async def business_request(
    client: httpx.AsyncClient, method: str, path: str, **kwargs: Any,
) -> Any:
    response = await client.request(method, path, **kwargs)
    response.raise_for_status()
    result = response.json()
    assert result.get("code") == 200, f"{method} {path}: {result.get('message', '业务调用失败')}"
    return result["data"]


def single_row(rows: list[dict[str, Any]], field: str, value: Any) -> dict[str, Any]:
    matches = [row for row in rows if row.get(field) == value]
    assert len(matches) == 1, f"预期恰好一条 {field}={value}，实际 {len(matches)} 条"
    return matches[0]


async def login_as(client: httpx.AsyncClient, name: str, role: str) -> int:
    credentials = credentials_for(name)
    assert credentials is not None
    actor = await login(client, name, credentials)
    assert actor.get("role") == role, f"{name} 账号需绑定角色 {role}"
    business_id = actor.get("business_user_id")
    assert isinstance(business_id, int) and business_id > 0, f"{name} 未绑定业务人员"
    return business_id


async def purchase_flow(
    anonymous: httpx.AsyncClient,
    admin: httpx.AsyncClient,
    inspector: httpx.AsyncClient,
    purchaser: httpx.AsyncClient,
    admin_id: int,
    purchaser_id: int,
) -> None:
    model = single_row(await business_request(admin, "GET", "/api/equipment-models/list"), "modelCode", "MEM-001")
    location = single_row(await business_request(admin, "GET", "/api/locations/list"), "locationCode", "A-1F-东")
    supplier_page = await business_request(admin, "GET", "/api/suppliers/page", params={"size": 100})
    supplier = single_row(supplier_page["records"], "supplierCode", "SUP-001")
    application = await business_request(purchaser, "POST", "/api/purchase-requests/create", json={
        "modelId": model["id"], "quantity": 2, "reason": 3,
        "targetLocationId": location["id"], "remark": f"隔离演示验收 {uuid4().hex[:8]}",
    })
    assert application["status"] == 10 and application["applicantId"] == purchaser_id
    request_path = f"/api/purchase-requests/{application['id']}"
    denied = await anonymous.post(f"{request_path}/approve")
    assert denied.status_code == 401, f"匿名审批预期 401，实际 {denied.status_code}"
    denied = await inspector.post(f"{request_path}/approve")
    assert denied.status_code == 403, f"巡检员审批预期 403，实际 {denied.status_code}"
    approved = await business_request(admin, "POST", f"{request_path}/approve")
    assert approved["status"] == 20 and approved["approverId"] == admin_id

    conversion = {"supplierId": supplier["id"]}
    order = await business_request(purchaser, "POST", f"{request_path}/convert", params=conversion)
    repeated = await business_request(purchaser, "POST", f"{request_path}/convert", params=conversion)
    assert order["status"] == 30 and order["createdBy"] == purchaser_id
    assert order["id"] == repeated["id"], "重复转单必须返回同一采购单"
    order_path = f"/api/purchase-orders/{order['id']}"
    lines = await business_request(purchaser, "GET", f"{order_path}/lines")
    line = single_row(lines, "modelId", model["id"])
    assert line["quantity"] == 2 and line["inboundQuantity"] == 0
    produced = date(date.today().year - 1, 1, 15)
    payload = {"lines": [{"lineId": line["id"], "producedAt": produced.isoformat()}]}
    attempts = await asyncio.gather(
        purchaser.post(f"{order_path}/receive", json=payload),
        purchaser.post(f"{order_path}/receive", json=payload),
    )
    responses = [attempt.raise_for_status().json() for attempt in attempts]
    completed = [entry["data"] for entry in responses if entry.get("code") == 200]
    rejected = [entry for entry in responses if entry.get("code") == 600]
    assert len(completed) == 1 and len(rejected) == 1, "并发收货应恰好一次成功、一次业务拒绝"
    receipt = completed[0]
    numbers = receipt["equipmentNumbers"]
    assert receipt["status"] == 40 and receipt["generated"] == 2 and len(set(numbers)) == len(numbers) == 2
    received_lines = await business_request(purchaser, "GET", f"{order_path}/lines")
    assert single_row(received_lines, "id", line["id"])["inboundQuantity"] == 2

    expiry = produced.replace(year=produced.year + model["serviceLifeYears"]).isoformat()
    items = []
    for equipment_number in numbers:
        ledger = await business_request(admin, "GET", "/api/equipment-items/page", params={"keyword": equipment_number})
        item = single_row(ledger["records"], "equipmentNo", equipment_number)
        assert item["purchaseOrderId"] == order["id"] and item["modelId"] == model["id"] and item["status"] == 20
        assert item["producedAt"] == produced.isoformat() and item["expireAt"] == expiry
        detail = await business_request(admin, "GET", f"/api/equipment-items/get/{item['id']}")
        assert {event["eventType"] for event in detail["events"]} >= {"CREATED", "INBOUND"}
        items.append(item)
    assert items[0]["id"] != items[1]["id"]
    enabled = await business_request(admin, "POST", f"/api/equipment-items/{items[0]['id']}/enable", json={
        "locationId": location["id"],
    })
    assert enabled["status"] == 30 and enabled["locationId"] == location["id"]
    print(f"PASS order {order['orderNumber']}: individual equipment {', '.join(numbers)}, authorization and repeat receipt", flush=True)


async def inspection_flow(admin: httpx.AsyncClient, inspector: httpx.AsyncClient, inspector_id: int) -> None:
    query = {"todoType": "INSPECTION", "status": 0, "size": 100}
    expected = {
        "FE-2026-0001": (1, None),
        "FE-2026-0002": (2, 7),
        "FE-2026-0003": (3, 15),
        "FE-2026-0004": (4, 30),
    }
    await business_request(admin, "POST", "/api/todos/scan")
    before = await business_request(inspector, "GET", "/api/todos/page", params=query)
    await business_request(admin, "POST", "/api/todos/scan")
    after = await business_request(inspector, "GET", "/api/todos/page", params=query)
    for equipment_number, (priority, window) in expected.items():
        first = single_row(before["records"], "equipmentNo", equipment_number)
        second = single_row(after["records"], "equipmentNo", equipment_number)
        assert first["id"] == second["id"], "重复扫描应复用原待办"
        assert second["priority"] == priority and second.get("alertWindow") == window, f"{equipment_number} 预警档位不匹配"

    todo = single_row(after["records"], "equipmentNo", "FE-2026-0001")
    detail_path = f"/api/equipment-items/get/{todo['itemId']}"
    item_before = (await business_request(inspector, "GET", detail_path))["item"]
    payload = {"itemId": todo["itemId"], "todoId": todo["id"], "result": 1}
    await business_request(inspector, "POST", "/api/inspections/create", json=payload)
    repeated = await inspector.post("/api/inspections/create", json=payload)
    repeated.raise_for_status()
    assert repeated.json().get("code") in {400, 600}, "重复提交同一待办应被业务拒绝"

    detail = await business_request(inspector, "GET", detail_path)
    assert detail["item"]["status"] == 30
    assert date.fromisoformat(detail["item"]["nextInspectionAt"]) > date.fromisoformat(item_before["nextInspectionAt"])
    assert any(event["eventType"] == "INSPECTED" and event.get("operatorId") == inspector_id for event in detail["events"])
    handled = await business_request(inspector, "GET", "/api/todos/page", params={**query, "status": 1})
    closed = single_row(handled["records"], "id", todo["id"])
    assert closed["handledBy"] == inspector_id
    pending = await business_request(inspector, "GET", "/api/todos/page", params=query)
    assert all(entry["id"] != todo["id"] for entry in pending["records"])
    print("PASS overdue and three warning tiers, duplicate scan, inspection record and next date", flush=True)


async def main() -> None:
    if not __debug__:
        raise SystemExit("请使用默认 Python 模式运行验收断言。")
    if os.getenv("FIRESAFETY_QA_ALLOW_WRITES") != "isolated-demo-db":
        raise SystemExit("仅限独立演示库。请确认目标后设置 FIRESAFETY_QA_ALLOW_WRITES=isolated-demo-db。")
    origin = qa_base_url()
    if origin.host not in {"localhost", "127.0.0.1", "::1"}:
        raise SystemExit("业务写入验收需要本机同源入口。")
    async with AsyncExitStack() as stack:
        anonymous = await stack.enter_async_context(httpx.AsyncClient(base_url=origin, timeout=30, trust_env=False))
        admin = await stack.enter_async_context(httpx.AsyncClient(base_url=origin, timeout=30, trust_env=False))
        inspector = await stack.enter_async_context(httpx.AsyncClient(base_url=origin, timeout=30, trust_env=False))
        purchaser = await stack.enter_async_context(httpx.AsyncClient(base_url=origin, timeout=30, trust_env=False))
        admin_id = await login_as(admin, "ADMIN", "admin")
        inspector_id = await login_as(inspector, "INSPECTOR", "inspector")
        purchaser_id = await login_as(purchaser, "PURCHASER", "purchaser")
        assert len({admin_id, inspector_id, purchaser_id}) == 3
        await purchase_flow(anonymous, admin, inspector, purchaser, admin_id, purchaser_id)
        await inspection_flow(admin, inspector, inspector_id)


if __name__ == "__main__":
    asyncio.run(main())
