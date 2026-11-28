import { flushPromises, mount, type VueWrapper } from "@vue/test-utils";
import ElementPlus from "element-plus";
import { createPinia, setActivePinia } from "pinia";
import type { Component } from "vue";
import { afterEach, expect, it, vi } from "vitest";
import type { Role } from "@shared/src/role";
import { useAuthStore } from "../stores/auth";
import PurchaseOrderView from "./PurchaseOrderView.vue";
import TodoView from "./TodoView.vue";

const wrappers: VueWrapper[] = [];

function mountFor(component: Component, role: Role) {
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().user = { userId: "u-test", username: role, role, businessUserId: 4 };
  const wrapper = mount(component, { attachTo: document.body, global: { plugins: [pinia, ElementPlus] } });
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
  const match = wrapper.findAll("button").find((element) => element.text() === label);
  expect(match, `应显示「${label}」按钮`).toBeDefined();
  return match!;
}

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
