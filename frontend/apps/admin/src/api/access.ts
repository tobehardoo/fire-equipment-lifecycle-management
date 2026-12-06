import { requestResult } from "@shared/src/http";

export interface AccessInfo {
  roles: Array<{ key: string; name: string }>;
  permissions: string[];
  scopes: Record<string, { restricted: boolean; locationIds: number[] }>;
  platformAdmin: boolean;
  menus?: Array<{ key: string; label: string; group: string; icon: string; order: number }>;
}

export async function fetchAccess(): Promise<AccessInfo> {
  const access = await requestResult<AccessInfo>("/api/access/me");
  if (!access || !Array.isArray(access.roles) || !Array.isArray(access.permissions)
      || !access.roles.every((role) => role && typeof role.key === "string" && typeof role.name === "string")
      || !access.permissions.every((permission) => typeof permission === "string")
      || !access.scopes || typeof access.scopes !== "object" || typeof access.platformAdmin !== "boolean"
      || (access.menus !== undefined && (!Array.isArray(access.menus)
        || !access.menus.every((menu) => menu && typeof menu.key === "string"
          && typeof menu.label === "string" && typeof menu.order === "number")))
      || !access.permissions.every((permission) => {
        const scope = access.scopes[permission];
        return scope && typeof scope.restricted === "boolean" && Array.isArray(scope.locationIds)
          && scope.locationIds.every((id) => Number.isSafeInteger(id) && id > 0);
      })) {
    throw new Error("访问权限响应无效，请重新加载后重试。");
  }
  return access;
}
