import { flushPromises, mount } from "@vue/test-utils";
import ElementPlus from "element-plus";
import { afterEach, expect, it, vi } from "vitest";
import DashboardView from "./DashboardView.vue";

const detail = { id: 31, equipmentNo: "FE-2026-0031", status: 30, riskLevel: "over", daysToDue: -2 };

function makeReport(records: unknown[]) {
  return {
    asOf: "2026-11-21",
    scope: {},
    total: 4,
    riskCounts: { over: 1, ok: 2, aged: 0, noloc: 0, soon: 1 },
    dueWindows: { 7: 1, 15: 0, 30: 0 },
    locations: [],
    items: { current: 1, size: 10, total: records.length, pages: 1, records },
  };
}

function apiResponse(data: unknown) {
  return Promise.resolve(Response.json({ code: 200, data }));
}

afterEach(() => vi.unstubAllGlobals());

it("从看板筛选超期器材并打开该器材的履历", async () => {
  const fetcher = vi.fn((url: string) => {
    if (url.startsWith("/api/compliance/risk-report?")) {
      return apiResponse(makeReport(url.includes("riskLevel=over") ? [detail] : []));
    }
    if (url === "/api/equipment-models/list" || url === "/api/locations/list") return apiResponse([]);
    if (url === "/api/equipment-items/get/31") return apiResponse({ item: detail, events: [] });
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);
  const wrapper = mount(DashboardView, { attachTo: document.body, global: { plugins: [ElementPlus] } });
  try {
    await flushPromises();
    expect(wrapper.text()).toContain("2026-11-21");
    await wrapper.get('button[data-risk-filter="over"]').trigger("click");
    await flushPromises();
    expect(fetcher.mock.calls.some(([url]) => url.includes("riskLevel=over"))).toBe(true);
    await wrapper.get('button[data-equipment-id="31"]').trigger("click");
    await flushPromises();
    expect(fetcher.mock.calls.some(([url]) => url === "/api/equipment-items/get/31")).toBe(true);
  } finally {
    wrapper.unmount();
  }
});
