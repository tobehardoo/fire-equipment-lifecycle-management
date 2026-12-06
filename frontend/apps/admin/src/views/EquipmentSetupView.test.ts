import { flushPromises, mount } from "@vue/test-utils";
import { beforeEach, describe, expect, it, vi } from "vitest";
import EquipmentSetupView from "./EquipmentSetupView.vue";
import * as equipment from "../api/equipment";

vi.mock("../api/equipment", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/equipment")>();
  return { ...actual, fetchModelOptions: vi.fn(), fetchModelCatalog: vi.fn(),
    fetchModelCategories: vi.fn(), saveEquipmentModel: vi.fn() };
});
vi.mock("../api/enterprise", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/enterprise")>();
  return { ...actual, fetchChecklist: vi.fn(), saveChecklist: vi.fn() };
});

const model: equipment.EquipmentModelRecord = {
  id: 7, modelCode: "ABC-7", name: "灭火器型号", category: "灭火器", specification: "4 kg",
  unit: "具", purchasePrice: 88, inspectionCycleDays: 365, maintenanceCycleDays: null,
  serviceLifeYears: 10, requiresPressureTest: 0, description: "",
};

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(equipment.fetchModelOptions).mockResolvedValue([model]);
  vi.mocked(equipment.fetchModelCatalog).mockResolvedValue({ current: 1, size: 10, total: 1, pages: 1, records: [model] });
  vi.mocked(equipment.fetchModelCategories).mockResolvedValue([{ key: "灭火器", label: "灭火器" }]);
  vi.mocked(equipment.saveEquipmentModel).mockResolvedValue(model);
});

describe("器材型号维护", () => {
  it("从启用字典选类别并提交已有型号编辑", async () => {
    const wrapper = mount(EquipmentSetupView, { global: { stubs: { RouterLink: true } } });
    await flushPromises();
    expect(equipment.fetchModelCategories).toHaveBeenCalledOnce();
    expect(wrapper.text()).toContain("ABC-7");
    await wrapper.find("tbody button").trigger("click");
    expect((wrapper.get("select[required]").element as HTMLSelectElement).value).toBe("灭火器");
    await wrapper.findAll("form")[1]!.get("input[maxlength='100']").setValue("更新后的型号");
    await wrapper.findAll("form")[1]!.trigger("submit");
    await flushPromises();
    expect(equipment.saveEquipmentModel).toHaveBeenCalledWith(expect.objectContaining({
      modelCode: "ABC-7", name: "更新后的型号", category: "灭火器", inspectionCycleDays: 365,
    }), 7);
    wrapper.unmount();
  });
});
