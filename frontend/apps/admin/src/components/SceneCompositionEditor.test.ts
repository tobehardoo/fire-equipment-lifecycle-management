import { flushPromises, mount } from "@vue/test-utils";
import { defineComponent, h } from "vue";
import { beforeEach, expect, it, vi } from "vitest";
import SceneCompositionEditor from "./SceneCompositionEditor.vue";
import * as composition from "../api/sceneComposition";
import * as models from "../api/sceneModels";

vi.mock("../api/sceneComposition", () => ({
  getSceneBuildings: vi.fn(), getSceneLocations: vi.fn(), getSceneDraft: vi.fn(), getActiveScene: vi.fn(),
  saveSceneDraft: vi.fn(), publishScene: vi.fn(),
}));
vi.mock("../api/sceneModels", () => ({ getSceneModel: vi.fn(), listSceneModels: vi.fn() }));

const asset: models.SceneModelDetail = {
  id: 7, name: "园区模型", sceneType: "campus", originalFilename: "campus.glb",
  byteLength: 800, sha256: "a".repeat(64), nodes: [
    { index: 0, name: "甲楼", mesh: true }, { index: 1, name: "乙楼", mesh: true },
  ],
  meshCount: 1, enabled: true, uploadedBy: 1, createdAt: "2026-12-05T10:00:00",
  updatedAt: "2026-12-05T10:00:00",
  archivedAt: null, archivedBy: null,
};
const binding: composition.SceneBinding = {
  building: "甲楼", nodeIndex: 0, x: 0, y: 0, z: 0, rotationY: 0, scale: 1,
};
const previewStub = defineComponent({
  name: "SceneDraftPreview",
  emits: ["select", "bindNode", "place"],
  setup(_, { emit }) {
    return () => h("div", { "data-test": "preview" }, [
      h("button", { onClick: () => emit("select", "乙楼") }, "预览选择乙楼"),
      h("button", { onClick: () => emit("bindNode", "乙楼", 1, { x: 1.234, y: 2, z: 3 }) }, "预览绑定节点"),
      h("button", { onClick: () => emit("place", "乙楼", { x: 4, y: 5, z: 6 }) }, "预览放置标记"),
    ]);
  },
});

const mountEditor = () => mount(SceneCompositionEditor, {
  props: { selectedAsset: asset }, global: { stubs: { SceneDraftPreview: previewStub, SceneFloorPreview: true } },
});

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(composition.getSceneBuildings).mockResolvedValue(["甲楼", "乙楼"]);
  vi.mocked(composition.getSceneLocations).mockResolvedValue([
    { id: 101, locationCode: "A-1F-01", name: "东门消火栓", building: "甲楼", floor: "1F", area: "东门" },
    { id: 102, locationCode: "A-2F-01", name: "二层配电间", building: "甲楼", floor: "2F", area: "配电间" },
  ]);
  vi.mocked(composition.getSceneDraft).mockResolvedValue({ revision: 2, assetId: 7,
    bindings: [binding], floorBindings: [], updatedBy: 1, updatedAt: "2026-12-05T10:00:00" });
  vi.mocked(composition.getActiveScene).mockResolvedValue(null);
  vi.mocked(models.getSceneModel).mockResolvedValue(asset);
  vi.mocked(models.listSceneModels).mockResolvedValue({
    current: 1, size: 20, total: 1, pages: 1, records: [{
      id: 18, name: "一层模型", sceneType: "floor", originalFilename: "1f.glb",
      byteLength: 500, sha256: "b".repeat(64), nodeCount: 1, meshCount: 1, enabled: true,
      uploadedBy: 1, createdAt: "2026-12-05T10:00:00", updatedAt: "2026-12-05T10:00:00",
      archivedAt: null, archivedBy: null,
    }],
  });
});

it("requires complete saved bindings before publishing", async () => {
  const view = mountEditor();
  try {
    await flushPromises();
    const publish = view.findAll("button").find((button) => button.text() === "发布到大厅")!;
    expect(publish.attributes("disabled")).toBeDefined();
    await view.findAll("button").find((button) => button.text() === "补齐已登记楼栋")!.trigger("click");
    expect(publish.attributes("disabled")).toBeDefined();
    vi.mocked(composition.saveSceneDraft).mockResolvedValue({ revision: 3, assetId: 7,
      bindings: [binding, { ...binding, building: "乙楼", nodeIndex: null, x: 20 }],
      updatedBy: 1, updatedAt: "2026-12-05T10:01:00" });
    await view.findAll("button").find((button) => button.text() === "保存草稿")!.trigger("click");
    await flushPromises();
    expect(composition.saveSceneDraft).toHaveBeenCalledWith(2, 7, expect.arrayContaining([
      expect.objectContaining({ building: "乙楼" }),
    ]), []);
    expect(publish.attributes("disabled")).toBeUndefined();
    vi.spyOn(window, "confirm").mockReturnValue(true);
    vi.mocked(composition.publishScene).mockResolvedValue({ id: 9, assetId: 7, sceneType: "campus",
      bindings: [binding], publishedBy: 1, publishedAt: "2026-12-05T10:02:00" });
    await publish.trigger("click");
    await flushPromises();
    expect(composition.publishScene).toHaveBeenCalledWith(3);
    expect(view.text()).toContain("已发布版本 #9");
  } finally { view.unmount(); vi.restoreAllMocks(); }
});

