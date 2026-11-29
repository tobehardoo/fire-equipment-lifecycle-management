<script setup lang="ts">
import { computed, onMounted, onUnmounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import type { Permission } from "@shared/src/role";
import { useAuthStore } from "../stores/auth";
import { useTodoBadgeStore } from "../stores/todoBadge";
import "../styles/enterprise.css";

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const badge = useTodoBadgeStore();

// 待办角标 60s 轮询：系统不做推送（ADR 0004），角度靠轮询与页面刷新保持
const BADGE_POLL_MS = 60_000;
let badgeTimer: ReturnType<typeof setInterval> | null = null;

onMounted(() => {
  badge.refresh();
  badgeTimer = setInterval(() => badge.refresh(), BADGE_POLL_MS);
});

onUnmounted(() => {
  if (badgeTimer) clearInterval(badgeTimer);
});

const title = computed(() => (route.meta.title as string | undefined) ?? "");
const subtitle = computed(() => (route.meta.subtitle as string | undefined) ?? "");

const navItems: Array<{ to: string; label: string; permission?: Permission; permissions?: Permission[] }> = [
  { to: "/facility-operations", label: "设施运行与停用" },
  { to: "/facility-catalog", label: "消防设施档案" },
  { to: "/equipment", label: "器材台账" },
  { to: "/purchase-requests", label: "采购申请" },
  {
    to: "/approvals",
    label: "审批",
    // 安全员审批、采购员转单，两者都要能看到入口
    permissions: ["request.approve", "request.convert"],
  },
  { to: "/purchase-orders", label: "采购单", permission: "order.receive" },
  { to: "/todos", label: "待办" }, // B5: 挂 /api/todos/count 角标
  { to: "/mobile-inspection", label: "扫码巡检", permission: "inspection.submit" },
  { to: "/remediations", label: "巡检整改" },
  { to: "/coverage", label: "点位配备" },
  { to: "/dashboard", label: "合规看板" },
  { to: "/trends", label: "合规趋势" },
  { to: "/equipment-setup", label: "台账导入与巡检设置", permission: "masterdata.manage" },
  { to: "/business-administration", label: "权限与审计", permission: "masterdata.manage" },
];

// 菜单与路由守卫使用同一套角色权限。
const visibleNav = computed(() =>
  navItems.filter((item) => {
    if (item.permissions) return item.permissions.some((permission) => auth.allow(permission));
    return !item.permission || auth.allow(item.permission);
  }),
);

async function signOut() {
  await auth.signOut();
  await router.replace({ name: "login" });
}
</script>

<template>
  <div class="shell" :class="{ 'field-work': route.meta.fieldWork }">
    <aside class="nav">
      <div class="brand">
        消防器材管理
        <small>FIRE EQUIPMENT</small>
      </div>
      <nav class="nav-list">
        <RouterLink
          v-for="item in visibleNav"
          :key="item.to"
          :to="item.to"
          class="nav-item"
          active-class="on"
        >
          <span>{{ item.label }}</span>
          <span v-if="item.to === '/todos' && badge.pending > 0" class="nav-badge alert">
            {{ badge.pending }}
          </span>
        </RouterLink>
      </nav>

      <div class="nav-foot">
        <div class="who">
          <span class="name">{{ auth.user?.username ?? "未登录" }}</span>
          <span class="role" :class="{ unknown: auth.isReadOnly }">{{ auth.roleLabel }}</span>
        </div>
        <button type="button" class="sign-out" @click="signOut">退出</button>
      </div>
    </aside>

    <section class="content">
      <header class="topbar">
        <div>
          <h1 class="page-title">{{ title }}</h1>
          <p v-if="subtitle" class="page-sub">{{ subtitle }}</p>
        </div>
      </header>

      <p v-if="auth.isReadOnly" class="readonly">
        当前账号在业务库中没有人员档案，或业务库暂时不可用——已降级为只读，所有处置与审批动作不可用。
      </p>

      <main class="body">
        <RouterView />
      </main>
    </section>
  </div>
</template>

<style scoped>
.nav-list { overflow-y: auto; min-height: 0; }
.nav-foot {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-2);
}

.who {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.name {
  font-size: var(--text-xs);
  color: #dbe5f4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.role {
  font-size: 10px;
  letter-spacing: 0.04em;
  color: var(--color-nav-badge-ink);
}

.role.unknown {
  color: var(--color-nav-badge-alert-ink);
}

.sign-out {
  padding: 0;
  font-size: 11px;
  color: #6b7c99;
  background: none;
  border: none;
  cursor: pointer;
}

.sign-out:hover {
  color: var(--color-nav-ink-hover);
}

.readonly {
  margin: 0 var(--space-7) var(--space-4);
  padding: 9px 12px;
  font-size: var(--text-sm);
  line-height: var(--leading-base);
  color: var(--risk-soon);
  background: color-mix(in srgb, var(--risk-soon) 7%, #fff);
  border: 1px solid color-mix(in srgb, var(--risk-soon) 25%, #fff);
  border-radius: var(--radius-sm);
}
</style>
