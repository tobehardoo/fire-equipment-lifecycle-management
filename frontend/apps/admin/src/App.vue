<script setup lang="ts">
import { computed } from "vue";
import { START_LOCATION, useRouter } from "vue-router";

const router = useRouter();
const isResolvingInitialRoute = computed(() => router.currentRoute.value === START_LOCATION);
</script>

<template>
  <p v-if="isResolvingInitialRoute" class="startup-status" role="status">正在校验登录状态…</p>
  <RouterView v-else />
</template>

<style scoped>
.startup-status {
  margin: 24px;
}
</style>
