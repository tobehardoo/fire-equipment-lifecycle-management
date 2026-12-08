import { createPinia, setActivePinia } from "pinia";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { HttpError } from "@shared/src/http";
import type { AccessInfo } from "../api/access";
import { fetchAccess } from "../api/access";
import { fetchCurrentUser, login, logout } from "../api/auth";
import { landingPath, visibleNavGroups, visiblePages } from "../navigation";
import { useAuthStore } from "./auth";

vi.mock("../api/auth", () => ({ fetchCurrentUser: vi.fn(), login: vi.fn(), logout: vi.fn() }));
vi.mock("../api/access", () => ({ fetchAccess: vi.fn() }));

const account = { userId: "u-inspector", username: "巡检员", role: "inspector" as const, businessUserId: 4 };

function grants(permissions: string[]): AccessInfo {
  return {
    roles: [{ key: "custom-reader", name: "楼栋读者" }, { key: "custom-manager", name: "楼栋审批人" }],
    permissions,
    scopes: Object.fromEntries(permissions.map((permission) => [permission, { restricted: false, locationIds: [] }])),
    platformAdmin: false,
  };
}

beforeEach(() => {
  setActivePinia(createPinia());
  vi.resetAllMocks();
  vi.mocked(fetchCurrentUser).mockResolvedValue(account);
});

