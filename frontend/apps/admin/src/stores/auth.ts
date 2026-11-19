import { computed, ref } from "vue";
import { defineStore } from "pinia";
import type { CurrentUser, Permission } from "@shared/src/role";
import { can, ROLE_LABELS } from "@shared/src/role";
import { fetchCurrentUser, login as loginApi, logout as logoutApi } from "../api/auth";

/**
 * 登录态。Cookie 是唯一凭据，store 只缓存"当前是谁"。
 * resolved 表示是否已尝试过 /auth/me：区分"还没查"与"查过但没登录"，
 * 否则每次路由跳转都会重打一次 /auth/me。
 */
export const useAuthStore = defineStore("auth", () => {
  const user = ref<CurrentUser | null>(null);
  const resolved = ref(false);
  const pending = ref(false);
  const error = ref("");

  const role = computed(() => user.value?.role ?? null);
  const isAuthenticated = computed(() => user.value !== null);
  const isReadOnly = computed(() => user.value !== null && user.value.role === null);
  const roleLabel = computed(() => {
    if (!user.value) return "未登录";
    return role.value ? ROLE_LABELS[role.value] : "角色未知";
  });

  /** 进入应用时用 Cookie 恢复登录态；失败一律视为未登录，不抛给路由。 */
  async function restore(): Promise<void> {
    if (resolved.value) return;
    try {
      user.value = await fetchCurrentUser();
    } catch {
      user.value = null;
    } finally {
      resolved.value = true;
    }
  }

  async function signIn(account: string, password: string): Promise<boolean> {
    pending.value = true;
    error.value = "";
    try {
      user.value = await loginApi(account, password);
      resolved.value = true;
      return true;
    } catch (cause) {
      user.value = null;
      error.value = cause instanceof Error ? cause.message : "登录失败";
      return false;
    } finally {
      pending.value = false;
    }
  }

  async function signOut(): Promise<void> {
    try {
      await logoutApi();
    } catch {
      // 会话已在服务端失效时也要清本地状态，否则会卡在"看似已登录"的状态。
    } finally {
      user.value = null;
      resolved.value = true;
    }
  }

  function allow(permission: Permission): boolean {
    return can(role.value, permission);
  }

  return {
    user,
    role,
    roleLabel,
    isAuthenticated,
    isReadOnly,
    resolved,
    pending,
    error,
    restore,
    signIn,
    signOut,
    allow,
  };
});
