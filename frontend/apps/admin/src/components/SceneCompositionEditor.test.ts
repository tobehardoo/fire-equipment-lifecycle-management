import { flushPromises, mount } from "@vue/test-utils";
import { beforeEach, expect, it, vi } from "vitest";
import SceneCompositionEditor from "./SceneCompositionEditor.vue";
import * as composition from "../api/sceneComposition";
import * as models from "../api/sceneModels";

vi.mock("../api/sceneComposition", () => ({
  getSceneBuildings: vi.fn(), getSceneDraft: vi.fn(), getActiveScene: vi.fn(),
  saveSceneDraft: vi.fn(), publishScene: vi.fn(),
}));
vi.mock("../api/sceneModels", () => ({ getSceneModel: vi.fn() }));

const asset: models.SceneModelDetail = {
  id: 7, name: "园区模型", sceneType: "campus", originalFilename: "campus.glb",
  byteLength: 800, sha256: "a".repeat(64), nodes: [{ index: 0, name: "甲楼", mesh: true }],
  meshCount: 1, enabled: true, uploadedBy: 1, createdAt: "2026-12-05T10:00:00",
  updatedAt: "2026-12-05T10:00:00",
};
const binding: composition.SceneBinding = {
  building: "甲楼", nodeIndex: 0, x: 0, y: 0, z: 0, rotationY: 0, scale: 1,
};

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(composition.getSceneBuildings).mockResolvedValue(["甲楼", "乙楼"]);
  vi.mocked(composition.getSceneDraft).mockResolvedValue({ revision: 2, assetId: 7,
    bindings: [binding], updatedBy: 1, updatedAt: "2026-12-05T10:00:00" });
  vi.mocked(composition.getActiveScene).mockResolvedValue(null);
  vi.mocked(models.getSceneModel).mockResolvedValue(asset);
});

it("requires complete saved bindings before publishing", async () => {
  const view = mount(SceneCompositionEditor, { props: { selectedAsset: asset } });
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
    ]));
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
