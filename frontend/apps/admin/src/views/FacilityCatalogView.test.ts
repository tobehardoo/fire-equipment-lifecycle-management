import { grantTestPermissions } from "../test/access";
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { afterEach, expect, it, vi } from "vitest";
import { useAuthStore } from "../stores/auth";
import FacilityCatalogView from "./FacilityCatalogView.vue";

afterEach(() => vi.unstubAllGlobals());

it("维护回路覆盖关系时提交选中的保护区域，并显示服务端返回的版本", async () => {
  const system = { id: 2, locationId: 10, building: "教学楼", code: "FAS-2", name: "教学楼火灾自动报警系统", category: "fire_alarm" };
  const areas = [
    { id: 21, code: "EAST", name: "东区", floor: "二楼" },
    { id: 22, code: "WEST", name: "西区", floor: "二楼" },
  ];
  let version = 2;
  let selected = [21];
  const calls: unknown[] = [];
  const fetcher = vi.fn(async (path: string, init?: RequestInit) => {
    const circuit = { id: 9, code: "R1", name: "报警回路", coverageVersion: version };
    if (path === "/api/facilities") return ok({ locations: [{ id: 10, code: "A", name: "一楼", building: "教学楼" }], systems: [system] });
    if (path === "/api/facilities/categories") return ok([{ code: "fire_alarm", label: "火灾自动报警" }]);
    if (path === "/api/facilities/2") return ok({ system, circuits: [circuit], areas, coverage: areas.filter((area) => selected.includes(area.id)).map((area) => ({ circuitId: 9, circuitCode: "R1", circuitName: "报警回路", areaId: area.id, areaCode: area.code, areaName: area.name, floor: area.floor, coverageVersion: version })) });
    if (path === "/api/facilities/2/circuits/9/coverage") {
      expect(init?.method).toBe("PUT");
      calls.push(JSON.parse(init?.body as string));
      selected = [21, 22];
      version = 3;
      return ok({ ...circuit, coverageVersion: version });
    }
    throw new Error(`意外请求 ${path}`);
  });
  vi.stubGlobal("fetch", fetcher);
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().user = { userId: "u", username: "admin", role: "admin", businessUserId: 1 };
  grantTestPermissions(["facility.view", "facility.catalog.manage", "masterdata.manage"]);
  const view = mount(FacilityCatalogView, { global: { plugins: [pinia] } });
  try {
    await flushPromises();
    expect(view.text()).toContain("教学楼火灾自动报警系统");
    await view.get('button[aria-label="配置回路 R1 的覆盖关系"]').trigger("click");
    await view.get('input[name="coverage-area"][value="22"]').setValue(true);
    await view.get('form[aria-label="回路覆盖关系"]').trigger("submit");
    await flushPromises();
    expect(calls).toEqual([{ areaIds: [21, 22], expectedVersion: 2 }]);
    expect(view.get('[aria-label="回路档案"]').text()).toContain("版本 3");
    expect(view.get('[aria-label="回路档案"]').text()).toContain("东区、西区");
  } finally {
    view.unmount();
  }
});

it("编辑设施系统类别后把明确的类别提交给后端", async () => {
  let category = "other";
  const writes: unknown[] = [];
  vi.stubGlobal("fetch", vi.fn(async (path: string, init?: RequestInit) => {
    const system = { id: 2, locationId: 10, building: "教学楼", code: "FAS-2", name: "教学楼设施", category };
    if (path === "/api/facilities/categories") return ok([
      { code: "other", label: "其他设施" }, { code: "fire_alarm", label: "火灾自动报警" },
    ]);
    if (path === "/api/facilities") return ok({ locations: [{ id: 10, code: "A", name: "一楼", building: "教学楼" }], systems: [system] });
    if (path === "/api/facilities/2" && init?.method === "PUT") {
      const body = JSON.parse(init.body as string);
      writes.push(body);
      category = body.category;
      return ok(system);
    }
    if (path === "/api/facilities/2") return ok({ system, circuits: [], areas: [], coverage: [] });
    throw new Error(`意外请求 ${path}`);
  }));
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().user = { userId: "u", username: "admin", role: "admin", businessUserId: 1 };
  grantTestPermissions(["facility.view", "facility.catalog.manage", "masterdata.manage"]);
  const view = mount(FacilityCatalogView, { global: { plugins: [pinia] } });
  try {
    await flushPromises();
    expect(view.text()).toContain("其他设施");
    const edit = view.findAll("button").find((button) => button.text() === "编辑系统");
    await edit?.trigger("click");
    await view.get('form[aria-label="编辑设施系统"] select').setValue("fire_alarm");
    await view.get('form[aria-label="编辑设施系统"]').trigger("submit");
    await flushPromises();
    expect(writes).toEqual([{ code: "FAS-2", name: "教学楼设施", category: "fire_alarm" }]);
    expect(view.text()).toContain("火灾自动报警");
  } finally {
    view.unmount();
  }
});

function ok(data: unknown) {
  return Response.json({ code: 200, data });
}
