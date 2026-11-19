/**
 * 业务角色与能力矩阵。角色取值以 CONTEXT.md「角色」词条为准，不允许扩展
 * warehouse / sales 这类旧域角色（UserRoleEnum 的残留待单独修复）。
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
  | "inspection.submit"
  | "todo.handle"
  | "request.create"
  | "request.approve"
  | "request.convert"
  | "order.receive"
  | "dashboard.view"
  | "masterdata.manage";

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
 * 角色为 null 表示"业务库未建档或不可用"（ADR 0010），一律降级为只读：
 * 拒绝比猜一个角色安全。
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

/** 认证服务返回的身份；role 为 null 时前端进入只读模式。 */
export interface CurrentUser {
  /** 认证库 auth_users.user_id（u-xxx），只用于会话标识。 */
  userId: string;
  username: string;
  role: Role | null;
  /** 业务库 app_user.id，写操作留痕必须用它；与 userId 不是同一套编号。 */
  businessUserId: number | null;
}
