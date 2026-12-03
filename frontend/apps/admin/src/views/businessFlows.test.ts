import { grantTestPermissions } from "../test/access";
import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import Antd from "ant-design-vue";
import { createPinia, setActivePinia } from "pinia";
import type { Component } from "vue";
import { afterEach, expect, it, vi } from "vitest";
import { ROLE_PERMISSIONS, type Role } from "@shared/src/role";
import { useAuthStore } from "../stores/auth";
import EquipmentLedgerView from "./EquipmentLedgerView.vue";
import PurchaseRequestView from "./PurchaseRequestView.vue";
import PurchaseOrderView from "./PurchaseOrderView.vue";
import TodoView from "./TodoView.vue";
import ApprovalView from "./ApprovalView.vue";

const wrappers: VueWrapper[] = [];

function mountFor(component: Component, role: Role) {
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().user = { userId: "u-test", username: role, role, businessUserId: 4 };
  grantTestPermissions(ROLE_PERMISSIONS[role]);
  const wrapper = mount(component, {
    attachTo: document.body,
    global: { plugins: [pinia, Antd], stubs: { teleport: true } },
  });
  wrappers.push(wrapper);
  return wrapper;
}

function apiResponse(data: unknown) {
  return Promise.resolve(Response.json({ code: 200, data }));
}

function page(records: unknown[]) {
  return { current: 1, size: 10, total: records.length, pages: 1, records };
}

function button(wrapper: VueWrapper, label: string) {
  const normalized = label.replace(/\s+/g, "");
  const match = wrapper.findAll("button").find((element) => element.text().replace(/\s+/g, "") === normalized);
  expect(match, `应显示「${label}」按钮`).toBeDefined();
  return match!;
}

it("多角色账号的审批与转单按钮分别遵循目标楼栋，撤销后立即收起", async () => {
  const records = [
    { id: 1, requestNo: "A-PENDING", status: 10, targetLocationId: 11 },
    { id: 2, requestNo: "B-PENDING", status: 10, targetLocationId: 22 },
    { id: 3, requestNo: "A-APPROVED", status: 20, targetLocationId: 11 },
    { id: 4, requestNo: "B-APPROVED", status: 20, targetLocationId: 22 },
  ].map((row) => ({ ...row, modelId: 1, modelName: "灭火器", quantity: 1, reason: 2 }));
  vi.stubGlobal("fetch", vi.fn((url: string) => {
    if (url.startsWith("/api/purchase-requests/page?")) return apiResponse(page(records));
    if (url.startsWith("/api/suppliers/page?")) return apiResponse(page([]));
    throw new Error(`意外请求 ${url}`);
  }));
  const pinia = createPinia();
  setActivePinia(pinia);
  const auth = useAuthStore();
  auth.user = { userId: "u-test", username: "跨部门账号", role: "inspector", businessUserId: 4 };
  auth.access = {
    roles: [{ key: "reviewer", name: "审批人" }, { key: "converter", name: "采购转单人" }],
    permissions: ["request.view", "request.approve", "request.convert"],
    scopes: {
      "request.view": { restricted: true, locationIds: [11, 22] },
      "request.approve": { restricted: true, locationIds: [22] },
      "request.convert": { restricted: true, locationIds: [11] },
    },
    platformAdmin: false,
  };
  const wrapper = mount(ApprovalView, {
    attachTo: document.body,
    global: { plugins: [pinia, Antd], stubs: { teleport: true } },
  });
  wrappers.push(wrapper);
  await flushPromises();
  const row = (number: string) => wrapper.findAll("tbody tr").find((element) => element.text().includes(number))!;
  expect(row("A-PENDING").text()).not.toContain("通过");
  expect(row("B-PENDING").text()).toContain("通过");
  expect(row("A-APPROVED").text()).toContain("转采购单");
  expect(row("B-APPROVED").text()).not.toContain("转采购单");
  auth.access.permissions = ["request.view"];
  await flushPromises();
  expect(wrapper.findAll("tbody button")).toHaveLength(0);
});

