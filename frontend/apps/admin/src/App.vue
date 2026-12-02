<script setup lang="ts">
import { ConfigProvider } from "ant-design-vue";
import zhCN from "ant-design-vue/es/locale/zh_CN";
import { computed } from "vue";
import { START_LOCATION, useRouter } from "vue-router";
import { antdTheme } from "./styles/antd-theme";

const router = useRouter();
const isResolvingInitialRoute = computed(() => router.currentRoute.value === START_LOCATION);
</script>

<template>
  <ConfigProvider :locale="zhCN" :theme="antdTheme">
    <p v-if="isResolvingInitialRoute" class="startup-status" role="status">正在校验登录状态…</p>
    <RouterView v-else />
  </ConfigProvider>
</template>

<style scoped>
.startup-status {
  margin: 24px;
}
</style>
