<script setup lang="ts">
import { useRouter } from "vue-router";
import { useAuthStore } from "../stores/auth";
import { landingPath } from "../navigation";

const auth = useAuthStore();
const router = useRouter();

async function retry() {
  await auth.refreshAccess();
  await router.replace(auth.isAuthenticated ? landingPath(auth.allow) : "/login");
}
</script>

<template>
  <section class="access-status" aria-label="访问权限状态">
    <h2>{{ auth.accessError ? '暂时无法确认访问权限' : '当前账号暂无业务访问权限' }}</h2>
    <p v-if="auth.accessError" role="alert">{{ auth.accessError }}</p>
    <p v-else>请联系管理员配置部门任职与角色。授权更新后可重新检查。</p>
    <button type="button" class="operations-button" :disabled="auth.accessPending" @click="retry">
      {{ auth.accessPending ? '正在检查…' : '重新检查权限' }}
    </button>
  </section>
</template>

<style scoped>
.access-status { padding: var(--space-6); border: 1px solid var(--color-line); border-radius: var(--radius-md); background: var(--color-surface); }
.access-status p { color: var(--color-ink-3); }
</style>
