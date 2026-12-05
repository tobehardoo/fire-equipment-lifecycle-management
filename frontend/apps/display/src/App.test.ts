import { flushPromises, mount } from "@vue/test-utils";
import { afterEach, expect, it, vi } from "vitest";
import App from "./App.vue";
import * as api from "./api";

vi.mock("./CampusScene.vue", () => ({ default: { template: '<button data-test="scene-building" @click="$emit(\'select\', \'甲楼\')">在场景中选择甲楼</button>' } }));
vi.mock("./PublishedScene.vue", () => ({ default: { template: '<button data-test="published-building" @click="$emit(\'select\', \'甲楼\')">在模型中选择甲楼</button>' } }));
vi.mock("./api", () => ({ getScene: vi.fn(), getMetrics: vi.fn() }));

const sampleScene: api.DisplayScene = {
  source: "sample", version: "sample-v1", buildings: [
    { key: "甲楼", label: "甲楼", x: -9, z: 0, width: 8, depth: 8, height: 16 },
    { key: "乙楼", label: "乙楼", x: 9, z: 0, width: 8, depth: 8, height: 12 },
  ], model: null,
};
const sampleMetrics: api.DisplayMetrics = {
  updatedAt: "2026-12-03T10:00:00+08:00",
  campus: { buildingCount: 2, facilitySystems: 3, unresolvedAreas: 1, inspection: { completed: 1, pending: 1 } },
  buildings: [
    { key: "甲楼", facilitySystems: 2, categories: [{ code: "fire_alarm", label: "火灾自动报警", count: 2 }], inspection: { completed: 0, pending: 1 } },
    { key: "乙楼", facilitySystems: 1, categories: [{ code: "other", label: "其他设施", count: 1 }], inspection: { completed: 1, pending: 0 } },
  ],
};

afterEach(() => vi.resetAllMocks());

it("uses public summaries for building selection and keeps last data visible on refresh failure", async () => {
  vi.mocked(api.getScene).mockResolvedValue(sampleScene);
  vi.mocked(api.getMetrics).mockResolvedValueOnce(sampleMetrics).mockRejectedValueOnce(new Error("网络中断"));
  const view = mount(App);
  try {
    await flushPromises();
    expect(view.text()).toContain("未解除影响区域");
    expect(view.text()).toContain("1处");
    await vi.waitFor(() => expect(view.find('[data-test="scene-building"]').exists()).toBe(true));
    await view.get('[data-test="scene-building"]').trigger("click");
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
    expect(view.text()).toContain("没有可展示的楼栋");
  } finally {
    view.unmount();
  }
});

it("uses the published model renderer and preserves building selection", async () => {
  vi.mocked(api.getScene).mockResolvedValue({ ...sampleScene, source: "published", version: "release-7",
    model: { sceneType: "campus", modelUrl: "/api/public-display/model?publicationId=7",
      bindings: [{ building: "甲楼", nodeIndex: 0, x: -9, y: 0, z: 0, rotationY: 0, scale: 1 }] } });
  vi.mocked(api.getMetrics).mockResolvedValue(sampleMetrics);
  const view = mount(App);
  try {
    await flushPromises();
    expect(view.text()).toContain("已发布模型");
    expect(view.find('[data-test="scene-building"]').exists()).toBe(false);
    await vi.waitFor(() => expect(view.find('[data-test="published-building"]').exists()).toBe(true));
    await view.get('[data-test="published-building"]').trigger("click");
    expect(view.text()).toContain("火灾自动报警");
  } finally { view.unmount(); }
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
