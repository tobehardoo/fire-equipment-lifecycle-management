import { createRouter, createWebHistory } from "vue-router";
import type { Permission } from "@shared/src/role";
import AdminLayout from "../layouts/AdminLayout.vue";
import { useAuthStore } from "../stores/auth";

/**
 * base 必须与 vite.config.ts 的 base 一致（线上为 /admin/）。
 * 守卫每次跳转都先确保登录态已解析，再按 meta.permission 判权。
 */
const router = createRouter({
  history: createWebHistory("/admin/"),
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
        { path: "", redirect: "/equipment" },
        {
          path: "equipment",
          name: "equipment",
          component: () => import("../views/EquipmentLedgerView.vue"),
          meta: { title: "器材台账", subtitle: "按风险排序，先处理最该处理的那台" },
        },
        {
          path: "purchase-requests",
          name: "purchase-requests",
          component: () => import("../views/PurchaseRequestView.vue"),
          meta: { title: "采购申请", subtitle: "发起补库、新增点位或报废替换" },
        },
        {
          path: "approvals",
          name: "approvals",
          component: () => import("../views/ApprovalView.vue"),
          // 审批页同时承载"审批"与"转单"：安全员来审批，采购员来转单，
          // 两者都必须能进。守卫 below 按任一权限放行，页内按钮各自再收口。
          meta: {
            title: "审批",
            permissions: ["request.approve", "request.convert"] satisfies Permission[],
          },
        },
        {
          path: "purchase-orders",
          name: "purchase-orders",
          component: () => import("../views/PurchaseOrderView.vue"),
          meta: { title: "采购单", subtitle: "查看采购明细并登记器材入库", permission: "order.receive" },
        },
        {
          path: "todos",
          name: "todos",
          component: () => import("../views/TodoView.vue"),
          meta: { title: "待办" },
        },
        {
          path: "dashboard",
          name: "dashboard",
          component: () => import("../views/DashboardView.vue"),
          meta: { title: "合规看板" },
        },
      ],
    },
  ],
});

router.beforeEach(async (to) => {
  const auth = useAuthStore();
  if (!auth.resolved) {
    await auth.restore();
  }

  if (to.name === "login") {
    return auth.isAuthenticated ? { path: "/equipment" } : true;
  }

  if (!auth.isAuthenticated) {
    const redirect = to.fullPath === "/" ? undefined : to.fullPath;
    return { name: "login", query: redirect ? { redirect } : {} };
  }

  // 路由守卫与菜单保持一致，业务接口执行服务端授权。
  // permissions 是"任一满足即可"，用于审批页这种多角色共用的页面。
  const permissions = (to.meta.permissions ?? []) as Permission[];
  const single = to.meta.permission as Permission | undefined;
  const required = permissions.length ? permissions : single ? [single] : [];
  if (required.length && !required.some((item) => auth.allow(item))) {
    return { path: "/equipment" };
  }

  return true;
});

router.afterEach((to) => {
  const title = (to.meta.title as string | undefined) ?? "";
  document.title = title ? `${title} · 消防器材管理` : "消防器材管理";
});

export default router;
