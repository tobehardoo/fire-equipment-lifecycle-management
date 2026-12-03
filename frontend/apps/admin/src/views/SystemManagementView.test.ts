import { flushPromises, mount } from "@vue/test-utils";
import { beforeEach, describe, expect, it, vi } from "vitest";
import SystemManagementView from "./SystemManagementView.vue";
import * as api from "../api/systemManagement";

vi.mock("../../../agent/src/components/ApiSettings.vue", () => ({ default: { template: "<div>Agent 设置</div>" } }));
vi.mock("./BusinessAdministrationView.vue", () => ({ default: { template: "<div>业务审计</div>" } }));
vi.mock("../api/systemManagement", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/systemManagement")>();
  return { ...actual, managementOverview: vi.fn(), managedAccounts: vi.fn(), managementSources: vi.fn(),
    createRole: vi.fn(), updateRole: vi.fn(), updateMenu: vi.fn(), createAuthAccount: vi.fn() };
});

const overview: api.ManagementOverview = {
  roles: [{ key: "admin", name: "平台管理员", enabled: true, platform: true, permissions: ["system.manage"] }],
  departments: [], users: [{ id: 4, username: "person_a", realName: "甲", enabled: false,
    legacyRole: "inspector", assignments: [] }],
  permissions: [{ key: "inspection.view", label: "查看巡检", platform: false },
    { key: "system.manage", label: "系统管理", platform: true }],
  buildings: [], menus: [{ key: "equipment", label: "器材台账", group: "器材", icon: "", order: 3, enabled: true }],
  dictionaryTypes: [], dictionaryItems: [],
};

beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(api.managementOverview).mockResolvedValue(overview);
  vi.mocked(api.managedAccounts).mockResolvedValue([]);
  vi.mocked(api.managementSources).mockResolvedValue([]);
  vi.mocked(api.createRole).mockResolvedValue(undefined);
  vi.mocked(api.updateMenu).mockResolvedValue(undefined);
  vi.mocked(api.createAuthAccount).mockResolvedValue({});
});

describe("系统管理页面", () => {
  it("只给业务角色配置动作，平台管理员不能编辑", async () => {
    const wrapper = mount(SystemManagementView);
    await flushPromises();
    await wrapper.findAll(".management-tabs button")[1].trigger("click");
    const selector = wrapper.get("section select");
    await selector.setValue("admin");
    expect(wrapper.text()).toContain("平台管理员角色固定");
    expect(wrapper.find("input[type='checkbox']").exists()).toBe(false);
    await selector.setValue("");
    await wrapper.get("input[maxlength='60']").setValue("qa_inspector");
    await wrapper.get("input[maxlength='100']").setValue("测试巡检员");
    await wrapper.get("input[value='inspection.view']").setValue(true);
    await wrapper.get("form").trigger("submit");
    await flushPromises();
    expect(api.createRole).toHaveBeenCalledWith({ key: "qa_inspector", name: "测试巡检员",
      enabled: true, permissions: ["inspection.view"] });
    expect(wrapper.text()).not.toContain("system.manage");
    wrapper.unmount();
  });

  it("认证服务故障时保留业务管理页面并阻止误建账号", async () => {
    vi.mocked(api.managedAccounts).mockRejectedValue(new Error("认证服务不可用"));
    const wrapper = mount(SystemManagementView);
    await flushPromises();
    await wrapper.get("section select").setValue("4");
    await flushPromises();
    expect(wrapper.text()).toContain("认证账号暂不可用");
    expect(wrapper.find("input[inputmode='numeric']").exists()).toBe(false);
    expect(wrapper.text()).toContain("业务人员与任职");
    wrapper.unmount();
  });
});
