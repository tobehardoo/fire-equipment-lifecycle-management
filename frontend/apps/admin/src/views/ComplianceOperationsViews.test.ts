import { grantTestPermissions } from "../test/access";
import { flushPromises, mount, RouterLinkStub } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { afterEach, expect, it, vi } from "vitest";
import { useAuthStore } from "../stores/auth";
import CoverageView from "./CoverageView.vue";
import ComplianceTrendsView from "./ComplianceTrendsView.vue";

const respond = (data: unknown) => Promise.resolve(Response.json({ code: 200, data }));

afterEach(() => vi.unstubAllGlobals());

it("空点位也显示配备缺口，筛选后仅保留缺口点位", async () => {
  const fetcher = vi.fn(() => respond({
    asOf: "2026-11-28",
    categories: [{ code: "FIRE_EXTINGUISHER", label: "灭火器" }],
    locations: [
      {
        locationId: 4, locationCode: "A1", locationName: "一楼大堂", gapCount: 2, gapDays: 3,
        requirements: [{ category: "FIRE_EXTINGUISHER", requiredCount: 2, availableCount: 0, gapCount: 2 }],
      },
      { locationId: 5, locationCode: "A2", locationName: "二楼大堂", gapCount: 0, gapDays: 0, requirements: [] },
    ],
  }));
  vi.stubGlobal("fetch", fetcher);
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().user = { userId: "u-test", username: "safety01", role: "safety_officer", businessUserId: 4 };
  grantTestPermissions(["equipment.dispose", "request.create", "dashboard.view"]);
  const wrapper = mount(CoverageView, { global: { plugins: [pinia], stubs: { RouterLink: RouterLinkStub } } });
  try {
    await flushPromises();
    expect(wrapper.text()).toContain("一楼大堂");
    expect(wrapper.text()).toContain("二楼大堂");
    expect(wrapper.text()).toContain("缺口连续观测 3 天");
    expect(wrapper.text()).toContain("拟采购申请");
    expect(wrapper.findAll("tbody tr > *").map((cell) => cell.text()))
      .toEqual(["灭火器", "2", "0", "2", "拟采购申请"]);
    await wrapper.get('input[type="checkbox"]').setValue(true);
    expect(wrapper.text()).not.toContain("二楼大堂");
  } finally {
    wrapper.unmount();
  }
});

it("首次使用时显示尚未采集，后续以实际快照和到期待办数呈现巡检率", async () => {
  const fetcher = vi.fn((url: string) => {
    if (url === "/api/locations/list") return respond([{ id: 4, name: "一楼大堂" }]);
    return respond({
      from: "2026-11-22", through: "2026-11-28",
      days: url.includes("locationId=4") ? [{
        date: "2026-11-26", capturedLocations: 1, inspectionsDue: 4, inspectionsOnTime: 3,
        overdueRemediations: 1, gapCount: 2,
      }] : [],
    });
  });
  vi.stubGlobal("fetch", fetcher);
  const wrapper = mount(ComplianceTrendsView);
  try {
    await flushPromises();
    expect(wrapper.text()).toContain("当前范围尚无快照");
    expect(wrapper.find("table").exists()).toBe(false);
    await wrapper.get("select").setValue("4");
    await flushPromises();
    expect(wrapper.text()).toContain("已采集 1 天");
    expect(wrapper.get("tbody").text()).toContain("75%");
    expect(wrapper.get("progress").attributes()).toMatchObject({ max: "4", value: "3" });
  } finally {
    wrapper.unmount();
  }
});
