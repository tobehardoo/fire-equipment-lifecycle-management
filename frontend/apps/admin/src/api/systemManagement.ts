import { requestJson, requestResult } from "@shared/src/http";
import { toQuery, type PageResult } from "@shared/src/result";

const base = "/api/system-management";
export interface ManagedRole { key: string; name: string; enabled: boolean; platform: boolean; permissions: string[] }
export interface ManagedDepartment { id: number; name: string; enabled: boolean; allBuildings: boolean; buildings: string[]; legacyUserId: number | null }
export interface ManagedAssignment { id: number; departmentId: number | null; roleKey: string }
export interface ManagedUser { id: number; username: string; realName: string; enabled: boolean; legacyRole: string; assignments: ManagedAssignment[] }
export interface ManagedMenu { key: string; label: string; group: string; icon: string; order: number; enabled: boolean }
export interface DictionaryType { key: string; name: string; enabled: boolean }
export interface DictionaryItem { id: number; typeKey: string; key: string; label: string; order: number; enabled: boolean }
export interface ManagementOverview {
  roles: ManagedRole[]; departments: ManagedDepartment[]; users: ManagedUser[];
  permissions: Array<{ key: string; label: string; platform: boolean }>;
  buildings: string[]; menus: ManagedMenu[]; dictionaryTypes: DictionaryType[]; dictionaryItems: DictionaryItem[];
}
export interface GrantSource { permission: string; assignmentId: number; roleKey: string; roleName: string; departmentId: number | null; departmentName: string; allBuildings: boolean; buildings: string[]; effective: boolean }
export interface ManagementAudit { id: number; actorName: string; action: string; targetType: string; targetKey: string; beforeJson: string | null; afterJson: string | null; changedAt: string }
export interface AuthAccount { account: string; business_user_id: number }
export interface AuthAudit { id: number; actor_user_id: string; action: string; target_account: string;
  business_user_id: number; details_json: { fields?: string[] } | null; changed_at: string }

function write<T>(path: string, method: "POST" | "PUT", body: unknown): Promise<T> {
  return requestResult<T>(`${base}${path}`, { method, headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
}
export const managementOverview = () => requestResult<ManagementOverview>(`${base}/overview`);
export const managementSources = (id: number) => requestResult<GrantSource[]>(`${base}/users/${id}/sources`);
export const managementAudit = (query: { current: number; size: number; actorId?: number;
  action?: string; targetType?: string; targetKey?: string }) =>
  requestResult<PageResult<ManagementAudit>>(`${base}/management-audit?${toQuery(query)}`);
export const createRole = (draft: unknown) => write<void>("/roles", "POST", draft);
export const updateRole = (key: string, draft: unknown) => write<void>(`/roles/${encodeURIComponent(key)}`, "PUT", draft);
export const createDepartment = (draft: unknown) => write<number>("/departments", "POST", draft);
export const updateDepartment = (id: number, draft: unknown) => write<void>(`/departments/${id}`, "PUT", draft);
export const createManagedUser = (draft: unknown) => write<number>("/users", "POST", draft);
export const updateManagedUser = (id: number, draft: unknown) => write<void>(`/users/${id}`, "PUT", draft);
export const replaceAssignments = (id: number, draft: unknown) => write<void>(`/users/${id}/assignments`, "PUT", draft);
export const updateMenu = (key: string, draft: unknown) => write<void>(`/menus/${encodeURIComponent(key)}`, "PUT", draft);
export const createDictionaryType = (draft: unknown) => write<void>("/dictionary-types", "POST", draft);
export const updateDictionaryType = (key: string, draft: unknown) => write<void>(`/dictionary-types/${encodeURIComponent(key)}`, "PUT", draft);
export const createDictionaryItem = (draft: unknown) => write<number>("/dictionary-items", "POST", draft);
export const updateDictionaryItem = (id: number, draft: unknown) => write<void>(`/dictionary-items/${id}`, "PUT", draft);

export const managedAccounts = () => requestJson<AuthAccount[]>("/auth/admin/accounts");
export const managedAccountAudit = (query: { current: number; size: number; action?: string; target_account?: string }) =>
  requestJson<PageResult<AuthAudit>>(`/auth/admin/audit?${toQuery(query)}`);
export const createAuthAccount = (account: string, businessUsername: string, password: string) => requestJson("/auth/admin/accounts", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ account, business_username: businessUsername, password }) });
export const bindAuthAccount = (account: string, businessUsername: string) => requestJson("/auth/admin/accounts/bind", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ account, business_username: businessUsername }) });
export const resetAuthPassword = (id: number, password: string) => requestJson(`/auth/admin/accounts/${id}/reset-password`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ password }) });
