import { createRouter, createWebHistory, type RouterHistory } from "vue-router";
import AdminLayout from "../layouts/AdminLayout.vue";
import { useAuthStore } from "../stores/auth";
import { ADMIN_PAGES, canOpenPage, landingPath } from "../navigation";

/**
 * base 必须与 vite.config.ts 的 base 一致（线上为 /admin/）。
 * 守卫每次跳转都先确认登录态与服务端有效权限，再按页面注册表判权。
 */
export function createAdminRouter(history: RouterHistory = createWebHistory("/admin/")) {
  const router = createRouter({
    history,
    routes: [
      {
        path: "/login",
        name: "login",
        component: () => import("../views/LoginView.vue"),
        meta: { title: "登录" },
      },
      {
        path: "/",
        component: AdminLayout,
        children: [
          { path: "", redirect: "/dashboard" },
          {
            path: "access",
            name: "access",
            component: () => import("../views/AccessStatusView.vue"),
            meta: { title: "访问权限" },
          },
          {
            path: "facility-operations",
            name: "facility-operations",
            component: () => import("../views/FacilityOperationsView.vue"),
            meta: { title: "设施运行与停用" },
          },
          {
            path: "facility-catalog",
            name: "facility-catalog",
            component: () => import("../views/FacilityCatalogView.vue"),
            meta: { title: "消防设施档案" },
          },
          {
            path: "equipment",
            name: "equipment",
            component: () => import("../views/EquipmentLedgerView.vue"),
            meta: { title: "器材台账", subtitle: "按风险排序，先处理最该处理的那台" },
          },
          {
            path: "purchase-workbench",
            name: "purchase-workbench",
            component: () => import("../views/PurchaseWorkbenchView.vue"),
            meta: { title: "采购与入库工作台" },
          },
          {
            path: "purchase-requests",
            name: "purchase-requests",
            redirect: { path: "/purchase-workbench", query: { stage: "request" } },
          },
          {
            path: "approvals",
            name: "approvals",
            redirect: { path: "/purchase-workbench", query: { stage: "approval" } },
          },
          {
            path: "purchase-orders",
            name: "purchase-orders",
            redirect: { path: "/purchase-workbench", query: { stage: "receipt" } },
          },
          {
            path: "inspection-workbench",
            name: "inspection-workbench",
            component: () => import("../views/InspectionWorkbenchView.vue"),
            meta: { title: "巡检与整改工作台" },
          },
          {
            path: "todos",
            name: "todos",
            redirect: { path: "/inspection-workbench", query: { stage: "todo" } },
          },
          {
            path: "dashboard",
            name: "dashboard",
            component: () => import("../views/OverviewDashboardView.vue"),
            meta: { title: "总览看板", subtitle: "合规总览、点位配备与历史趋势统一视图" },
          },
          {
            path: "remediations",
            name: "remediations",
            redirect: (to) => ({
              path: "/inspection-workbench",
              query: { stage: "remediation", ...(to.query.caseId ? { caseId: to.query.caseId } : {}) },
            }),
          },
          {
            path: "coverage",
            name: "coverage",
            redirect: (to) => ({ path: "/dashboard", query: { ...to.query, tab: "coverage" } }),
          },
          {
            path: "trends",
            name: "trends",
            redirect: (to) => ({ path: "/dashboard", query: { ...to.query, tab: "trends" } }),
          },
          {
            path: "mobile-inspection",
            name: "mobile-inspection",
            component: () => import("../views/MobileInspectionView.vue"),
            meta: { title: "扫码巡检", fieldWork: true },
          },
          {
            path: "equipment-setup",
            name: "equipment-setup",
            component: () => import("../views/EquipmentSetupView.vue"),
            meta: { title: "台账导入与巡检设置" },
          },
          {
            path: "org-departments",
            name: "org-departments",
            component: () => import("../views/DepartmentManagementView.vue"),
            meta: { title: "部门管理", subtitle: "维护部门与楼栋数据范围，查看部门下属角色与人员" },
          },
          {
            path: "org-roles",
            name: "org-roles",
            component: () => import("../views/RoleManagementView.vue"),
            meta: { title: "角色权限", subtitle: "统一定义业务角色与菜单动作权限，查看已分配人员" },
          },
          {
            path: "org-users",
            name: "org-users",
            component: () => import("../views/UserManagementView.vue"),
            meta: { title: "用户管理", subtitle: "按部门与角色管理业务人员、任职范围与认证账号" },
          },
          {
            path: "business-administration",
            name: "business-administration",
            component: () => import("../views/SystemManagementView.vue"),
            meta: { title: "系统配置与审计", subtitle: "菜单配置、数据字典、Agent API 与系统审计" },
          },
          {
            path: "scene-models",
            name: "scene-models",
            component: () => import("../views/SceneModelAssetsView.vue"),
            meta: { title: "三维模型资产" },
          },
        ],
      },
    ],
  });

  router.beforeEach(async (to) => {
    const auth = useAuthStore();
    const needsIdentity = !auth.resolved;
    if (needsIdentity) await auth.restore();
    else if (auth.isAuthenticated) await auth.refreshAccess();

    if (to.name === "login") {
      return auth.isAuthenticated ? { path: landingPath(auth.allow, auth.access?.menus) } : true;
    }
    if (!auth.isAuthenticated) {
      const redirect = to.fullPath === "/" ? undefined : to.fullPath;
      return { name: "login", query: redirect ? { redirect } : {} };
    }

    if (to.name === "access") return true;
    const page = ADMIN_PAGES.find((entry) => entry.to === to.path);
    if (!page || !canOpenPage(page, auth.allow)) {
      return { path: landingPath(auth.allow, auth.access?.menus) };
    }
    return true;
  });

  router.afterEach((to) => {
    const title = (to.meta.title as string | undefined) ?? "";
    document.title = title ? `${title} · 消防器材管理` : "消防器材管理";
  });

  return router;
}

export default createAdminRouter();
