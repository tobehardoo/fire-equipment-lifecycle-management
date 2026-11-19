<script setup lang="ts">
import { ref } from "vue";

// B2 接入：POST /auth/login，成功后跳转 /equipment；登录守卫在 router 中。
const account = ref("");
const password = ref("");
</script>

<template>
  <div class="login-page">
    <div class="card">
      <h1 class="title">消防器材管理</h1>
      <p class="sub">全生命周期台账 · 安全合规系统</p>

      <el-form label-position="top" size="large" @submit.prevent>
        <el-form-item label="账号">
          <el-input v-model="account" placeholder="请输入账号" autocomplete="username" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="password"
            type="password"
            placeholder="请输入密码"
            autocomplete="current-password"
            show-password
          />
        </el-form-item>
      </el-form>

      <el-button type="primary" size="large" class="submit" disabled>登录</el-button>
      <p class="hint">B2 批次接入 /auth/login，并在此显示后端返回的角色。</p>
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
