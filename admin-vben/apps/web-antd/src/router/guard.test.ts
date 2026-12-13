import { describe, expect, it } from 'vitest';

import { normalizeAccessibleMenus, resolveFirstAccessiblePath } from './guardHelpers';

describe('guard helpers', () => {
  it('裁剪空目录并为片区子菜单还原简洁侧边栏标题', () => {
    const menus = normalizeAccessibleMenus([
      {
        children: [
          { name: '东区 · 器材台账', path: '/region/east/equipment' },
          { name: '东区 · 采购流程', path: '/region/east/purchase' },
        ],
        name: '东区',
        path: '/region/east',
      },
      {
        children: [],
        name: '组织与系统管理',
        path: '/org-group',
      },
    ] as any);

    expect(menus).toHaveLength(1);
    expect(menus[0]?.children?.map((c) => c.name)).toEqual(['器材台账', '采购流程']);
  });

  it('无 dashboard.view 时自动回退至首个可访问叶子路由', () => {
    const routes = [
      {
        children: [
          { meta: { hideInMenu: true }, path: '/equipment' },
          { meta: {}, path: '/region/east/inspection' },
        ],
        path: '/region/east',
      },
    ] as any;

    expect(resolveFirstAccessiblePath(routes, '/dashboard')).toBe('/region/east/inspection');
    expect(resolveFirstAccessiblePath([], '/dashboard')).toBe('/403');
  });
});