describe("current server permissions", () => {
  it("uses multiple effective roles and each action's scope instead of the legacy role", async () => {
    const access = grants(["equipment.view", "equipment.dispose", "request.view", "request.approve"]);
    access.scopes["equipment.view"] = { restricted: true, locationIds: [11, 22] };
    access.scopes["equipment.dispose"] = { restricted: true, locationIds: [22] };
    vi.mocked(fetchAccess).mockResolvedValue(access);
    const auth = useAuthStore();
    auth.user = { ...account, role: "admin" };
    expect(auth.allow("masterdata.manage")).toBe(false);
    await auth.restore();

    expect(auth.role).toBe("inspector");
    expect(auth.roleLabel).toBe("楼栋读者、楼栋审批人");
    expect(auth.allow("request.approve")).toBe(true);
    expect(auth.allow("inspection.submit")).toBe(false);
    expect(auth.allowAt("equipment.view", 11)).toBe(true);
    expect(auth.allowAt("equipment.dispose", 11)).toBe(false);
    expect(auth.allowAt("equipment.dispose", 22)).toBe(true);
    expect(auth.allowAt("equipment.dispose", null)).toBe(false);
    expect(visiblePages(auth.allow).map((page) => page.to)).toEqual(["/equipment", "/purchase-workbench"]);
  });

  it("clears an old grant during refresh and reflects its revocation", async () => {
    vi.mocked(fetchAccess).mockResolvedValueOnce(grants(["request.approve"]));
    const auth = useAuthStore();
    await auth.restore();
    let complete: (value: AccessInfo) => void = () => {};
    vi.mocked(fetchAccess).mockReturnValueOnce(new Promise((resolve) => { complete = resolve; }));
    const pending = auth.refreshAccess();
    expect(auth.accessPending).toBe(true);
    expect(auth.allow("request.approve")).toBe(false);
    complete(grants([]));
    await pending;
    expect(auth.accessPending).toBe(false);
    expect(auth.allow("request.approve")).toBe(false);
    expect(visiblePages(auth.allow)).toEqual([]);
  });

  it.each([new HttpError("禁止访问", 403), new Error("连接失败")])("fails closed when refreshing access fails", async (error) => {
    vi.mocked(fetchAccess).mockResolvedValueOnce(grants(["request.approve"]));
    const auth = useAuthStore();
    await auth.restore();
    vi.mocked(fetchAccess).mockRejectedValueOnce(error);
    await auth.refreshAccess();
    expect(auth.isAuthenticated).toBe(true);
    expect(auth.access).toBeNull();
    expect(auth.allow("request.approve")).toBe(false);
    expect(auth.accessError).toBe(error.message);
    expect(auth.roleLabel).toBe("权限待确认");
  });

  it("expires the account on a 401 and keeps an unbound account's empty grants", async () => {
    vi.mocked(fetchCurrentUser).mockResolvedValueOnce({ ...account, role: null, businessUserId: null });
    vi.mocked(fetchAccess).mockResolvedValueOnce({ roles: [], permissions: [], scopes: {}, platformAdmin: false });
    const auth = useAuthStore();
    await auth.restore();
    expect(auth.isAuthenticated).toBe(true);
    expect(auth.roleLabel).toBe("未分配业务角色");
    expect(auth.allow("equipment.view")).toBe(false);
    vi.mocked(fetchAccess).mockRejectedValueOnce(new HttpError("登录已失效", 401));
    await auth.refreshAccess();
    expect(auth.isAuthenticated).toBe(false);
  });

  it("ignores an in-flight access response after sign-out", async () => {
    const auth = useAuthStore();
    auth.user = account;
    let complete: (value: AccessInfo) => void = () => {};
    vi.mocked(fetchAccess).mockReturnValueOnce(new Promise((resolve) => { complete = resolve; }));
    const pending = auth.refreshAccess();
    vi.mocked(logout).mockResolvedValueOnce();
    await auth.signOut();
    complete(grants(["masterdata.manage"]));
    await pending;
    expect(auth.user).toBeNull();
    expect(auth.access).toBeNull();
    expect(auth.allow("masterdata.manage")).toBe(false);
  });

  it("sign-in also loads the authenticated account's effective grants", async () => {
    vi.mocked(login).mockResolvedValueOnce(account);
    vi.mocked(fetchAccess).mockResolvedValueOnce(grants(["order.receive"]));
    const auth = useAuthStore();
    expect(await auth.signIn("example", "password")).toBe(true);
    expect(auth.allow("order.receive")).toBe(true);
    expect(auth.allow("request.create")).toBe(false);
    expect(fetchAccess).toHaveBeenCalledOnce();
  });

  it("requires procurement or order read before exposing purchase workbench", async () => {
    const auth = useAuthStore();
    auth.user = account;
    auth.access = grants(["request.approve"]);
    expect(visiblePages(auth.allow).some((page) => page.to === "/purchase-workbench")).toBe(false);
    auth.access = grants(["request.view"]);
    expect(visiblePages(auth.allow).some((page) => page.to === "/purchase-workbench")).toBe(true);
    auth.access = grants(["order.view"]);
    expect(visiblePages(auth.allow).some((page) => page.to === "/purchase-workbench")).toBe(true);
  });

  it("uses registered menu labels and order without granting extra pages", () => {
    const auth = useAuthStore();
    auth.user = account;
    auth.access = grants(["equipment.view", "dashboard.view"]);
    const menus = [
      { key: "dashboard", label: "风险总览", order: 1 },
      { key: "equipment", label: "器材清单", order: 5 },
      { key: "business-administration", label: "系统管理", order: 0 },
    ];
    expect(visiblePages(auth.allow, menus).map((page) => [page.to, page.label])).toEqual([
      ["/dashboard", "风险总览"], ["/equipment", "器材清单"],
    ]);
  });

  it("groups sidebar navigation into 5 business domains and lands on overview dashboard first", () => {
    const auth = useAuthStore();
    auth.user = account;
    auth.access = grants([
      "dashboard.view", "equipment.view", "facility.view", "masterdata.manage", "system.manage",
    ]);
    const groups = visibleNavGroups(auth.allow);
    expect(groups.map((g) => g.label)).toEqual([
      "总览看板", "器材全生命周期", "消防设施", "基础与场景配置", "组织与系统管理",
    ]);
    expect(groups.at(-1)?.items.map((i) => i.to)).toEqual([
      "/org-departments", "/org-roles", "/org-users", "/business-administration",
    ]);
    expect(landingPath(auth.allow)).toBe("/dashboard");
  });
});
