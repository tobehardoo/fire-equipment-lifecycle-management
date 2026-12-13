import type { MenuRecordRaw } from '@vben/types';
import type { RouteRecordRaw } from 'vue-router';

/**
 * 裁剪空分组目录，并为片区子菜单保留简洁侧边栏标题（Tabbar 仍用带片区前缀的 meta.title）。
 */
export function normalizeAccessibleMenus(menus: MenuRecordRaw[]): MenuRecordRaw[] {
  const result: MenuRecordRaw[] = [];
  for (const menu of menus) {
    if (menu.children && menu.children.length > 0) {
      const children = normalizeAccessibleMenus(menu.children).map((child) => {
        const prefix = `${menu.name} · `;
        return child.name.startsWith(prefix)
          ? { ...child, name: child.name.slice(prefix.length) }
          : child;
      });
      if (children.length > 0) {
        result.push({ ...menu, children });
      }
      continue;
    }
    if (
      menu.path === '/overview' ||
      menu.path === '/setup-group' ||
      menu.path === '/org-group' ||
      /^\/region\/[^/]+$/.test(menu.path)
    ) {
      continue;
    }
    result.push(menu);
  }
  return result;
}

/**
 * 在当前用户可访问的路由树中找到第一个真实可落地的叶子路径，防止无 dashboard.view 权限时 404。
 */
export function resolveFirstAccessiblePath(
  routes: RouteRecordRaw[],
  preferredPath?: string,
): string {
  const leaves: string[] = [];
  const walk = (list: RouteRecordRaw[]) => {
    for (const r of list) {
      if (r.children && r.children.length > 0) {
        walk(r.children);
      } else if (r.path && !r.meta?.hideInMenu) {
        leaves.push(r.path);
      }
    }
  };
  walk(routes);
  if (preferredPath && leaves.includes(preferredPath)) {
    return preferredPath;
  }
  return leaves[0] || '/403';
}
