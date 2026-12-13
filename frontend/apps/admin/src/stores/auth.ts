import { computed, ref } from "vue";
import { defineStore } from "pinia";
import { HttpError } from "@shared/src/http";
import type { CurrentUser, Permission } from "@shared/src/role";
import { fetchCurrentUser, login as loginApi, logout as logoutApi } from "../api/auth";
import { fetchAccess, type AccessInfo } from "../api/access";

/** Cookie identifies the account; current server grants decide each displayed capability. */
export const useAuthStore = defineStore("auth", () => {
  const user = ref<CurrentUser | null>(null);
  const access = ref<AccessInfo | null>(null);
  const accessPending = ref(false);
  const accessError = ref("");
  const resolved = ref(false);
  const pending = ref(false);
  const error = ref("");
  let accessVersion = 0;
  let accessRequest: Promise<void> | null = null;

  const role = computed(() => user.value?.role ?? null);
  const isAuthenticated = computed(() => user.value !== null);
  const isReadOnly = computed(() => user.value !== null && !access.value?.permissions.length);
  const roleLabel = computed(() => {
    if (!user.value) return "未登录";
    if (accessPending.value) return "正在确认权限";
    if (access.value) return access.value.roles.map((entry) => entry.name).join("、") || "未分配业务角色";
    return "权限待确认";
  });

  function clearAccess() {
    accessVersion += 1;
    accessRequest = null;
    access.value = null;
    accessPending.value = false;
    accessError.value = "";
  }

  /** Clear old grants while checking, and ignore responses from a previous identity. */
  function refreshAccess(): Promise<void> {
    if (accessRequest) return accessRequest;
    const userId = user.value?.userId;
    clearAccess();
    if (!userId) return Promise.resolve();
    const version = accessVersion;
    accessPending.value = true;
    accessRequest = fetchAccess().then((result) => {
      if (version === accessVersion && user.value?.userId === userId) access.value = result;
    }).catch((cause) => {
      if (version !== accessVersion || user.value?.userId !== userId) return;
      accessError.value = cause instanceof Error ? cause.message : "无法读取访问权限，请重试。";
      if (cause instanceof HttpError && cause.status === 401) user.value = null;
    }).finally(() => {
      if (version === accessVersion) {
        accessPending.value = false;
        accessRequest = null;
      }
    });
    return accessRequest;
  }

  async function restore(): Promise<void> {
    if (resolved.value) return;
    try {
      user.value = await fetchCurrentUser();
      await refreshAccess();
    } catch {
      user.value = null;
      clearAccess();
    } finally {
      resolved.value = true;
    }
  }

  async function signIn(account: string, password: string): Promise<boolean> {
    pending.value = true;
    error.value = "";
    clearAccess();
    try {
      user.value = await loginApi(account, password);
      resolved.value = true;
      await refreshAccess();
      return user.value !== null;
    } catch (cause) {
      user.value = null;
      clearAccess();
      error.value = cause instanceof Error ? cause.message : "登录失败";
      return false;
    } finally {
      pending.value = false;
    }
  }

  async function signOut(): Promise<void> {
    user.value = null;
    clearAccess();
    resolved.value = true;
    try {
      await logoutApi();
    } catch {
      // An expired server session still requires clearing the local account and grants.
    }
  }

  function allow(permission: Permission, locationId?: number | null): boolean {
    if (!user.value || accessPending.value || !access.value?.permissions.includes(permission)) return false;
    if (locationId === undefined) return true;
    const scope = access.value.scopes[permission];
    return scope?.restricted === false || Boolean(locationId != null && scope?.locationIds.includes(locationId));
  }

  function allowAt(permission: Permission, locationId: number | null): boolean {
    return allow(permission, locationId);
  }

  function $reset(): void {
    user.value = null;
    clearAccess();
    resolved.value = false;
    pending.value = false;
    error.value = "";
  }

  return {
    $reset, user, access, accessPending, accessError, role, roleLabel, isAuthenticated, isReadOnly,
    resolved, pending, error, restore, refreshAccess, signIn, signOut, allow, allowAt,
  };
});