it("跨楼栋待办只显示有对应操作权限的行按钮", async () => {
  const rows = [
    { id: 1, itemId: 31, equipmentNo: "A-INSPECTION", todoType: "INSPECTION", locationId: 11, status: 0, priority: 2 },
    { id: 2, itemId: 32, equipmentNo: "B-INSPECTION", todoType: "INSPECTION", locationId: 22, status: 0, priority: 2 },
    { id: 3, itemId: 33, equipmentNo: "A-MAINTENANCE", todoType: "MAINTENANCE", locationId: 11, status: 0, priority: 2 },
    { id: 4, itemId: 34, equipmentNo: "B-MAINTENANCE", todoType: "MAINTENANCE", locationId: 22, status: 0, priority: 2 },
  ];
  vi.stubGlobal("fetch", vi.fn((url: string) => {
    if (url.startsWith("/api/todos/page?")) return apiResponse(page(rows));
    if (url === "/api/todos/count") return apiResponse({ pending: rows.length });
    throw new Error(`意外请求 ${url}`);
  }));
  const pinia = createPinia();
  setActivePinia(pinia);
  const auth = useAuthStore();
  auth.user = { userId: "u-test", username: "跨部门账号", role: "inspector", businessUserId: 4 };
  auth.access = {
    roles: [{ key: "inspector", name: "巡检员" }],
    permissions: ["todo.view", "inspection.submit", "todo.handle"],
    scopes: {
      "todo.view": { restricted: true, locationIds: [11, 22] },
      "inspection.submit": { restricted: true, locationIds: [22] },
      "todo.handle": { restricted: true, locationIds: [11] },
    },
    platformAdmin: false,
  };
  const wrapper = mount(TodoView, { attachTo: document.body,
    global: { plugins: [pinia, Antd], stubs: { teleport: true } } });
  wrappers.push(wrapper);
  await flushPromises();
  const row = (number: string) => wrapper.findAll("tbody tr").find((entry) => entry.text().includes(number))!;
  const action = (number: string) => row(number).findAll("button").map((entry) => entry.text());
  expect(action("A-INSPECTION")).not.toContain("记录巡检");
  expect(action("B-INSPECTION")).toContain("记录巡检");
  expect(action("A-MAINTENANCE")).toContain("处理");
  expect(action("B-MAINTENANCE")).not.toContain("处理");
});

it("采购单仅在目标点位获准收货时显示入库表单", async () => {
  const orders = [
    { id: 1, orderNumber: "A-ORDER", requestId: 1, targetLocationId: 11, status: 30 },
    { id: 2, orderNumber: "B-ORDER", requestId: 2, targetLocationId: 22, status: 30 },
  ];
  vi.stubGlobal("fetch", vi.fn((url: string) => {
    if (url.startsWith("/api/purchase-orders/page?")) return apiResponse(page(orders));
    if (url === "/api/equipment-models/list") return apiResponse([{ id: 1, name: "灭火器" }]);
    if (url.startsWith("/api/suppliers/page?")) return apiResponse(page([]));
    if (url.endsWith("/lines")) return apiResponse([{ id: 7, modelId: 1, quantity: 1, inboundQuantity: 0 }]);
    throw new Error(`意外请求 ${url}`);
  }));
  const pinia = createPinia();
  setActivePinia(pinia);
  const auth = useAuthStore();
  auth.user = { userId: "u-test", username: "跨部门账号", role: "purchaser", businessUserId: 4 };
  auth.access = {
    roles: [{ key: "receiver", name: "收货人" }],
    permissions: ["order.view", "order.receive"],
    scopes: {
      "order.view": { restricted: true, locationIds: [11, 22] },
      "order.receive": { restricted: true, locationIds: [22] },
    },
    platformAdmin: false,
  };
  const wrapper = mount(PurchaseOrderView, { attachTo: document.body,
    global: { plugins: [pinia, Antd], stubs: { teleport: true } } });
  wrappers.push(wrapper);
  await flushPromises();
  const row = (number: string) => wrapper.findAll("tbody tr").find((entry) => entry.text().includes(number))!;
  await row("A-ORDER").find("button").trigger("click");
  await flushPromises();
  expect(wrapper.findAll("button").some((entry) => entry.text() === "确认入库")).toBe(false);
  await button(wrapper, "关闭").trigger("click");
  await flushPromises();
  await row("B-ORDER").find("button").trigger("click");
  await flushPromises();
  expect(wrapper.findAll("button").some((entry) => entry.text() === "确认入库")).toBe(true);
});

afterEach(() => {
  while (wrappers.length) wrappers.pop()?.unmount();
  vi.unstubAllGlobals();
});

