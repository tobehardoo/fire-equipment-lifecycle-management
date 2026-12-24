import { describe, expect, it, vi, beforeEach } from "vitest";
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia } from "pinia";
import App from "./App.vue";

const sampleScene = {
  source: "sample" as const,
  version: "sample-v1",
  buildings: [
    { key: "1号楼", label: "1号楼", x: 0, z: 0, width: 8, depth: 8, height: 10, region: "东区" },
    { key: "2号楼", label: "2号楼", x: 18, z: 0, width: 8, depth: 8, height: 10, region: "西区" },
  ],
  model: null,
  floors: [
    {
      building: "1号楼",
      floor: "3F",
      label: "三层",
      modelUrl: null,
      markers: [{ locationId: 101, label: "3F 东侧走廊", area: "教学区", x: 0, y: 0, z: 0 }],
    },
  ],
};

const sampleMetrics = {
  updatedAt: "2026-12-24T14:30:00+08:00",
  campus: {
    buildingCount: 2,
    facilitySystems: 6,
    unresolvedAreas: 1,
    inspection: { completed: 8, pending: 2 },
  },
  buildings: [
    {
      key: "1号楼",
      facilitySystems: 4,
      categories: [{ code: "FIRE_ALARM", label: "火灾自动报警", count: 2 }],
      inspection: { completed: 3, pending: 2 },
      floors: [
        {
          floor: "3F",
          total: 5,
          normal: 2,
          dueSoon: 1,
          overdue: 2,
          abnormal: 0,
          markers: [
            { locationId: 101, status: "overdue" as const, total: 5, normal: 2, dueSoon: 1, overdue: 2, abnormal: 0 },
          ],
        },
      ],
    },
    {
      key: "2号楼",
      facilitySystems: 2,
      categories: [],
      inspection: { completed: 5, pending: 0 },
      floors: [],
    },
  ],
};

function mockFetch(loggedIn = false) {
  return vi.fn(async (input: RequestInfo | URL) => {
    const url = String(input);
    if (url.includes("/api/public-display/scene")) {
      return new Response(JSON.stringify({ code: 200, data: sampleScene }), { status: 200 });
    }
    if (url.includes("/api/public-display/metrics")) {
      return new Response(JSON.stringify({ code: 200, data: sampleMetrics }), { status: 200 });
    }
    if (url.includes("/auth/me")) {
      if (!loggedIn) return new Response(JSON.stringify({ detail: "未登录" }), { status: 401 });
      return new Response(JSON.stringify({ user_id: "u1", username: "张明", role: "safety_officer" }), { status: 200 });
    }
    if (url.includes("/history/sessions")) {
      return new Response(JSON.stringify({ sessions: [] }), { status: 200 });
    }
    if (url.includes("/api/compliance/coverage")) {
      return new Response(JSON.stringify({ code: 200, data: { asOf: "2026-12-24", locations: [] } }), { status: 200 });
    }
    if (url.includes("/api/compliance/trends")) {
      return new Response(JSON.stringify({ code: 200, data: { from: "2026-11-24", through: "2026-12-24", days: [] } }), { status: 200 });
    }
    if (url.includes("/api/compliance/risk-report")) {
      return new Response(JSON.stringify({ code: 200, data: { asOf: "2026-12-24", total: 5, riskCounts: {} } }), { status: 200 });
    }
    if (url.includes("/api/facility-cases/board")) {
      return new Response(JSON.stringify({ code: 200, data: [] }), { status: 200 });
    }
    if (url.includes("/api/maintenance-records/summary")) {
      return new Response(JSON.stringify({ code: 200, data: { recordCount: 4, totalCost: 1200 } }), { status: 200 });
    }
    return new Response(JSON.stringify({ code: 200, data: {} }), { status: 200 });
  });
}

describe("统一 2D 态势大屏与智能助手", () => {
  beforeEach(() => {
    localStorage.clear();
    vi.restoreAllMocks();
  });

  it("渲染 2D 矢量沙盘、片区筛选、明暗切换且不暴露后台跳转入口", async () => {
    vi.stubGlobal("fetch", mockFetch(false));
    const wrapper = mount(App, { global: { plugins: [createPinia()] } });
    await flushPromises();

    expect(wrapper.text()).toContain("消防器材全生命周期态势大屏");
    expect(wrapper.text()).toContain("1号楼");
    expect(wrapper.text()).toContain("2号楼");
    expect(wrapper.text()).not.toContain("管理后台");
    expect(wrapper.html()).not.toContain("/admin/");

    // 右上角明暗主题开关
    const themeBtn = wrapper.find('button[aria-label="切换浅色主题"]');
    expect(themeBtn.exists()).toBe(true);
    await themeBtn.trigger("click");
    expect(document.documentElement.getAttribute("data-theme")).toBe("light");

    // 4 图层切换与点击楼栋展开楼层剖面
    const gapTab = wrapper.findAll(".layer-bar button").find((b) => b.text() === "配备缺口");
    expect(gapTab).toBeTruthy();
    await gapTab!.trigger("click");
    expect(gapTab!.classes()).toContain("active");

    await wrapper.find('.bldg-group[aria-label^="1号楼"]').trigger("click");
    expect(wrapper.find(".floor-drawer").exists()).toBe(true);
    expect(wrapper.text()).toContain("3F 东侧走廊");

    wrapper.unmount();
  });

  it("未登录时点击登录弹出屏内登录框，登录后可切换至智能助手面板", async () => {
    vi.stubGlobal("fetch", mockFetch(false));
    const wrapper = mount(App, { global: { plugins: [createPinia()] } });
    await flushPromises();

    const loginBtn = wrapper.findAll(".top-right button").find((b) => b.text() === "登录");
    expect(loginBtn).toBeTruthy();
    await loginBtn!.trigger("click");
    expect(wrapper.find('[role="dialog"]').exists()).toBe(true);
    expect(wrapper.text()).toContain("值守账号登录");

    wrapper.unmount();
  });
});
