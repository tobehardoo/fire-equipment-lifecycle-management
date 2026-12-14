import type { RouteRecordRaw } from 'vue-router';

import type { RegionNode } from '#/api/firesafety/spatial';

/**
 * 按数据库启用的片区动态生成与「总览看板 / 基础配置 / 组织系统管理」平级的片区菜单，
 * 每个片区下固定包含 6 个空间强相关的业务子菜单。
 */
export function buildRegionRoutes(regions: RegionNode[]): RouteRecordRaw[] {
  return regions
    .filter((region) => region.enabled)
    .map((region, index) => {
      const code = region.code;
      const basePath = `/region/${code}`;
      const prefix = `${region.name} · `;
      return {
        children: [
          {
            component: () => import('#/views/firesafety/equipment/index.vue'),
            meta: {
              authority: ['equipment.view'],
              icon: 'lucide:box',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              shortTitle: '器材台账',
              title: `${prefix}器材台账`,
            },
            name: `Region_${code}_Equipment`,
            path: `${basePath}/equipment`,
          },
          {
            component: () => import('#/views/firesafety/coverage/index.vue'),
            meta: {
              authority: ['dashboard.view'],
              icon: 'lucide:map-pinned',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              shortTitle: '点位配备',
              title: `${prefix}点位配备`,
            },
            name: `Region_${code}_Coverage`,
            path: `${basePath}/coverage`,
          },
          {
            component: () => import('#/views/firesafety/purchase/index.vue'),
            meta: {
              authority: ['request.view', 'order.view'],
              icon: 'lucide:shopping-cart',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              shortTitle: '采购流程',
              title: `${prefix}采购流程`,
            },
            name: `Region_${code}_Purchase`,
            path: `${basePath}/purchase`,
          },
          {
            component: () => import('#/views/firesafety/inspection/index.vue'),
            meta: {
              authority: ['todo.view', 'inspection.view', 'remediation.view'],
              icon: 'lucide:clipboard-check',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              shortTitle: '巡检与整改',
              title: `${prefix}巡检与整改`,
            },
            name: `Region_${code}_Inspection`,
            path: `${basePath}/inspection`,
          },
          {
            component: () => import('#/views/firesafety/maintenance/index.vue'),
            meta: {
              authority: ['equipment.view', 'todo.view'],
              icon: 'lucide:wrench',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              shortTitle: '维保管理',
              title: `${prefix}维保管理`,
            },
            name: `Region_${code}_Maintenance`,
            path: `${basePath}/maintenance`,
          },
          {
            component: () => import('#/views/firesafety/facility-operations/index.vue'),
            meta: {
              authority: ['facility.view'],
              icon: 'lucide:activity',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              shortTitle: '设施运行与停用',
              title: `${prefix}设施运行与停用`,
            },
            name: `Region_${code}_FacilityOps`,
            path: `${basePath}/facility-operations`,
          },
          {
            component: () => import('#/views/firesafety/facility-catalog/index.vue'),
            meta: {
              authority: ['facility.view', 'facility.catalog.manage'],
              icon: 'lucide:file-text',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              shortTitle: '消防设施档案',
              title: `${prefix}消防设施档案`,
            },
            name: `Region_${code}_FacilityCatalog`,
            path: `${basePath}/facility-catalog`,
          },
        ],
        meta: {
          authority: [
            'equipment.view',
            'dashboard.view',
            'request.view',
            'order.view',
            'todo.view',
            'inspection.view',
            'remediation.view',
            'facility.view',
            'facility.catalog.manage',
          ],
          icon: 'lucide:map-pin',
          order: 10 + index,
          regionCode: code,
          regionId: region.id,
          title: region.name,
        },
        name: `RegionGroup_${code}`,
        path: basePath,
      };
    });
}
