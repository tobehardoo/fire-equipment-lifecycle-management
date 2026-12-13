import type { Permission } from "@shared/src/role";
import type { IconName } from "./components/VbenIcon.vue";

export type NavGroupKey = "overview" | "equipment" | "facility" | "setup" | "org";

export interface AdminPage {
  to: string;
  label: string;
  group: NavGroupKey;
  icon: IconName;
  permissions: Permission[];
  actions?: Permission[];
  anyRead?: Permission[];
  /** 绑定到后端 system_menu.page_key；缺省为路由路径去掉前导斜杠。 */
  menuKey?: string;
}

export interface NavGroup {
  key: NavGroupKey;
  label: string;
  items: AdminPage[];
}

export const NAV_GROUPS: Array<{ key: NavGroupKey; label: string }> = [
  { key: "overview", label: "总览看板" },
  { key: "equipment", label: "器材全生命周期" },
  { key: "facility", label: "消防设施" },
  { key: "setup", label: "基础与场景配置" },
  { key: "org", label: "组织与系统管理" },
];

export const ADMIN_PAGES: AdminPage[] = [
  { to: "/dashboard", label: "总览看板", group: "overview", icon: "dashboard", permissions: ["dashboard.view"] },
  { to: "/equipment", label: "器材台账", group: "equipment", icon: "equipment", permissions: ["equipment.view"] },
  { to: "/purchase-workbench", label: "采购与入库", group: "equipment", icon: "purchase", permissions: [], anyRead: ["request.view", "order.view"] },
  { to: "/inspection-workbench", label: "巡检与整改", group: "equipment", icon: "inspection", permissions: [], anyRead: ["todo.view", "inspection.view", "remediation.view"] },
  { to: "/mobile-inspection", label: "扫码巡检", group: "equipment", icon: "scan", permissions: ["inspection.view"] },
  { to: "/facility-operations", label: "设施运行与停用", group: "facility", icon: "facility", permissions: ["facility.view"] },
  { to: "/facility-catalog", label: "消防设施档案", group: "facility", icon: "archive", permissions: ["facility.view"] },
  { to: "/equipment-setup", label: "台账导入与巡检设置", group: "setup", icon: "setup", permissions: ["masterdata.manage"] },
  { to: "/spatial-management", label: "空间架构管理", group: "setup", icon: "setup", permissions: ["masterdata.manage"] },
  { to: "/scene-models", label: "三维模型资产", group: "setup", icon: "cube", permissions: ["lobby.model.manage"] },
  { to: "/org-departments", label: "部门管理", group: "org", icon: "department", permissions: ["system.manage"], menuKey: "business-administration" },
  { to: "/org-roles", label: "角色权限", group: "org", icon: "shield", permissions: ["system.manage"], menuKey: "business-administration" },
  { to: "/org-users", label: "用户管理", group: "org", icon: "users", permissions: ["system.manage"], menuKey: "business-administration" },
  { to: "/business-administration", label: "系统配置与审计", group: "org", icon: "settings", permissions: ["system.manage"] },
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
  return allowed
    .filter((page) => config.has(page.menuKey ?? page.to.slice(1)))
    .map((page) => {
      // 只有 1:1 对应的菜单允许由后端配置覆写展示标题；拆出的组织子菜单保持自身明确标题。
      const entry = page.menuKey ? undefined : config.get(page.to.slice(1));
      return entry ? { ...page, label: entry.label } : page;
    })
    .sort((a, b) => {
      const orderA = config.get(a.menuKey ?? a.to.slice(1))!.order;
      const orderB = config.get(b.menuKey ?? b.to.slice(1))!.order;
      return orderA - orderB;
    });
}

export function visibleNavGroups(allow: (permission: Permission) => boolean,
  menus?: Array<{ key: string; label: string; order: number }>): NavGroup[] {
  const pages = visiblePages(allow, menus);
  const byGroup = new Map<NavGroupKey, AdminPage[]>();
  for (const page of pages) {
    const list = byGroup.get(page.group) ?? [];
    list.push(page);
    byGroup.set(page.group, list);
  }
  return NAV_GROUPS
    .map((group) => ({ ...group, items: byGroup.get(group.key) ?? [] }))
    .filter((group) => group.items.length > 0);
}

export function landingPath(allow: (permission: Permission) => boolean,
  menus?: Array<{ key: string; label: string; order: number }>): string {
  const groups = visibleNavGroups(allow, menus);
  return groups[0]?.items[0]?.to ?? "/access";
}
