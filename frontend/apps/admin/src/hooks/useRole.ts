import { computed } from "vue";
import type { Permission } from "@shared/src/role";
import { useAuthStore } from "../stores/auth";

/**
 * 页面与按钮统一用这个判断权限，不要各自去读 auth.user.role。
 * 角色为 null（业务库未建档 / 不可用）时所有动作返回 false，即只读模式。
 */
export function useRole() {
  const auth = useAuthStore();

  return {
    role: computed(() => auth.role),
    roleLabel: computed(() => auth.roleLabel),
    isReadOnly: computed(() => auth.isReadOnly),
    can: (permission: Permission) => auth.allow(permission),
  };
}
