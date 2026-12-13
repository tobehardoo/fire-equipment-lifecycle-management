import { ADMIN_PAGES } from "./navigation";
import type { ManagedMenu, ManagementOverview } from "./api/systemManagement";

export interface PermissionNode {
  key: string;
  label: string;
}

export interface MenuPermissionNode {
  key: string;
  label: string;
  permissions: PermissionNode[];
}

export interface PermissionGroup {
  label: string;
  menus: MenuPermissionNode[];
}

const ACTION_MENU: Record<string, string> = {
  "facility.catalog.manage": "facility-catalog",
  "lobby.model.manage": "scene-models",
  "masterdata.manage": "equipment-setup",
};

const DOMAIN_MENU: Record<string, string> = {
  facility: "facility-operations",
  equipment: "equipment",
  inspection: "mobile-inspection",
  remediation: "inspection-workbench",
  todo: "inspection-workbench",
  request: "purchase-workbench",
  order: "purchase-workbench",
  dashboard: "dashboard",
};

const ACTION_PREREQUISITES: Record<string, string[]> = {
  "request.approve": ["request.view"],
  "request.convert": ["request.view"],
  "order.receive": ["order.view"],
  "remediation.assign": ["remediation.view"],
  "remediation.work": ["remediation.view"],
  "remediation.review": ["remediation.view"],
};

export function rolePermissionTree(menus: ManagedMenu[], permissions: ManagementOverview["permissions"]): PermissionGroup[] {
  const registered = new Map(ADMIN_PAGES.map((page) => [page.to.slice(1), page]));
  const byMenu = new Map<string, PermissionNode[]>();
  for (const permission of permissions) {
    if (permission.platform) continue;
    const menu = ACTION_MENU[permission.key] ?? DOMAIN_MENU[permission.key.split(".")[0] ?? ""];
    const key = menu && registered.has(menu) ? menu : "other";
    byMenu.set(key, [...(byMenu.get(key) ?? []), permission]);
  }
  const groups = new Map<string, MenuPermissionNode[]>();
  const menuList = [...menus].sort((left, right) => left.order - right.order);
  for (const menu of menuList) {
    if (!registered.has(menu.key)) continue;
    const actions = byMenu.get(menu.key);
    if (!actions?.length) continue;
    groups.set(menu.group, [...(groups.get(menu.group) ?? []),
      { key: menu.key, label: menu.label, permissions: actions }]);
    byMenu.delete(menu.key);
  }
  for (const [key, actions] of byMenu) {
    if (!actions.length) continue;
    const page = registered.get(key);
    groups.set("其他", [...(groups.get("其他") ?? []),
      { key, label: page?.label ?? "未关联页面的动作", permissions: actions }]);
  }
  return [...groups].map(([label, entries]) => ({ label, menus: entries }));
}

export function toggleMenuPermissions(selected: string[], menu: MenuPermissionNode, checked: boolean): string[] {
  let values = selected;
  for (const permission of menu.permissions) {
    values = toggleRolePermission(values, permission.key, checked);
  }
  return values;
}

function requiredPagePermissions(key: string): string[] {
  const menu = ACTION_MENU[key] ?? DOMAIN_MENU[key.split(".")[0] ?? ""];
  const pageRequirements = ADMIN_PAGES.find((page) => page.to === `/${menu}`)?.permissions ?? [];
  const prerequisites = new Set([...pageRequirements, ...(ACTION_PREREQUISITES[key] ?? [])]);
  prerequisites.delete(key);
  return [...prerequisites];
}

export function toggleRolePermission(selected: string[], key: string, checked: boolean): string[] {
  const values = new Set(selected);
  if (checked) {
    values.add(key);
    for (const prerequisite of requiredPagePermissions(key)) values.add(prerequisite);
  } else {
    values.delete(key);
    for (const permission of values) {
      if (requiredPagePermissions(permission).includes(key)) values.delete(permission);
    }
  }
  return [...values];
}
