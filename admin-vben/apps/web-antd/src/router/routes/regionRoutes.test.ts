import { describe, expect, it } from 'vitest';

import { buildRegionRoutes } from './regionRoutes';

describe('buildRegionRoutes', () => {
  it('仅为启用片区生成路由并区分多片区 Tab 标题与权限并集', () => {
    const routes = buildRegionRoutes([
      { buildings: [], code: 'east', enabled: true, id: 1, name: '东区', sortOrder: 10 },
      { buildings: [], code: 'off', enabled: false, id: 2, name: '停用区', sortOrder: 20 },
    ]);

    expect(routes).toHaveLength(1);
    const east = routes[0]!;
    expect(east.path).toBe('/region/east');
    expect(east.redirect).toBeUndefined();
    expect(east.meta?.authority).toContain('equipment.view');
    expect(east.meta?.authority).toContain('facility.catalog.manage');

    const titles = (east.children ?? []).map((c) => c.meta?.title);
    expect(titles).toContain('东区 · 器材台账');
    expect(titles).toContain('东区 · 维保管理');
    expect(titles).toContain('东区 · 消防设施档案');

    const catalog = (east.children ?? []).find((c) => c.path === '/region/east/facility-catalog');
    expect(catalog?.meta?.authority).toEqual(['facility.view', 'facility.catalog.manage']);
  });
});
