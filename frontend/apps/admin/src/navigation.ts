import type { Permission } from "@shared/src/role";

interface AdminPage {
  to: string;
  label: string;
  permissions: Permission[];
  actions?: Permission[];
  anyRead?: Permission[];
}

export const ADMIN_PAGES: AdminPage[] = [
  { to: "/facility-operations", label: "设施运行与停用", permissions: ["facility.view"] },
  { to: "/facility-catalog", label: "消防设施档案", permissions: ["facility.view"] },
  { to: "/equipment", label: "器材台账", permissions: ["equipment.view"] },
  { to: "/purchase-workbench", label: "采购与入库工作台", permissions: [], anyRead: ["request.view", "order.view"] },
  { to: "/purchase-requests", label: "采购申请", permissions: ["request.view"] },
  { to: "/approvals", label: "审批", permissions: ["request.view"], actions: ["request.approve", "request.convert"] },
  { to: "/purchase-orders", label: "采购单", permissions: ["order.view"] },
  { to: "/inspection-workbench", label: "巡检与整改工作台", permissions: [], anyRead: ["todo.view", "inspection.view", "remediation.view"] },
  { to: "/todos", label: "待办", permissions: ["todo.view"] },
  { to: "/mobile-inspection", label: "扫码巡检", permissions: ["inspection.view"] },
  { to: "/remediations", label: "巡检整改", permissions: ["remediation.view"] },
  { to: "/coverage", label: "点位配备", permissions: ["dashboard.view"] },
  { to: "/dashboard", label: "合规看板", permissions: ["dashboard.view"] },
  { to: "/trends", label: "合规趋势", permissions: ["dashboard.view"] },
  { to: "/equipment-setup", label: "台账导入与巡检设置", permissions: ["masterdata.manage"] },
  { to: "/business-administration", label: "系统管理", permissions: ["system.manage"] },
  { to: "/scene-models", label: "三维模型资产", permissions: ["lobby.model.manage"] },
];

export function canOpenPage(page: AdminPage, allow: (permission: Permission) => boolean): boolean {
  return page.permissions.every((permission) => allow(permission))
    && (!page.anyRead || page.anyRead.some((permission) => allow(permission)))
    && (!page.actions || page.actions.some((permission) => allow(permission)));
}

export function visiblePages(allow: (permission: Permission) => boolean,
  menus?: Array<{ key: string; label: string; order: number }>): AdminPage[] {
  const allowed = ADMIN_PAGES.filter((page) => canOpenPage(page, allow));
  if (!menus) return allowed;
  const config = new Map(menus.map((menu) => [menu.key, menu]));
  return allowed.filter((page) => config.has(page.to.slice(1)))
    .map((page) => ({ ...page, label: config.get(page.to.slice(1))!.label }))
    .sort((a, b) => config.get(a.to.slice(1))!.order - config.get(b.to.slice(1))!.order);
}

export function landingPath(allow: (permission: Permission) => boolean,
  menus?: Array<{ key: string; label: string; order: number }>): string {
  return visiblePages(allow, menus)[0]?.to ?? "/access";
}
