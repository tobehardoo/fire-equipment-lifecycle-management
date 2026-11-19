import { createRouter, createWebHistory } from "vue-router";
import AdminLayout from "../layouts/AdminLayout.vue";

/**
 * base 必须与 vite.config.ts 的 base 一致（线上为 /admin/）。
 * B2 将在此处接入登录守卫：未登录 → /login。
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
          meta: { title: "审批" },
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

router.afterEach((to) => {
  const title = (to.meta.title as string | undefined) ?? "";
  document.title = title ? `${title} · 消防器材管理` : "消防器材管理";
});

export default router;
