/**
 * 四种既有业务角色及迁移对照矩阵。
 * 后台当前能力取自 /api/access/me，可由多个部门任职及自定义角色共同提供。
 */
export const ROLES = ["admin", "safety_officer", "inspector", "purchaser"] as const;

export type Role = (typeof ROLES)[number];

export const ROLE_LABELS: Record<Role, string> = {
  admin: "管理员",
  safety_officer: "安全员",
  inspector: "巡检员",
  purchaser: "采购员",
};

export type Permission =
  | "equipment.view"
  | "equipment.dispose"
  | "equipment.scrap"
  | "inspection.view"
  | "inspection.submit"
  | "todo.view"
  | "todo.handle"
  | "request.view"
  | "request.create"
  | "request.approve"
  | "request.convert"
  | "order.view"
  | "order.receive"
  | "remediation.view"
  | "remediation.assign"
  | "remediation.work"
  | "remediation.review"
  | "facility.view"
  | "facility.catalog.manage"
  | "facility.report"
  | "facility.replay"
  | "facility.verify"
  | "facility.plan"
  | "facility.approve"
  | "facility.execute"
  | "facility.work"
  | "facility.restore"
  | "facility.close"
  | "dashboard.view"
  | "masterdata.manage"
  | "lobby.model.manage"
  | "system.manage";

export const ROLE_PERMISSIONS: Record<Role, readonly Permission[]> = {
  admin: [
    "equipment.view",
    "equipment.dispose",
    "equipment.scrap",
    "inspection.submit",
    "todo.handle",
    "request.create",
    "request.approve",
    "request.convert",
    "order.receive",
    "dashboard.view",
    "masterdata.manage",
    "lobby.model.manage",
  ],
  // 安全员：对器材发起处置、审批采购申请（CONTEXT.md「安全员」）。
  safety_officer: [
    "equipment.view",
    "equipment.dispose",
    "equipment.scrap",
    "request.create",
    "request.approve",
    "dashboard.view",
  ],
  // 巡检员：执行巡检、处理待办，不改变器材生命周期阶段。
  inspector: ["equipment.view", "inspection.submit", "todo.handle", "request.create", "dashboard.view"],
  // 采购员：申请转采购单与收货。
  purchaser: ["equipment.view", "request.create", "request.convert", "order.receive", "dashboard.view"],
};

/**
 * 既有角色矩阵的兼容查询。后台页面使用服务端的当前权限集合。
 */
export function can(role: Role | null | undefined, permission: Permission): boolean {
  if (!role) return false;
  return ROLE_PERMISSIONS[role]?.includes(permission) ?? false;
}

export function isRole(value: unknown): value is Role {
  return typeof value === "string" && (ROLES as readonly string[]).includes(value);
}

/** 来源字段三值域，多处视图共用一个映射，避免折叠丢失语义。 */
export const SOURCE_LABELS: Record<string, string> = {
  MANUAL: "人工填写",
  AGENT: "Agent 发起",
  SCHEDULED: "定时扫描",
};

export function sourceLabel(value: string | null | undefined): string {
  if (!value) return "—";
  return SOURCE_LABELS[value] ?? value;
}

/** 认证服务返回的身份；部门任职和有效权限由独立的授权接口提供。 */
export interface CurrentUser {
  /** 认证库 auth_users.user_id（u-xxx），只用于会话标识。 */
  userId: string;
  username: string;
  role: Role | null;
  /** 业务库 app_user.id，写操作留痕必须用它；与 userId 不是同一套编号。 */
  businessUserId: number | null;
}