it("巡检员从待办提交异常巡检时填写原因，由服务端闭合待办", async () => {
  const todo = { id: 9, itemId: 31, todoType: "INSPECTION", status: 0, priority: 2, equipmentNo: "FE-2026-0031" };
  let submitted = false;
  const fetcher = vi.fn((url: string) => {
    if (url.startsWith("/api/todos/page?")) return apiResponse(page(submitted ? [] : [todo]));
    if (url === "/api/todos/count") return apiResponse({ pending: Number(!submitted) });
    if (url === "/api/inspections/create") {
      submitted = true;
      return apiResponse({ id: 12 });
    }
    if (url === "/api/equipment-items/get/31") return apiResponse({ item: { ...todo, status: 50 }, events: [] });
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);

  const wrapper = mountFor(TodoView, "inspector");
  await flushPromises();
  await button(wrapper, "记录巡检").trigger("click");
  await wrapper.get('input[type="radio"][value="2"]').setValue(true);
  expect(button(wrapper, "提交巡检").attributes("disabled")).toBeDefined();
  await wrapper.get("textarea").setValue("压力表指示异常");
  await button(wrapper, "提交巡检").trigger("click");
  await flushPromises();

  expect(fetcher).toHaveBeenCalledWith("/api/inspections/create", expect.objectContaining({
    method: "POST",
    body: JSON.stringify({ itemId: 31, todoId: 9, result: 2, anomalyDesc: "压力表指示异常" }),
  }));
  expect(fetcher.mock.calls.some(([url]) => url.includes("/handle"))).toBe(false);
  expect(wrapper.text()).toContain("待处理 0 条");
});

it("采购员在采购单明细填写实际生产日期后确认入库并看到生成的编号", async () => {
  const order = { id: 2, orderNumber: "PO-002", status: 30, supplierId: 1 };
  let received = false;
  const fetcher = vi.fn((url: string, _options?: RequestInit) => {
    if (url.startsWith("/api/purchase-orders/page?")) return apiResponse(page(received ? [] : [order]));
    if (url === "/api/purchase-orders/2/lines") return apiResponse([
      { id: 7, modelId: 1, quantity: 2, inboundQuantity: received ? 2 : 0 },
    ]);
    if (url === "/api/equipment-models/list") return apiResponse([{ id: 1, name: "手提式干粉灭火器" }]);
    if (url.startsWith("/api/suppliers/page?")) return apiResponse(page([{ id: 1, name: "示例供应商" }]));
    if (url === "/api/purchase-orders/2/receive") {
      received = true;
      return apiResponse({
        orderNumber: "PO-002",
        status: 40,
        generated: 2,
        rejected: 0,
        receiptId: 13,
        equipmentNumbers: ["FE-2026-0001", "FE-2026-0002"],
      });
    }
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);

  const wrapper = mountFor(PurchaseOrderView, "purchaser");
  await flushPromises();
  await button(wrapper, "查看明细").trigger("click");
  await flushPromises();
  expect(wrapper.text()).toContain("手提式干粉灭火器");
  expect(button(wrapper, "确认入库").attributes("disabled")).toBeDefined();
  await wrapper.get('input[type="date"]').setValue("2025-10-13");
  await button(wrapper, "确认入库").trigger("click");
  await flushPromises();

  const request = fetcher.mock.calls.find(([url]) => url === "/api/purchase-orders/2/receive");
  expect(request?.[1]?.method).toBe("POST");
  expect(JSON.parse(String(request?.[1]?.body))).toEqual({
    receiptKey: expect.any(String),
    batches: [{ lineId: 7, producedAt: "2025-10-13", acceptedQuantity: 2, rejectedQuantity: 0 }],
  });
  expect(wrapper.text()).toContain("FE-2026-0001");
  expect(wrapper.text()).toContain("FE-2026-0002");
});

it("器材处置菜单选择动作后打开对应表单并提交维保原因", async () => {
  const item = {
    id: 31,
    equipmentNo: "FE-2026-0031",
    modelId: 1,
    modelName: "手提式干粉灭火器",
    locationId: 2,
    locationName: "一层东侧",
    status: 30,
    riskLevel: "over",
    daysToDue: -2,
    allowedActions: ["startMaintenance"],
  };
  const fetcher = vi.fn((url: string) => {
    if (url.startsWith("/api/equipment-items/page?")) return apiResponse(page([item]));
    if (url === "/api/equipment-models/list") return apiResponse([{ id: 1, name: item.modelName }]);
    if (url === "/api/locations/list") return apiResponse([{ id: 2, name: item.locationName }]);
    if (url === "/api/equipment-items/31/maintenance/start") return apiResponse(item);
    if (url === "/api/todos/count") return apiResponse({ pending: 0 });
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);

  const wrapper = mountFor(EquipmentLedgerView, "safety_officer");
  await flushPromises();
  expect(wrapper.get("tbody tr.row-risk").attributes("data-risk")).toBe("over");
  await button(wrapper, "处置").trigger("click");
  await flushPromises();
  const menu = wrapper.findAllComponents({ name: "AMenu" })[0];
  expect(menu).toBeDefined();
  menu!.vm.$emit("click", { key: "startMaintenance" });
  await flushPromises();

  expect(wrapper.text()).toContain("送维保");
  expect(wrapper.text()).toContain("FE-2026-0031");
  await wrapper.get("textarea").setValue("喷头堵塞，需要清洗");
  await button(wrapper, "确认").trigger("click");
  await flushPromises();

  expect(fetcher).toHaveBeenCalledWith("/api/equipment-items/31/maintenance/start", expect.objectContaining({
    method: "POST",
    body: JSON.stringify({ reason: "喷头堵塞，需要清洗" }),
  }));
});

it("采购申请表单显示默认申请原因的业务文案", async () => {
  const fetcher = vi.fn((url: string) => {
    if (url.startsWith("/api/purchase-requests/page?")) return apiResponse(page([]));
    if (url === "/api/equipment-models/list") return apiResponse([{ id: 1, name: "手提式干粉灭火器" }]);
    if (url === "/api/locations/list") return apiResponse([{ id: 2, name: "一层东侧" }]);
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);

  const wrapper = mountFor(PurchaseRequestView, "safety_officer");
  await flushPromises();
  await button(wrapper, "发起采购申请").trigger("click");
  await flushPromises();

  expect(wrapper.get(".ant-modal-body").text()).toContain("补库");
});

it("检验报告只生成草稿，核对并明确提交后才创建巡检记录", async () => {
  const todo = { id: 2, itemId: 31, todoType: "INSPECTION", status: 0, priority: 2, equipmentNo: "FE-2026-0031" };
  const fetcher = vi.fn((url: string) => {
    if (url.startsWith("/api/todos/page?")) return apiResponse(page([todo]));
    if (url === "/api/todos/count") return apiResponse({ pending: 1 });
    if (url === "/analysis/inspection-draft?equipment_no=FE-2026-0031") {
      return Promise.resolve(Response.json({
        equipment_no: "FE-2026-0031", result: 2, anomaly_desc: "压力表处于红区", evidence: "巡检结论：异常。压力表处于红区",
      }));
    }
    if (url === "/api/inspections/create") return apiResponse({ id: 3 });
    if (url === "/api/equipment-items/get/31") return apiResponse({ item: { ...todo, status: 50 }, events: [] });
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);
  const wrapper = mountFor(TodoView, "inspector");
  await flushPromises();
  await button(wrapper, "记录巡检").trigger("click");
  const fileInput = wrapper.get('input[type="file"]');
  Object.defineProperty(fileInput.element, "files", {
    value: [new File(["FE-2026-0031"], "inspection.txt", { type: "text/plain" })],
  });
  await fileInput.trigger("change");
  await button(wrapper, "提取报告").trigger("click");
  await flushPromises();

  expect(button(wrapper, "提交巡检").attributes("disabled")).toBeDefined();
  expect(fetcher.mock.calls.some(([url]) => url === "/api/inspections/create")).toBe(false);
  await button(wrapper, "采用草稿").trigger("click");
  expect(wrapper.get("textarea").element.value).toBe("压力表处于红区");
  await button(wrapper, "提交巡检").trigger("click");
  await flushPromises();
  expect(fetcher).toHaveBeenCalledWith("/api/inspections/create", expect.objectContaining({
    method: "POST",
    body: JSON.stringify({ itemId: 31, todoId: 2, result: 2, anomalyDesc: "压力表处于红区", source: "AGENT_DRAFT" }),
  }));
});
