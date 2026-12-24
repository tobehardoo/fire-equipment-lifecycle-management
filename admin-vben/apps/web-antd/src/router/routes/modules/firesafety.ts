import type { RouteRecordRaw } from 'vue-router';

const routes: RouteRecordRaw[] = [
  {
    meta: {
      authority: [
        'dashboard.view',
        'equipment.view',
        'request.view',
        'order.view',
        'todo.view',
        'inspection.view',
        'remediation.view',
        'facility.view',
        'facility.catalog.manage',
      ],
      icon: 'lucide:layout-dashboard',
      order: 1,
      title: '总览看板',
    },
    name: 'OverviewGroup',
    path: '/overview',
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
      // 保留旧直链与命名路由兼容（不在侧边栏重复展示，供旧业务组件内 <RouterLink :to="{ name }"> 使用）
      {
        component: () => import('#/views/firesafety/equipment/index.vue'),
        meta: { authority: ['equipment.view'], hideInMenu: true, title: '器材台账' },
        name: 'equipment',
        path: '/equipment',
      },
      {
        component: () => import('#/views/firesafety/coverage/index.vue'),
        meta: { authority: ['dashboard.view'], hideInMenu: true, title: '点位配备' },
        name: 'coverage',
        path: '/coverage',
      },
      {
        component: () => import('#/views/firesafety/purchase/index.vue'),
        meta: { authority: ['request.view', 'order.view'], hideInMenu: true, title: '采购流程' },
        name: 'purchase-workbench',
        path: '/purchase-workbench',
      },
      {
        meta: { authority: ['request.view', 'order.view'], hideInMenu: true, title: '采购申请' },
        name: 'purchase-requests',
        path: '/purchase-requests',
        redirect: (to) => ({ path: '/purchase-workbench', query: to.query }),
      },
      {
        component: () => import('#/views/firesafety/inspection/index.vue'),
        meta: { authority: ['todo.view', 'inspection.view', 'remediation.view'], hideInMenu: true, title: '巡检与整改' },
        name: 'inspection-workbench',
        path: '/inspection-workbench',
      },
      {
        component: () => import('#/views/firesafety/maintenance/index.vue'),
        meta: { authority: ['equipment.view', 'todo.view'], hideInMenu: true, title: '维保管理' },
        name: 'maintenance-workbench',
        path: '/maintenance-workbench',
      },
      {
        component: () => import('#/views/firesafety/facility-operations/index.vue'),
        meta: { authority: ['facility.view'], hideInMenu: true, title: '设施运行与停用' },
        name: 'facility-operations',
        path: '/facility-operations',
      },
      {
        component: () => import('#/views/firesafety/facility-catalog/index.vue'),
        meta: {
          authority: ['facility.view', 'facility.catalog.manage'],
          hideInMenu: true,
          title: '消防设施档案',
        },
        name: 'facility-catalog',
        path: '/facility-catalog',
      },
    ],
  },
  {
    component: () => import('#/views/firesafety/mobile-inspection/index.vue'),
    meta: {
      authority: ['inspection.view', 'inspection.submit'],
      hideInMenu: true,
      noBasicLayout: true,
      title: '扫码巡检',
    },
    name: 'mobile-inspection',
    path: '/mobile-inspection',
  },
  {
    meta: {
      authority: ['masterdata.manage'],
      icon: 'lucide:sliders-horizontal',
      order: 50,
      title: '基础配置',
    },
    name: 'SetupGroup',
    path: '/setup-group',
    children: [
      {
        component: () => import('#/views/firesafety/spatial/index.vue'),
        meta: {
          authority: ['masterdata.manage'],
          icon: 'lucide:network',
          title: '空间架构管理',
        },
        name: 'SpatialManagement',
        path: '/spatial-management',
      },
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
        component: () => import('#/views/firesafety/suppliers/index.vue'),
        meta: {
          authority: ['masterdata.manage'],
          icon: 'lucide:truck',
          title: '供应商管理',
        },
        name: 'SupplierManagement',
        path: '/suppliers',
      },
    ],
  },
  {
    meta: {
      authority: ['system.manage'],
      icon: 'lucide:shield-check',
      order: 60,
      title: '组织与系统管理',
    },
    name: 'OrgGroup',
    path: '/org-group',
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
      {
        component: () =>
          import('#/views/firesafety/agent-conversations/index.vue'),
        meta: {
          authority: ['system.manage'],
          icon: 'lucide:message-square-text',
          title: '智能助手对话记录',
        },
        name: 'AgentConversations',
        path: '/agent-conversations',
      },
    ],
  },
];

export default routes;
