import { grantTestPermissions } from "../test/access";
import { flushPromises, mount, RouterLinkStub } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { afterEach, expect, it, vi } from "vitest";
import { useAuthStore } from "../stores/auth";
import CoverageView from "./CoverageView.vue";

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
