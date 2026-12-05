import { flushPromises, mount } from "@vue/test-utils";
import { beforeEach, expect, it, vi } from "vitest";
import SceneModelAssetsView from "./SceneModelAssetsView.vue";
import * as api from "../api/sceneModels";

vi.mock("../api/sceneModels", () => ({
  sceneTypes: vi.fn(), listSceneModels: vi.fn(), getSceneModel: vi.fn(), uploadSceneModel: vi.fn(),
  setSceneModelEnabled: vi.fn(), fetchSceneModelFile: vi.fn(), getSceneModelUsage: vi.fn(),
  archiveSceneModel: vi.fn(),
}));

const asset: api.SceneModelAsset = {
  id: 7, name: "园区模型", sceneType: "campus", originalFilename: "campus.glb", byteLength: 1024,
  sha256: "a".repeat(64), nodeCount: 1, meshCount: 1,
  enabled: true, uploadedBy: 1, createdAt: "2026-12-05T09:00:00", updatedAt: "2026-12-05T09:00:00",
  archivedAt: null, archivedBy: null,
};

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(api.sceneTypes).mockResolvedValue([{ key: "campus", label: "完整园区" }]);
  vi.mocked(api.listSceneModels).mockResolvedValue({ current: 1, size: 20, total: 1, pages: 1, records: [asset] });
  vi.mocked(api.getSceneModelUsage).mockResolvedValue({ usedBytes: 1024, limitBytes: 268435456 });
  vi.mocked(api.getSceneModel).mockResolvedValue({ ...asset, nodes: [{ index: 0, name: "甲楼", mesh: true }] });
  vi.mocked(api.uploadSceneModel).mockResolvedValue({ ...asset, id: 8, nodes: [{ index: 0, name: "甲楼", mesh: true }] });
});

it("loads enabled scene types and previews an existing asset", async () => {
  const view = mount(SceneModelAssetsView, { global: { stubs: { AsyncComponentWrapper: true } } });
  await flushPromises();
  expect(api.sceneTypes).toHaveBeenCalledOnce();
  expect(view.text()).toContain("园区模型");
  expect(view.text()).toContain("完整园区");
  expect(view.text()).toContain("模型存储");
  await view.get("tbody button").trigger("click");
  await flushPromises();
  expect(api.getSceneModel).toHaveBeenCalledWith(7);
  expect(view.text()).toContain("SHA-256");
  expect(view.text()).toContain("#0 甲楼");
  view.unmount();
});

it("archives only a disabled unreferenced asset and refreshes capacity", async () => {
  const disabled = { ...asset, enabled: false };
  const archived = { ...disabled, archivedAt: "2026-12-05T11:00:00", archivedBy: 1 };
  vi.mocked(api.listSceneModels)
    .mockResolvedValueOnce({ current: 1, size: 20, total: 1, pages: 1, records: [disabled] })
    .mockResolvedValueOnce({ current: 1, size: 20, total: 1, pages: 1, records: [archived] });
  vi.mocked(api.getSceneModelUsage)
    .mockResolvedValueOnce({ usedBytes: 1024, limitBytes: 268435456 })
    .mockResolvedValueOnce({ usedBytes: 0, limitBytes: 268435456 });
  vi.mocked(api.archiveSceneModel).mockResolvedValue({ ...archived, nodes: [] });
  vi.spyOn(window, "confirm").mockReturnValue(true);
  const view = mount(SceneModelAssetsView, { global: { stubs: { AsyncComponentWrapper: true } } });
  try {
    await flushPromises();
    await view.findAll("tbody button").find((button) => button.text() === "归档")!.trigger("click");
    await flushPromises();
    expect(api.archiveSceneModel).toHaveBeenCalledWith(7);
    expect(view.text()).toContain("已归档");
    expect(view.text()).toContain("0.0 MiB");
    expect(view.findAll("tbody button").find((button) => button.text() === "下载")!.attributes("disabled")).toBeDefined();
  } finally { view.unmount(); vi.restoreAllMocks(); }
});

it("uploads a chosen GLB and explains that importing does not publish it", async () => {
  const view = mount(SceneModelAssetsView, { global: { stubs: { AsyncComponentWrapper: true } } });
  await flushPromises();
  await view.get('input[maxlength="120"]').setValue("新园区");
  const input = view.get('input[type="file"]');
  const file = new File(["glTF"], "campus.glb", { type: "model/gltf-binary" });
  Object.defineProperty(input.element, "files", { configurable: true, value: [file] });
  await input.trigger("change");
  await view.get("form").trigger("submit");
  await flushPromises();
  expect(api.uploadSceneModel).toHaveBeenCalledWith("新园区", "campus", file);
  expect(view.text()).toContain("只有绑定到场景并发布后");
  view.unmount();
});
