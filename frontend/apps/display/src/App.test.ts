import { flushPromises, mount } from "@vue/test-utils";
import { afterEach, expect, it, vi } from "vitest";
import App from "./App.vue";
import * as api from "./api";

vi.mock("./CampusScene.vue", () => ({
  default: {
    props: ["buildings", "selectedKey", "overlayMode", "buildingOverlays", "hasFacilityFilter"],
    template: '<button data-test="scene-building" :data-overlay="overlayMode" :data-filtered="String(hasFacilityFilter)" @click="$emit(\'select\', \'甲楼\')">在场景中选择甲楼</button>',
  },
}));
vi.mock("./PublishedScene.vue", () => ({
  default: {
    props: ["model", "selectedKey", "overlayMode", "buildingOverlays", "hasFacilityFilter"],
    template: '<button data-test="published-building" :data-overlay="overlayMode" @click="$emit(\'select\', \'甲楼\')">在模型中选择甲楼</button>',
  },
}));
vi.mock("./FloorScene.vue", () => ({
  default: {
    props: ["floor", "statuses", "selectedLocationId", "facilityFilter"],
    template: '<button data-test="floor-scene" :data-filter="(facilityFilter || []).join(\',\')" @click="$emit(\'selectMarker\', 101)">{{ floor.building }}-{{ floor.floor }}</button>',
  },
}));
vi.mock("./api", () => ({ getScene: vi.fn(), getMetrics: vi.fn() }));

const sampleScene: api.DisplayScene = {
  source: "sample",
  version: "sample-v1",
  buildings: [
    { key: "甲楼", label: "甲楼", x: -9, z: 0, width: 8, depth: 8, height: 16, region: "东片区" },
    { key: "乙楼", label: "乙楼", x: 9, z: 0, width: 8, depth: 8, height: 12, region: "西片区" },
  ],
  model: null,
};

const sampleMetrics: api.DisplayMetrics = {
  updatedAt: "2026-12-03T10:00:00+08:00",
  campus: { buildingCount: 2, facilitySystems: 3, unresolvedAreas: 1, inspection: { completed: 1, pending: 1 } },
  buildings: [
    {
      key: "甲楼",
      facilitySystems: 2,
      categories: [{ code: "fire_alarm", label: "火灾自动报警", count: 2 }],
      inspection: { completed: 0, pending: 1 },
    },
    {
      key: "乙楼",
      facilitySystems: 1,
      categories: [{ code: "other", label: "其他设施", count: 1 }],
      inspection: { completed: 1, pending: 0 },
    },
  ],
};

function railButton(view: ReturnType<typeof mount>, label: string) {
  return view.findAll("button.rail-btn").find((button) => button.text().includes(label))!;
}

afterEach(() => vi.resetAllMocks());

it("uses public summaries for 3D building selection and keeps last data visible on refresh failure", async () => {
  vi.mocked(api.getScene).mockResolvedValue(sampleScene);
  vi.mocked(api.getMetrics).mockResolvedValueOnce(sampleMetrics).mockRejectedValueOnce(new Error("网络中断"));
  const view = mount(App);
  try {
    await flushPromises();
    expect(view.text()).toContain("未解除影响区域");
    expect(view.text()).toContain("1处");
    await vi.waitFor(() => expect(view.find('[data-test="scene-building"]').exists()).toBe(true));
    // Clicking building in 3D auto-opens left drawer with building metrics
    await view.get('[data-test="scene-building"]').trigger("click");
    expect(view.find(".detail-panel").exists()).toBe(true);
    expect(view.text()).toContain("火灾自动报警");
    expect(view.text()).toContain("待巡检 1 项");
    const refresh = view.findAll("button").find((button) => button.text().includes("刷新数据"));
    await refresh?.trigger("click");
    await flushPromises();
    expect(view.get('[role="alert"]').text()).toContain("上次成功获取的结果");
    expect(view.text()).toContain("火灾自动报警");
  } finally {
    view.unmount();
  }
});

it("shows a clear empty state when no buildings exist", async () => {
  vi.mocked(api.getScene).mockResolvedValue({ source: "sample", version: "sample-v1", buildings: [], model: null });
  vi.mocked(api.getMetrics).mockResolvedValue({ ...sampleMetrics, campus: { ...sampleMetrics.campus, buildingCount: 0 } });
  const view = mount(App);
  try {
    await flushPromises();
    expect(view.text()).toContain("尚无已登记楼栋");
  } finally {
    view.unmount();
  }
});

it("uses the published model renderer and preserves building selection", async () => {
  vi.mocked(api.getScene).mockResolvedValue({
    ...sampleScene,
    source: "published",
    version: "release-7",
    model: {
      sceneType: "campus",
      modelUrl: "/api/public-display/model?publicationId=7",
      bindings: [{ building: "甲楼", nodeIndex: 0, x: -9, y: 0, z: 0, rotationY: 0, scale: 1 }],
    },
  });
  vi.mocked(api.getMetrics).mockResolvedValue(sampleMetrics);
  const view = mount(App);
  try {
    await flushPromises();
    expect(view.text()).toContain("已发布模型");
    expect(view.find('[data-test="scene-building"]').exists()).toBe(false);
    await vi.waitFor(() => expect(view.find('[data-test="published-building"]').exists()).toBe(true));
    await view.get('[data-test="published-building"]').trigger("click");
    expect(view.text()).toContain("火灾自动报警");
  } finally {
    view.unmount();
  }
});

