<script setup lang="ts">
import { computed, onMounted, onUnmounted } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useAuthStore } from "../stores/auth";
import { useTodoBadgeStore } from "../stores/todoBadge";
import { visibleNavGroups } from "../navigation";
import "../styles/enterprise.css";

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const badge = useTodoBadgeStore();

// 待办角标 60s 轮询：系统不做推送（ADR 0004），角度靠轮询与页面刷新保持
const BADGE_POLL_MS = 60_000;
let badgeTimer: ReturnType<typeof setInterval> | null = null;

onMounted(() => {
  if (auth.allow("todo.view")) badge.refresh();
  badgeTimer = setInterval(() => {
    if (auth.allow("todo.view")) badge.refresh();
  }, BADGE_POLL_MS);
});

onUnmounted(() => {
  if (badgeTimer) clearInterval(badgeTimer);
});

const title = computed(() => (route.meta.title as string | undefined) ?? "");
const subtitle = computed(() => (route.meta.subtitle as string | undefined) ?? "");

const navGroups = computed(() => visibleNavGroups(auth.allow, auth.access?.menus));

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
      <nav class="nav-list" aria-label="后台导航">
        <div v-for="group in navGroups" :key="group.key" class="nav-group">
          <div class="nav-group-label">{{ group.label }}</div>
          <RouterLink
            v-for="item in group.items"
            :key="item.to"
            :to="item.to"
            class="nav-item"
            active-class="on"
          >
            <span>{{ item.label }}</span>
            <span v-if="item.to === '/inspection-workbench' && badge.pending > 0" class="nav-badge alert">
              {{ badge.pending }}
            </span>
          </RouterLink>
        </div>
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

      <p v-if="auth.accessError && route.name !== 'access'" class="readonly" role="alert">
        {{ auth.accessError }}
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
