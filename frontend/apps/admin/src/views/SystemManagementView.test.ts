import { flushPromises, mount } from "@vue/test-utils";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import Antd from "ant-design-vue";
import SystemManagementView from "./SystemManagementView.vue";
import DepartmentManagementView from "./DepartmentManagementView.vue";
import RoleManagementView from "./RoleManagementView.vue";
import UserManagementView from "./UserManagementView.vue";
import * as api from "../api/systemManagement";

beforeAll(() => {
  Object.defineProperty(window, "matchMedia", {
    writable: true,
    value: (query: string) => ({
      matches: false,
      media: query,
      onchange: null,
      addListener: () => {},
      removeListener: () => {},
      addEventListener: () => {},
      removeEventListener: () => {},
      dispatchEvent: () => false,
    }),
  });
});

const pushMock = vi.fn();
const replaceMock = vi.fn();
const routeQuery = { value: {} as Record<string, string> };

vi.mock("vue-router", () => ({
  useRouter: () => ({ push: pushMock, replace: replaceMock }),
  useRoute: () => ({ get query() { return routeQuery.value; } }),
}));

vi.mock("../../../agent/src/components/ApiSettings.vue", () => ({ default: { template: "<div>Agent 设置</div>" } }));
vi.mock("./BusinessAdministrationView.vue", () => ({ default: { template: "<div>业务审计</div>" } }));
vi.mock("../api/systemManagement", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../api/systemManagement")>();
  return {
    ...actual,
    managementOverview: vi.fn(),
    managedAccounts: vi.fn(),
    managementSources: vi.fn(),
    managementAudit: vi.fn(),
    managedAccountAudit: vi.fn(),
    createRole: vi.fn(),
    updateRole: vi.fn(),
    createDepartment: vi.fn(),
    updateDepartment: vi.fn(),
    updateMenu: vi.fn(),
    createAuthAccount: vi.fn(),
  };
});

const overview: api.ManagementOverview = {
  roles: [
    { key: "admin", name: "平台管理员", enabled: true, platform: true, permissions: ["system.manage"] },
    { key: "inspector", name: "巡检员", enabled: true, platform: false, permissions: ["inspection.view"] },
  ],
  departments: [
    { id: 1, name: "安全保卫部", enabled: true, allBuildings: true, buildings: [], legacyUserId: null },
  ],
  users: [
    {
      id: 4,
      username: "person_a",
      realName: "甲",
      enabled: false,
      legacyRole: "inspector",
      assignments: [{ id: 10, departmentId: 1, roleKey: "inspector" }],
    },
  ],
  permissions: [
    { key: "inspection.view", label: "查看巡检", platform: false },
    { key: "system.manage", label: "系统管理", platform: true },
  ],
  buildings: ["A栋", "B栋"],
  menus: [{ key: "equipment", label: "器材台账", group: "器材", icon: "", order: 3, enabled: true }],
  dictionaryTypes: [],
  dictionaryItems: [],
};

beforeEach(() => {
  vi.resetAllMocks();
  routeQuery.value = {};
  vi.mocked(api.managementOverview).mockResolvedValue(overview);
  vi.mocked(api.managedAccounts).mockResolvedValue([]);
  vi.mocked(api.managementSources).mockResolvedValue([]);
  vi.mocked(api.createRole).mockResolvedValue(undefined);
  vi.mocked(api.createDepartment).mockResolvedValue(2);
  vi.mocked(api.updateMenu).mockResolvedValue(undefined);
  vi.mocked(api.createAuthAccount).mockResolvedValue({});
  vi.mocked(api.managementAudit).mockResolvedValue({ current: 1, size: 20, total: 0, pages: 0, records: [] });
  vi.mocked(api.managedAccountAudit).mockResolvedValue({ current: 1, size: 20, total: 0, pages: 0, records: [] });
});

describe("组织权限与系统配置页面", () => {
  it("部门管理展示部门成员统计并支持跳转筛选用户", async () => {
    const wrapper = mount(DepartmentManagementView, { global: { plugins: [Antd] } });
    await flushPromises();
    expect(wrapper.text()).toContain("安全保卫部");
    expect(wrapper.text()).toContain("巡检员");
    expect(wrapper.text()).toContain("1 人");
    const memberBtn = wrapper.findAll("button").find((b) => b.text().includes("查看成员"));
    await memberBtn!.trigger("click");
    expect(pushMock).toHaveBeenCalledWith({ path: "/org-users", query: { departmentId: "1" } });
    wrapper.unmount();
  });

  it("角色权限展示角色分配统计并支持按角色跳转用户", async () => {
    const wrapper = mount(RoleManagementView, { global: { plugins: [Antd] } });
    await flushPromises();
    expect(wrapper.text()).toContain("平台管理员");
    expect(wrapper.text()).toContain("平台固定");
    expect(wrapper.text()).toContain("巡检员");
    const viewButtons = wrapper.findAll("button").filter((b) => b.text().includes("查看人员"));
    await viewButtons[1]!.trigger("click");
    expect(pushMock).toHaveBeenCalledWith({ path: "/org-users", query: { roleKey: "inspector" } });
    wrapper.unmount();
  });

  it("用户管理在认证服务故障时保留人员列表并提示暂不可用", async () => {
    vi.mocked(api.managedAccounts).mockRejectedValue(new Error("认证服务不可用"));
    const wrapper = mount(UserManagementView, { global: { plugins: [Antd] } });
    await flushPromises();
    expect(wrapper.text()).toContain("认证账号暂不可用");
    expect(wrapper.text()).toContain("安全保卫部 · 巡检员");
    wrapper.unmount();
  });

  it("系统配置与审计筛选分页分别查询 Java 和认证服务", async () => {
    vi.mocked(api.managementAudit).mockImplementation(async (query) =>
      ({ current: query.current, size: 20, total: 21, pages: 2, records: [] }));
    vi.mocked(api.managedAccountAudit).mockResolvedValue({ current: 1, size: 20, total: 21, pages: 2, records: [] });
    const wrapper = mount(SystemManagementView);
    await flushPromises();
    await wrapper.findAll(".management-tabs button")[3]!.trigger("click");
    await flushPromises();
    const sections = wrapper.findAll("section.operations-card");
    await sections[0]!.find("input[placeholder='如 update']").setValue("update");
    await sections[0]!.find("input[placeholder='如 role']").setValue("role");
    await sections[0]!.get("form").trigger("submit");
    await flushPromises();
    expect(api.managementAudit).toHaveBeenLastCalledWith({
      current: 1, size: 20, actorId: undefined, action: "update", targetType: "role", targetKey: "",
    });
    await sections[0]!.findAll(".audit-pages button")[1]!.trigger("click");
    expect(api.managementAudit).toHaveBeenLastCalledWith({
      current: 2, size: 20, actorId: undefined, action: "update", targetType: "role", targetKey: "",
    });
    await sections[1]!.find("input[placeholder='如 agent_settings']").setValue("agent_settings");
    await sections[1]!.get("form").trigger("submit");
    expect(api.managedAccountAudit).toHaveBeenLastCalledWith({
      current: 1, size: 20, action: "agent_settings", target_account: "",
    });
    wrapper.unmount();
  });
});
