<script setup lang="ts">
import { computed, reactive } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useAuthStore } from "../stores/auth";
import { landingPath } from "../navigation";
import VbenIcon from "../components/VbenIcon.vue";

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
      : landingPath(auth.allow, auth.access?.menus);
  await router.replace(target);
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-brand">
        <span class="login-logo">
          <VbenIcon name="brand" :size="22" />
        </span>
        <div>
          <h1 class="title">消防器材管理</h1>
          <p class="sub">全生命周期台账 · 安全合规系统</p>
        </div>
      </div>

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
      <p class="hint">访问权限由部门任职与角色共同决定，切换页面时自动校验。</p>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  display: grid;
  place-items: center;
  height: 100%;
  padding: 20px;
  background:
    radial-gradient(circle at 20% 20%, rgba(22, 119, 255, 0.08), transparent 45%),
    radial-gradient(circle at 80% 80%, rgba(59, 130, 246, 0.06), transparent 45%),
    var(--vben-bg-canvas, #f4f6f9);
}

.login-card {
  width: 100%;
  max-width: 396px;
  padding: 32px 32px 28px;
  background: var(--vben-bg-surface, #ffffff);
  border: 1px solid var(--vben-border-soft, #eef0f4);
  border-radius: 16px;
  box-shadow: 0 10px 30px rgba(15, 23, 42, 0.06);
}

.login-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 24px;
}

.login-logo {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: linear-gradient(135deg, #1677ff 0%, #3b82f6 100%);
  color: #ffffff;
  box-shadow: 0 4px 12px rgba(22, 119, 255, 0.28);
  flex-shrink: 0;
}

.title {
  margin: 0;
  font-size: 18px;
  font-weight: 650;
  letter-spacing: -0.01em;
  color: var(--vben-ink-1, #18181b);
}

.sub {
  margin: 3px 0 0;
  font-size: 12.5px;
  color: var(--vben-ink-3, #71717a);
}

.alert {
  margin-bottom: 12px;
}

.submit {
  width: 100%;
  margin-top: 6px;
  height: 42px;
  border-radius: 10px;
  font-weight: 500;
}

.hint {
  margin: 16px 0 0;
  font-size: 12px;
  color: var(--vben-ink-3, #71717a);
  line-height: 1.5;
  text-align: center;
}
</style>
