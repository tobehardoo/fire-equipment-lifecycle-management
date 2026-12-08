<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useAuthStore } from "../stores/auth";
import { useThemeStore } from "../stores/theme";
import { useTodoBadgeStore } from "../stores/todoBadge";
import { NAV_GROUPS, visibleNavGroups, ADMIN_PAGES } from "../navigation";
import VbenIcon from "../components/VbenIcon.vue";
import "../styles/enterprise.css";

interface OpenTab {
  path: string;
  label: string;
}

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const themeStore = useThemeStore();
const badge = useTodoBadgeStore();

// 待办角标 60s 轮询：系统不做推送（ADR 0004），靠轮询与页面刷新保持
const BADGE_POLL_MS = 60_000;
let badgeTimer: ReturnType<typeof setInterval> | null = null;

const viewKey = ref(0);
const openTabs = ref<OpenTab[]>([]);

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

const currentGroupLabel = computed(() => {
  const page = ADMIN_PAGES.find((p) => p.to === route.path);
  if (!page) return "";
  return NAV_GROUPS.find((g) => g.key === page.group)?.label ?? "";
});

const userInitial = computed(() => {
  const name = auth.user?.username ?? "U";
  return name.slice(0, 1).toUpperCase();
});

watch(
  () => [route.path, title.value] as const,
  ([path, label]) => {
    if (!path || path === "/login" || !label) return;
    const existing = openTabs.value.find((t) => t.path === path);
    if (existing) {
      existing.label = label;
    } else {
      openTabs.value.push({ path, label });
    }
  },
  { immediate: true },
);

function selectTab(path: string) {
  if (path !== route.path) void router.push(path);
}

function closeTab(path: string) {
  const index = openTabs.value.findIndex((t) => t.path === path);
  if (index === -1 || openTabs.value.length <= 1) return;
  openTabs.value.splice(index, 1);
  if (route.path === path) {
    const fallback = openTabs.value[Math.min(index, openTabs.value.length - 1)];
    if (fallback) void router.push(fallback.path);
  }
}

function refreshView() {
  viewKey.value += 1;
  if (auth.allow("todo.view")) void badge.refresh();
}

async function signOut() {
  await auth.signOut();
  await router.replace({ name: "login" });
}
</script>

<template>
  <div
    class="shell vben-shell"
    :class="{ 'field-work': route.meta.fieldWork, 'is-collapsed': themeStore.collapsed }"
  >
    <aside class="nav vben-sider">
      <div class="vben-brand" :title="themeStore.collapsed ? '消防器材管理' : undefined">
        <span class="vben-brand-mark">
          <VbenIcon name="brand" :size="18" />
        </span>
        <div v-if="!themeStore.collapsed" class="vben-brand-text">
          <strong>消防器材管理</strong>
          <small>FIRE LIFECYCLE</small>
        </div>
      </div>

      <nav class="nav-list" aria-label="后台导航">
        <div v-for="group in navGroups" :key="group.key" class="nav-group">
          <div v-if="!themeStore.collapsed" class="nav-group-label">{{ group.label }}</div>
          <div v-else class="nav-group-divider" />
          <RouterLink
            v-for="item in group.items"
            :key="item.to"
            :to="item.to"
            class="nav-item"
            active-class="on"
            :title="themeStore.collapsed ? item.label : undefined"
          >
            <VbenIcon :name="item.icon" :size="16" />
            <span v-if="!themeStore.collapsed" class="nav-item-label">{{ item.label }}</span>
            <span
              v-if="item.to === '/inspection-workbench' && badge.pending > 0"
              class="nav-badge alert"
              :class="{ compact: themeStore.collapsed }"
            >
              {{ badge.pending }}
            </span>
          </RouterLink>
        </div>
      </nav>
    </aside>

    <section class="content vben-main">
      <header class="vben-header">
        <div class="vben-header-left">
          <button
            type="button"
            class="vben-icon-btn"
            :title="themeStore.collapsed ? '展开侧边栏' : '折叠侧边栏'"
            :aria-label="themeStore.collapsed ? '展开侧边栏' : '折叠侧边栏'"
            @click="themeStore.toggleCollapsed()"
          >
            <VbenIcon :name="themeStore.collapsed ? 'unfold' : 'fold'" :size="16" />
          </button>

          <nav class="vben-breadcrumb" aria-label="当前位置">
            <span v-if="currentGroupLabel" class="crumb-group">{{ currentGroupLabel }}</span>
            <span v-if="currentGroupLabel" class="crumb-sep">/</span>
            <span class="crumb-current">{{ title || "工作台" }}</span>
          </nav>
        </div>

        <div class="vben-header-right">
          <button
            type="button"
            class="vben-icon-btn"
            title="刷新当前页面"
            aria-label="刷新当前页面"
            @click="refreshView"
          >
            <VbenIcon name="refresh" :size="15" />
          </button>

          <button
            type="button"
            class="vben-icon-btn"
            :title="themeStore.isDark ? '切换浅色模式' : '切换暗黑模式'"
            :aria-label="themeStore.isDark ? '切换浅色模式' : '切换暗黑模式'"
            @click="themeStore.toggleTheme()"
          >
            <VbenIcon :name="themeStore.isDark ? 'sun' : 'moon'" :size="16" />
          </button>

          <div class="vben-user-pill">
            <span class="vben-avatar">{{ userInitial }}</span>
            <div class="vben-user-meta">
              <span class="vben-user-name">{{ auth.user?.username ?? "未登录" }}</span>
              <span class="vben-user-role" :class="{ unknown: auth.isReadOnly }">{{ auth.roleLabel }}</span>
            </div>
            <button
              type="button"
              class="vben-icon-btn vben-logout-btn"
              title="退出登录"
              aria-label="退出登录"
              @click="signOut"
            >
              <VbenIcon name="logout" :size="15" />
            </button>
          </div>
        </div>
      </header>

      <div v-if="openTabs.length" class="vben-tabbar" role="tablist" aria-label="已打开页面">
        <div
          v-for="tab in openTabs"
          :key="tab.path"
          role="tab"
          :aria-selected="route.path === tab.path"
          class="vben-tab"
          :class="{ active: route.path === tab.path }"
          @click="selectTab(tab.path)"
        >
          <span class="vben-tab-dot" />
          <span class="vben-tab-label">{{ tab.label }}</span>
          <button
            v-if="openTabs.length > 1"
            type="button"
            class="vben-tab-close"
            :aria-label="`关闭 ${tab.label}`"
            @click.stop="closeTab(tab.path)"
          >
            <VbenIcon name="close" :size="12" />
          </button>
        </div>
      </div>

      <p v-if="auth.accessError && route.name !== 'access'" class="readonly" role="alert">
        {{ auth.accessError }}
      </p>

      <main class="body vben-canvas">
        <div v-if="subtitle" class="vben-page-intro">
          <p class="page-sub">{{ subtitle }}</p>
        </div>
        <RouterView :key="viewKey" />
      </main>
    </section>
  </div>
</template>