it("keeps a scene failure visible even when metrics succeed, then recovers on retry", async () => {
  vi.mocked(api.getScene).mockRejectedValueOnce(new Error("场景连接失败")).mockResolvedValueOnce(sampleScene);
  vi.mocked(api.getMetrics).mockResolvedValue(sampleMetrics);
  const view = mount(App);
  try {
    await flushPromises();
    expect(view.get('[role="alert"]').text()).toContain("场景连接失败");
    expect(view.text()).not.toContain("楼栋索引");
    const refresh = view.findAll("button").find((button) => button.text().includes("刷新数据"));
    await refresh?.trigger("click");
    await flushPromises();
    expect(view.find('[role="alert"]').exists()).toBe(false);
    expect(view.text()).toContain("楼栋索引");
  } finally {
    view.unmount();
  }
});

it("does not report campus totals as building data while the metrics snapshot is behind", async () => {
  vi.mocked(api.getScene).mockResolvedValue(sampleScene);
  vi.mocked(api.getMetrics)
    .mockResolvedValueOnce({ ...sampleMetrics, buildings: [sampleMetrics.buildings[0]] })
    .mockResolvedValueOnce(sampleMetrics);
  const view = mount(App);
  try {
    await flushPromises();
    await railButton(view, "楼栋索引").trigger("click");
    const second = view.findAll("button.building-button")[1];
    expect(second.text()).toContain("数据待同步");
    await second.trigger("click");
    const detail = view.get(".detail-panel");
    expect(detail.text()).toContain("乙楼");
    expect(detail.text()).toContain("楼栋数据待同步");
    expect(detail.text()).not.toContain("今日巡检进度");
    expect(detail.text()).not.toContain("3 套");
    await view.findAll("button").find((button) => button.text().includes("刷新数据"))!.trigger("click");
    await flushPromises();
    expect(detail.text()).toContain("今日巡检进度");
    expect(detail.text()).toContain("100%");
    expect(detail.text()).toContain("其他设施");
    expect(detail.text()).not.toContain("楼栋数据待同步");
  } finally {
    view.unmount();
  }
});

it("does not replace newer results with an older response from the same endpoint", async () => {
  let resolveOlderMetrics!: (data: api.DisplayMetrics) => void;
  let resolveOlderScene!: (data: api.DisplayScene) => void;
  vi.mocked(api.getScene)
    .mockResolvedValueOnce(sampleScene)
    .mockImplementationOnce(() => new Promise((resolve) => { resolveOlderScene = resolve; }))
    .mockResolvedValueOnce({ ...sampleScene, version: "sample-new" });
  vi.mocked(api.getMetrics)
    .mockResolvedValueOnce(sampleMetrics)
    .mockImplementationOnce(() => new Promise((resolve) => { resolveOlderMetrics = resolve; }))
    .mockResolvedValueOnce({ ...sampleMetrics, campus: { ...sampleMetrics.campus, facilitySystems: 9 } });
  const view = mount(App);
  try {
    await flushPromises();
    const refresh = view.findAll("button").find((button) => button.text().includes("刷新数据"))!;
    await refresh.trigger("click");
    await refresh.trigger("click");
    await flushPromises();
    await railButton(view, "楼栋索引").trigger("click");
    const detail = view.get(".detail-panel");
    expect(view.text()).toContain("sample-new");
    expect(detail.text()).toContain("9 套");
    resolveOlderScene({ ...sampleScene, version: "sample-old" });
    resolveOlderMetrics(sampleMetrics);
    await flushPromises();
    expect(view.text()).toContain("sample-new");
    expect(detail.text()).toContain("9 套");
  } finally {
    view.unmount();
  }
});

