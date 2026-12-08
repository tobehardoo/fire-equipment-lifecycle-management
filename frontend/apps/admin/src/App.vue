<script setup lang="ts">
import { ConfigProvider } from "ant-design-vue";
import zhCN from "ant-design-vue/es/locale/zh_CN";
import { computed } from "vue";
import { START_LOCATION, useRouter } from "vue-router";
import { useThemeStore } from "./stores/theme";
import { createAntdTheme } from "./styles/antd-theme";

const router = useRouter();
const themeStore = useThemeStore();
const isResolvingInitialRoute = computed(() => router.currentRoute.value === START_LOCATION);
const antdThemeConfig = computed(() => createAntdTheme(themeStore.isDark));
</script>

<template>
  <ConfigProvider :locale="zhCN" :theme="antdThemeConfig">
    <p v-if="isResolvingInitialRoute" class="startup-status" role="status">正在校验登录状态…</p>
    <RouterView v-else />
  </ConfigProvider>
</template>

<style scoped>
.startup-status {
  margin: 24px;
}
</style>
