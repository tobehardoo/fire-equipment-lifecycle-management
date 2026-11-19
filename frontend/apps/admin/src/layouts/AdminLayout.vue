<script setup lang="ts">
import { computed } from "vue";
import { useRoute } from "vue-router";

const route = useRoute();

const title = computed(() => (route.meta.title as string | undefined) ?? "");
const subtitle = computed(() => (route.meta.subtitle as string | undefined) ?? "");

const navItems = [
  { to: "/equipment", label: "器材台账" },
  { to: "/purchase-requests", label: "采购申请" },
  { to: "/approvals", label: "审批" },
  { to: "/todos", label: "待办" }, // B5: 挂 /api/todos/count 角标
  { to: "/dashboard", label: "合规看板" }, // P3
];
</script>

<template>
  <div class="shell">
    <aside class="nav">
      <div class="brand">
        消防器材管理
        <small>FIRE EQUIPMENT</small>
      </div>
      <nav class="nav-list">
        <RouterLink
          v-for="item in navItems"
          :key="item.to"
          :to="item.to"
          class="nav-item"
          active-class="on"
        >
          {{ item.label }}
        </RouterLink>
      </nav>
      <!-- B2: 显示 currentUser.username 与角色标签 -->
      <div class="nav-foot">未登录</div>
    </aside>

    <section class="content">
      <header class="topbar">
        <div>
          <h1 class="page-title">{{ title }}</h1>
          <p v-if="subtitle" class="page-sub">{{ subtitle }}</p>
        </div>
      </header>
      <main class="body">
        <RouterView />
      </main>
    </section>
  </div>
</template>
