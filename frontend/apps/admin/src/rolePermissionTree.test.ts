import { describe, expect, it } from "vitest";
import { rolePermissionTree, toggleMenuPermissions, toggleRolePermission } from "./rolePermissionTree";

describe("角色权限菜单树", () => {
  it("按已注册菜单和分组组织动作，保留禁用菜单的权限配置", () => {
    const groups = rolePermissionTree([
      { key: "purchase-requests", label: "采购申请", group: "采购", icon: "", order: 2, enabled: false },
      { key: "approvals", label: "审批", group: "采购", icon: "", order: 3, enabled: true },
    ], [
      { key: "request.view", label: "查看", platform: false },
      { key: "request.approve", label: "批准", platform: false },
      { key: "system.manage", label: "系统", platform: true },
    ]);
    expect(groups).toEqual([{ label: "采购", menus: [
      { key: "purchase-requests", label: "采购申请", permissions: [{ key: "request.view", label: "查看", platform: false }] },
      { key: "approvals", label: "审批", permissions: [{ key: "request.approve", label: "批准", platform: false }] },
    ] }]);
    const selected = toggleMenuPermissions(["request.view"], groups[0]!.menus[1]!, true);
    expect(selected).toEqual(["request.view", "request.approve"]);
    expect(toggleMenuPermissions(selected, groups[0]!.menus[1]!, false)).toEqual(["request.view"]);
    expect(toggleRolePermission([], "request.approve", true)).toEqual(["request.approve", "request.view"]);
    expect(toggleRolePermission(["request.approve", "request.view"], "request.view", false)).toEqual([]);
  });
});
