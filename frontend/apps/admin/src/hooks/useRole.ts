import { computed } from "vue";
import type { Permission } from "@shared/src/role";
import { useAuthStore } from "../stores/auth";

/**
 * 页面与按钮统一用这个判断权限，不要各自去读 auth.user.role。
 * 权限及各操作的数据范围由服务端读取，加载期间和请求失败时拒绝操作。
 */
export function useRole() {
  const auth = useAuthStore();

  return {
    role: computed(() => auth.role),
    roleLabel: computed(() => auth.roleLabel),
    isReadOnly: computed(() => auth.isReadOnly),
    can: (permission: Permission, locationId?: number | null) => auth.allow(permission, locationId),
    canAt: (permission: Permission, locationId: number | null) => auth.allowAt(permission, locationId),
  };
}
