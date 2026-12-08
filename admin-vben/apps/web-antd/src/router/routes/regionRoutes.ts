import type { RouteRecordRaw } from 'vue-router';

import type { RegionNode } from '#/api/firesafety/spatial';

/**
 * 按数据库启用的区域动态生成与「总览看板 / 基础配置 / 组织系统管理」平级的区域菜单，
 * 每个区域下固定包含 6 个空间强相关的业务子菜单。
 */
export function buildRegionRoutes(regions: RegionNode[]): RouteRecordRaw[] {
  return regions
    .filter((region) => region.enabled)
    .map((region, index) => {
      const code = region.code;
      const basePath = `/region/${code}`;
      return {
        children: [
          {
            component: () => import('@legacy-admin/views/EquipmentLedgerView.vue'),
            meta: {
              authority: ['equipment.view'],
              icon: 'lucide:box',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              title: '器材台账',
            },
            name: `Region_${code}_Equipment`,
            path: `${basePath}/equipment`,
          },
          {
            component: () => import('@legacy-admin/views/CoverageView.vue'),
            meta: {
              authority: ['dashboard.view'],
              icon: 'lucide:map-pinned',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              title: '点位配备',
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
              title: '采购流程',
            },
            name: `Region_${code}_Purchase`,
            path: `${basePath}/purchase`,
          },
          {
            component: () => import('@legacy-admin/views/InspectionWorkbenchView.vue'),
            meta: {
              authority: ['todo.view', 'inspection.view', 'remediation.view'],
              icon: 'lucide:clipboard-check',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              title: '巡检与整改',
            },
            name: `Region_${code}_Inspection`,
            path: `${basePath}/inspection`,
          },
          {
            component: () => import('@legacy-admin/views/FacilityOperationsView.vue'),
            meta: {
              authority: ['facility.view'],
              icon: 'lucide:activity',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              title: '设施运行与停用',
            },
            name: `Region_${code}_FacilityOps`,
            path: `${basePath}/facility-operations`,
          },
          {
            component: () => import('@legacy-admin/views/FacilityCatalogView.vue'),
            meta: {
              authority: ['facility.view'],
              icon: 'lucide:file-text',
              regionCode: code,
              regionId: region.id,
              regionName: region.name,
              title: '消防设施档案',
            },
            name: `Region_${code}_FacilityCatalog`,
            path: `${basePath}/facility-catalog`,
          },
        ],
        meta: {
          icon: 'lucide:map-pin',
          order: 10 + index,
          regionCode: code,
          regionId: region.id,
          title: region.name,
        },
        name: `RegionGroup_${code}`,
        path: basePath,
        redirect: `${basePath}/equipment`,
      };
    });
}