it("updates the draft from 3D interaction and requires saving before publishing", async () => {
  vi.mocked(composition.getSceneDraft).mockResolvedValue({ revision: 2, assetId: 7,
    bindings: [binding, { ...binding, building: "乙楼", nodeIndex: null, x: 20 }],
    updatedBy: 1, updatedAt: "2026-12-05T10:00:00" });
  const view = mountEditor();
  try {
    await flushPromises();
    expect(view.find("[data-test='preview']").exists()).toBe(true);
    const publish = view.findAll("button").find((button) => button.text() === "发布到大厅")!;
    expect(publish.attributes("disabled")).toBeUndefined();
    await view.findAll("button").find((button) => button.text() === "预览绑定节点")!.trigger("click");
    expect(publish.attributes("disabled")).toBeDefined();
    expect(view.find("input[aria-label='乙楼 X']").element).toHaveProperty("value", "1.23");
    vi.mocked(composition.saveSceneDraft).mockImplementation(async (_revision, _assetId, bindings) => ({
      revision: 3, assetId: 7, bindings, updatedBy: 1, updatedAt: "2026-12-05T10:01:00",
    }));
    await view.findAll("button").find((button) => button.text() === "保存草稿")!.trigger("click");
    await flushPromises();
    expect(composition.saveSceneDraft).toHaveBeenCalledWith(2, 7, expect.arrayContaining([
      expect.objectContaining({ building: "乙楼", nodeIndex: 1, x: 1.23, y: 2, z: 3 }),
    ]), []);
    expect(publish.attributes("disabled")).toBeUndefined();
    await view.findAll("button").find((button) => button.text() === "预览放置标记")!.trigger("click");
    expect(publish.attributes("disabled")).toBeDefined();
    await view.findAll("button").find((button) => button.text() === "保存草稿")!.trigger("click");
    await flushPromises();
    expect(composition.saveSceneDraft).toHaveBeenLastCalledWith(3, 7, expect.arrayContaining([
      expect.objectContaining({ building: "乙楼", nodeIndex: null, x: 4, y: 5, z: 6 }),
    ]), []);
    await view.find("select[aria-label='乙楼 模型节点']").setValue("0");
    expect(view.text()).toContain("同一个模型节点不能绑定多栋楼");
    expect(view.findAll("button").find((button) => button.text() === "保存草稿")!.attributes("disabled")).toBeDefined();
  } finally { view.unmount(); }
});

it("imports multiple floors with placement markers and binds a floor GLB asset", async () => {
  vi.mocked(composition.getSceneDraft).mockResolvedValue({ revision: 2, assetId: 7,
    bindings: [binding, { ...binding, building: "乙楼", nodeIndex: null, x: 20 }],
    floorBindings: [], updatedBy: 1, updatedAt: "2026-12-05T10:00:00" });
  const view = mountEditor();
  try {
    await flushPromises();
    await view.findAll("button").find((button) => button.text() === "从点位导入楼层")!.trigger("click");
    await flushPromises();
    expect(view.text()).toContain("1F（1 点位）");
    expect(view.text()).toContain("2F（1 点位）");
    await view.findAll("button").find((button) => button.text().includes("1F（1 点位）"))!.trigger("click");
    await view.find("select[aria-label='1F 楼层模型']").setValue("18");
    vi.mocked(composition.saveSceneDraft).mockImplementation(async (_rev, _aid, b, fb) => ({
      revision: 3, assetId: 7, bindings: b, floorBindings: fb, updatedBy: 1, updatedAt: "2026-12-05T10:01:00",
    }));
    await view.findAll("button").find((button) => button.text() === "保存草稿")!.trigger("click");
    await flushPromises();
    expect(composition.saveSceneDraft).toHaveBeenCalledWith(2, 7, expect.any(Array), [
      expect.objectContaining({ building: "甲楼", floor: "1F", assetId: 18, markers: [expect.objectContaining({ locationId: 101 })] }),
      expect.objectContaining({ building: "甲楼", floor: "2F", assetId: null, markers: [expect.objectContaining({ locationId: 102 })] }),
    ]);
  } finally { view.unmount(); }
});
