import { describe, expect, it } from "vitest";
import { can, ROLE_PERMISSIONS, sourceLabel, type Role } from "@shared/src/role";

describe("角色能力矩阵", () => {
  it("采购员有转单与收货权限，但无审批权限", () => {
    expect(can("purchaser", "request.convert")).toBe(true);
    expect(can("purchaser", "order.receive")).toBe(true);
    expect(can("purchaser", "request.approve")).toBe(false);
  });

  it("安全员有审批权限，但无转单权限", () => {
    expect(can("safety_officer", "request.approve")).toBe(true);
    expect(can("safety_officer", "request.convert")).toBe(false);
  });

  it("审批页的进入条件是两权限任一满足——采购员不会被守卫挡在门外", () => {
    const pagePermissions = ["request.approve", "request.convert"] as const;
    const canEnter = (role: Role) => pagePermissions.some((p) => can(role, p));
    expect(canEnter("safety_officer")).toBe(true);
    expect(canEnter("purchaser")).toBe(true);
    expect(canEnter("inspector")).toBe(false);
  });

  it("角色为 null（业务库未建档）时所有写操作都被拒绝", () => {
    for (const role of [null, undefined]) {
      expect(can(role, "request.create")).toBe(false);
      expect(can(role, "equipment.dispose")).toBe(false);
      expect(can(role, "todo.handle")).toBe(false);
    }
  });

  it("四个角色的能力集互不为超集以外的第四态", () => {
    for (const role of Object.keys(ROLE_PERMISSIONS) as Role[]) {
      expect(ROLE_PERMISSIONS[role].length).toBeGreaterThan(0);
    }
  });
});

describe("来源标签", () => {
  it("三种来源都有中文标签，不再折叠", () => {
    expect(sourceLabel("MANUAL")).toBe("人工填写");
    expect(sourceLabel("AGENT")).toBe("Agent 发起");
    expect(sourceLabel("SCHEDULED")).toBe("定时扫描");
    expect(sourceLabel(undefined)).toBe("—");
  });
});