it("supports mutually exclusive risk/inspection overlays and additive facility filtering across campus and floor", async () => {
  vi.mocked(api.getScene).mockResolvedValue({
    ...sampleScene,
    source: "published",
    version: "release-10",
    model: {
      sceneType: "campus",
      modelUrl: "/api/public-display/model?publicationId=10",
      bindings: [{ building: "甲楼", nodeIndex: 0, x: -9, y: 0, z: 0, rotationY: 0, scale: 1 }],
    },
    floors: [
      {
        building: "甲楼",
        floor: "1F",
        label: "一层",
        modelUrl: "/api/public-display/floor-model?publicationId=10&building=%E7%94%B2%E6%A5%BC&floor=1F",
        markers: [
          { locationId: 101, label: "东门消火栓", area: "东区", x: 1, y: 0, z: 2 },
          { locationId: 103, label: "西门警铃", area: "西区", x: -1, y: 0, z: 1 },
        ],
      },
    ],
  });
  vi.mocked(api.getMetrics).mockResolvedValue({
    ...sampleMetrics,
    buildings: [
      {
        ...sampleMetrics.buildings[0],
        floors: [
          {
            floor: "1F",
            total: 3,
            normal: 2,
            dueSoon: 0,
            overdue: 1,
            abnormal: 0,
            markers: [
              { locationId: 101, status: "overdue", total: 2, normal: 1, dueSoon: 0, overdue: 1, abnormal: 0, facilityCategories: ["hydrant"] },
              { locationId: 103, status: "normal", total: 1, normal: 1, dueSoon: 0, overdue: 0, abnormal: 0, facilityCategories: ["fire_alarm"] },
            ],
          },
        ],
      },
      sampleMetrics.buildings[1],
    ],
  });
  const view = mount(App);
  try {
    await flushPromises();
    await vi.waitFor(() => expect(view.find('[data-test="published-building"]').exists()).toBe(true));

    // Toggle risk overlay -> verifies SVG ring chart & risk breakdown
    await railButton(view, "风险着色").trigger("click");
    expect(view.get('[data-test="published-building"]').attributes("data-overlay")).toBe("risk");
    expect(view.text()).toContain("风险着色态势");
    expect(view.find('.ring-chart[aria-label*="园区点位风险分布"]').exists()).toBe(true);

    // Switching to inspection overlay replaces risk (mutually exclusive) & shows inspection ring chart
    await railButton(view, "巡检进度").trigger("click");
    expect(view.get('[data-test="published-building"]').attributes("data-overlay")).toBe("inspection");
    expect(view.text()).toContain("待检楼栋");
    expect(view.find('.ring-chart[aria-label*="今日巡检完成率"]').exists()).toBe(true);

    // Open facility filter and select 火灾自动报警
    await railButton(view, "设施筛选").trigger("click");
    const alarmChip = view.findAll("button.filter-chip").find((b) => b.text().includes("火灾自动报警"))!;
    await alarmChip.trigger("click");
    expect(view.text()).toContain("设施：火灾自动报警 ×");

    // Drill into 甲楼 -> 1F and verify marker filtering + bidirectional marker click
    await view.get('[data-test="published-building"]').trigger("click");
    await railButton(view, "楼层下钻").trigger("click");
    const floorBtn = view.findAll("button.floor-pill").find((b) => b.text().includes("一层"))!;
    await floorBtn.trigger("click");
    await vi.waitFor(() => expect(view.find('[data-test="floor-scene"]').exists()).toBe(true));
    expect(view.get('[data-test="floor-scene"]').attributes("data-filter")).toBe("fire_alarm");
    expect(view.text()).toContain("西门警铃");
    expect(view.text()).not.toContain("东门消火栓");

    // Clicking marker in 3D opens popover
    await view.get('[data-test="floor-scene"]').trigger("click");
    expect(view.find(".marker-popover").exists()).toBe(true);
    expect(view.get(".marker-popover").text()).toContain("东门消火栓");

    // Return to building & campus overview
    const backBuilding = view.findAll("button").find((b) => b.text().includes("返回楼栋全景"))!;
    await backBuilding.trigger("click");
    expect(view.find('[data-test="floor-scene"]').exists()).toBe(false);
    expect(view.find('[data-test="published-building"]').exists()).toBe(true);
  } finally {
    view.unmount();
  }
});

it("supports building search, quick status filter, tour banner, and Escape/Space keyboard shortcuts", async () => {
  vi.useFakeTimers();
  vi.mocked(api.getScene).mockResolvedValue(sampleScene);
  vi.mocked(api.getMetrics).mockResolvedValue(sampleMetrics);
  const view = mount(App);
  try {
    await flushPromises();
    // Advance 10s so autoTour selects 甲楼 while drawers are closed -> tour banner appears
    await vi.advanceTimersByTimeAsync(10_000);
    expect(view.find(".tour-banner").exists()).toBe(true);
    expect(view.get(".tour-banner").text()).toContain("甲楼");
    expect(view.get(".tour-banner").text()).toContain("东片区");

    // Open left drawer -> tour banner hides to avoid clutter
    await railButton(view, "楼栋索引").trigger("click");
    expect(view.find(".tour-banner").exists()).toBe(false);

    // Search filter narrows building list to 乙楼
    const search = view.get('input[type="search"]');
    await search.setValue("乙楼");
    expect(view.findAll("button.building-button")).toHaveLength(1);
    expect(view.find("button.building-button").text()).toContain("乙楼");

    // Clear search and test quick filter "待巡检" -> only 甲楼 has pending=1
    await search.setValue("");
    const pendingBtn = view.findAll("button.quick-pill").find((b) => b.text().includes("待巡检"))!;
    await pendingBtn.trigger("click");
    expect(view.findAll("button.building-button")).toHaveLength(1);
    expect(view.find("button.building-button").text()).toContain("甲楼");

    // Escape closes open drawer first, second Escape returns to campus overview
    window.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape" }));
    await flushPromises();
    expect(view.find(".detail-panel").exists()).toBe(false);

    // Space toggles autoTour off
    window.dispatchEvent(new KeyboardEvent("keydown", { key: " ", code: "Space" }));
    await flushPromises();
    expect(view.text()).toContain("开始轮播");
  } finally {
    view.unmount();
    vi.useRealTimers();
  }
});
