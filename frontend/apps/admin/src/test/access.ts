import { useAuthStore } from "../stores/auth";

/** Component fixtures provide an explicit server grant snapshot. */
export function grantTestPermissions(permissions: readonly string[]) {
  useAuthStore().access = {
    roles: [],
    permissions: [...permissions],
    scopes: Object.fromEntries(permissions.map((permission) => [permission, { restricted: false, locationIds: [] }])),
    platformAdmin: false,
  };
}
