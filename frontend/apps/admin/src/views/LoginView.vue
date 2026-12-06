<script setup lang="ts">
import { computed, reactive } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useAuthStore } from "../stores/auth";
import { landingPath } from "../navigation";

const auth = useAuthStore();
const route = useRoute();
const router = useRouter();

const form = reactive({ account: "", password: "" });
const canSubmit = computed(
  () => form.account.trim().length > 0 && form.password.length > 0 && !auth.pending,
);

async function submit() {
  if (!canSubmit.value) return;
  const ok = await auth.signIn(form.account.trim(), form.password);
  if (!ok) return;
  const redirect = route.query.redirect;
  const target =
    typeof redirect === "string" && redirect.startsWith("/") && !redirect.startsWith("//")
      ? redirect
      : landingPath(auth.allow);
  await router.replace(target);
}
</script>

<template>
  <div class="login-page">
    <div class="card">
      <h1 class="title">消防器材管理</h1>
      <p class="sub">全生命周期台账 · 安全合规系统</p>

      <a-form layout="vertical" size="large" @submit.prevent="submit">
        <a-form-item label="账号">
          <a-input v-model:value="form.account" placeholder="请输入账号" autocomplete="username" />
        </a-form-item>
        <a-form-item label="密码">
          <a-input-password
            v-model:value="form.password"
            placeholder="请输入密码"
            autocomplete="current-password"
            @keyup.enter="submit"
          />
        </a-form-item>
      </a-form>

      <a-alert
        v-if="auth.error"
        :message="auth.error"
        type="error"
        :closable="false"
        show-icon
        class="alert"
      />

      <a-button
        type="primary"
        size="large"
        class="submit"
        :loading="auth.pending"
        :disabled="!canSubmit"
        @click="submit"
      >
        登录
      </a-button>
      <p class="hint">访问权限由部门任职和角色共同决定，切换页面时重新确认。</p>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  display: grid;
  place-items: center;
  height: 100%;
  background: var(--color-bg-sunken);
}

.card {
  width: 360px;
  padding: var(--space-8);
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-lg);
}

.title {
  margin: 0;
  font-size: var(--text-xl);
  font-weight: 600;
  letter-spacing: -0.01em;
  color: var(--color-ink-1);
}

.sub {
  margin: 6px 0 var(--space-6);
  font-size: var(--text-sm);
  color: var(--color-ink-4);
}

.alert {
  margin-bottom: var(--space-3);
}

.submit {
  width: 100%;
  margin-top: var(--space-2);
}

.hint {
  margin: var(--space-4) 0 0;
  font-size: var(--text-xs);
  color: var(--color-ink-4);
  line-height: var(--leading-base);
}
</style>
