import type { RouteRecordRaw } from 'vue-router';

const routes: RouteRecordRaw[] = [
  {
    meta: {
      icon: 'lucide:layout-dashboard',
      order: 1,
      title: '总览看板',
    },
    name: 'OverviewGroup',
    path: '/overview',
    redirect: '/dashboard',
    children: [
      {
        component: () => import('#/views/firesafety/overview/index.vue'),
        meta: {
          affixTab: true,
          authority: ['dashboard.view'],
          icon: 'lucide:pie-chart',
          title: '总览看板',
        },
        name: 'OverviewDashboard',
        path: '/dashboard',
      },
      {
        meta: {
          authority: ['dashboard.view'],
          hideInMenu: true,
          title: '点位配备',
        },
        name: 'LegacyCoverageRedirect',
        path: '/coverage',
        redirect: (to) => ({ path: '/dashboard', query: { ...to.query, tab: 'coverage' } }),
      },
      {
        meta: {
          authority: ['dashboard.view'],
          hideInMenu: true,
          title: '合规趋势',
        },
        name: 'LegacyTrendsRedirect',
        path: '/trends',
        redirect: (to) => ({ path: '/dashboard', query: { ...to.query, tab: 'trends' } }),
      },
    ],
  },
  {
    meta: {
      icon: 'lucide:package',
      order: 2,
      title: '器材全生命周期',
    },
    name: 'EquipmentGroup',
    path: '/equipment-group',
    redirect: '/equipment',
    children: [
      {
        component: () => import('@legacy-admin/views/EquipmentLedgerView.vue'),
        meta: {
          authority: ['equipment.view'],
          icon: 'lucide:box',
          title: '器材台账',
        },
        name: 'EquipmentLedger',
        path: '/equipment',
      },
      {
        component: () => import('@legacy-admin/views/PurchaseWorkbenchView.vue'),
        meta: {
          authority: ['request.view', 'order.view'],
          icon: 'lucide:shopping-cart',
          title: '采购与入库',
        },
        name: 'PurchaseWorkbench',
        path: '/purchase-workbench',
      },
      {
        component: () => import('@legacy-admin/views/InspectionWorkbenchView.vue'),
        meta: {
          authority: ['todo.view', 'inspection.view', 'remediation.view'],
          icon: 'lucide:clipboard-check',
          title: '巡检与整改',
        },
        name: 'InspectionWorkbench',
        path: '/inspection-workbench',
      },
      {
        component: () => import('@legacy-admin/views/MobileInspectionView.vue'),
        meta: {
          authority: ['inspection.view'],
          icon: 'lucide:scan-line',
          title: '扫码巡检',
        },
        name: 'MobileInspection',
        path: '/mobile-inspection',
      },
    ],
  },
  {
    meta: {
      icon: 'lucide:flame',
      order: 3,
      title: '消防设施',
    },
    name: 'FacilityGroup',
    path: '/facility-group',
    redirect: '/facility-operations',
    children: [
      {
        component: () => import('@legacy-admin/views/FacilityOperationsView.vue'),
        meta: {
          authority: ['facility.view'],
          icon: 'lucide:activity',
          title: '设施运行与停用',
        },
        name: 'FacilityOperations',
        path: '/facility-operations',
      },
      {
        component: () => import('@legacy-admin/views/FacilityCatalogView.vue'),
        meta: {
          authority: ['facility.view'],
          icon: 'lucide:file-text',
          title: '消防设施档案',
        },
        name: 'FacilityCatalog',
        path: '/facility-catalog',
      },
    ],
  },
  {
    meta: {
      icon: 'lucide:sliders-horizontal',
      order: 4,
      title: '基础与场景配置',
    },
    name: 'SetupGroup',
    path: '/setup-group',
    redirect: '/equipment-setup',
    children: [
      {
        component: () => import('@legacy-admin/views/EquipmentSetupView.vue'),
        meta: {
          authority: ['masterdata.manage'],
          icon: 'lucide:upload',
          title: '台账导入与巡检设置',
        },
        name: 'EquipmentSetup',
        path: '/equipment-setup',
      },
      {
        component: () => import('@legacy-admin/views/SceneModelAssetsView.vue'),
        meta: {
          authority: ['lobby.model.manage'],
          icon: 'lucide:layers',
          title: '三维模型资产',
        },
        name: 'SceneModelAssets',
        path: '/scene-models',
      },
    ],
  },
  {
    meta: {
      icon: 'lucide:shield-check',
      order: 5,
      title: '组织与系统管理',
    },
    name: 'OrgGroup',
    path: '/org-group',
    redirect: '/org-departments',
    children: [
      {
        component: () => import('@legacy-admin/views/DepartmentManagementView.vue'),
        meta: {
          authority: ['system.manage'],
          icon: 'lucide:building-2',
          title: '部门管理',
        },
        name: 'DepartmentManagement',
        path: '/org-departments',
      },
      {
        component: () => import('@legacy-admin/views/RoleManagementView.vue'),
        meta: {
          authority: ['system.manage'],
          icon: 'lucide:shield',
          title: '角色权限',
        },
        name: 'RoleManagement',
        path: '/org-roles',
      },
      {
        component: () => import('@legacy-admin/views/UserManagementView.vue'),
        meta: {
          authority: ['system.manage'],
          icon: 'lucide:users',
          title: '用户管理',
        },
        name: 'UserManagement',
        path: '/org-users',
      },
      {
        component: () => import('@legacy-admin/views/SystemManagementView.vue'),
        meta: {
          authority: ['system.manage'],
          icon: 'lucide:settings',
          title: '系统配置与审计',
        },
        name: 'SystemManagement',
        path: '/business-administration',
      },
    ],
  },
];

export default routes;
