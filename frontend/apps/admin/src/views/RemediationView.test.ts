import { grantTestPermissions } from "../test/access";
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { afterEach, expect, it, vi } from "vitest";
import { createMemoryHistory, createRouter } from "vue-router";
import { useAuthStore } from "../stores/auth";
import RemediationView from "./RemediationView.vue";

afterEach(() => vi.unstubAllGlobals());

it("安全员可从待复验记录提交复验结果，刷新后显示已闭合", async () => {
  let row = {
    id: 15, itemId: 8, equipmentNo: "FE-0008", inspectionId: 36, locationId: 2,
    locationName: "A 栋一层", anomalyDescription: "压力指示异常", reporterName: "巡检员",
    status: "REVIEW", disposition: "MAINTENANCE", assigneeId: 3, assigneeName: "责任人",
    dueDate: "2026-11-29", openedAt: "2026-11-28T14:00:00", closedAt: null,
  } as Record<string, unknown>;
  const respond = (data: unknown) => Promise.resolve(Response.json({ code: 200, data }));
  const fetcher = vi.fn((url: string, config?: RequestInit) => {
    if (url.startsWith("/api/remediations/page?")) {
      return respond({ current: 1, size: 20, total: 1, records: [row] });
    }
    if (url === "/api/remediations/15") {
      return respond({ remediation: row, events: [] });
    }
    if (url === "/api/remediations/15/review") {
      expect(JSON.parse(config?.body as string)).toEqual({ passed: true, note: "现场复验通过" });
      row = { ...row, status: "RESOLVED", closedAt: "2026-11-28T15:00:00" };
      return respond(row);
    }
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: "/remediations", name: "remediations", component: RemediationView }],
  });
  await router.push({ name: "remediations", query: { caseId: "15" } });
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().user = { userId: "u-test", username: "safety01", role: "safety_officer", businessUserId: 4 };
  grantTestPermissions(["remediation.assign", "remediation.work", "remediation.review"]);
  const wrapper = mount(RemediationView, { global: { plugins: [pinia, router] } });
  await flushPromises();

  expect(wrapper.text()).toContain("FE-0008");
  expect(wrapper.text()).toContain("提交复验");
  await wrapper.get('input[name="review-result"][value="pass"]').setValue(true);
  await wrapper.get('form[aria-label="提交复验"] textarea').setValue("现场复验通过");
  await wrapper.get('form[aria-label="提交复验"]').trigger("submit");
  await flushPromises();
  expect(fetcher.mock.calls.some(([path]) => path === "/api/remediations/15/review")).toBe(true);
  expect(wrapper.text()).toContain("已闭合");
  wrapper.unmount();
});
