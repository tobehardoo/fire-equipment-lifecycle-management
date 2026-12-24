<script setup lang="ts">
import { ref } from "vue";
import { loginWithPassword } from "./api";

const props = defineProps<{ open: boolean }>();
const emit = defineEmits<{
  (event: "close"): void;
  (event: "success"): void;
}>();

const account = ref("");
const password = ref("");
const submitting = ref(false);
const error = ref("");

async function submit() {
  if (!account.value.trim() || !password.value || submitting.value) return;
  submitting.value = true;
  error.value = "";
  try {
    await loginWithPassword(account.value, password.value);
    password.value = "";
    emit("success");
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "登录失败";
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <div v-if="props.open" class="modal-backdrop" role="dialog" aria-modal="true" aria-label="值守账号登录" @click.self="emit('close')">
    <form class="login-card" @submit.prevent="submit">
      <div class="login-head">
        <h3>值守账号登录</h3>
        <button type="button" class="icon-close" aria-label="关闭" @click="emit('close')">✕</button>
      </div>
      <div class="field">
        <label for="display-login-account">账号</label>
        <input id="display-login-account" v-model="account" autocomplete="username" placeholder="请输入账号" required />
      </div>
      <div class="field">
        <label for="display-login-password">密码</label>
        <input id="display-login-password" v-model="password" type="password" autocomplete="current-password" placeholder="请输入密码" required />
      </div>
      <p v-if="error" class="login-error" role="alert">{{ error }}</p>
      <div class="login-actions">
        <button type="button" class="btn-secondary" @click="emit('close')">取消</button>
        <button type="submit" class="btn-primary" :disabled="submitting || !account.trim() || !password">
          {{ submitting ? "登录中…" : "登录" }}
        </button>
      </div>
    </form>
  </div>
</template>

<style scoped>
.modal-backdrop {
  position: fixed;
  inset: 0;
  z-index: 40;
  background: rgba(4, 8, 16, 0.62);
  backdrop-filter: blur(8px);
  display: grid;
  place-items: center;
  padding: 20px;
}
.login-card {
  width: min(360px, 100%);
  background: var(--surface-solid);
  border: 1px solid var(--border-strong);
  border-radius: 12px;
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  box-shadow: var(--shadow-lg);
}
.login-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.login-head h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--text-1);
}
.icon-close {
  border: 0;
  background: transparent;
  color: var(--text-2);
  cursor: pointer;
  font-size: 14px;
  padding: 2px 6px;
}
.field {
  display: flex;
  flex-direction: column;
  gap: 5px;
}
.field label {
  font-size: 12px;
  color: var(--text-2);
}
.field input {
  border: 1px solid var(--border);
  background: var(--surface-2);
  color: var(--text-1);
  border-radius: 7px;
  padding: 8px 10px;
  font-size: 13px;
  outline: none;
}
.field input:focus {
  border-color: var(--accent);
}
.login-error {
  margin: 0;
  font-size: 12px;
  color: var(--c-danger);
}
.login-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 4px;
}
.btn-secondary,
.btn-primary {
  padding: 7px 14px;
  border-radius: 7px;
  font-size: 12.5px;
  cursor: pointer;
}
.btn-secondary {
  border: 1px solid var(--border);
  background: transparent;
  color: var(--text-2);
}
.btn-primary {
  border: 0;
  background: var(--accent);
  color: #fff;
  font-weight: 500;
}
.btn-primary:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
</style>
