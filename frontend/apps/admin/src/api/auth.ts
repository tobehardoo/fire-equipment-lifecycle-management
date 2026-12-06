import type { CurrentUser } from "@shared/src/role";
import { isRole } from "@shared/src/role";
import { postJson, requestJson } from "@shared/src/http";

/** 认证服务响应用 snake_case（Pydantic），在接口边界一次性转成前端命名。 */
interface AuthBody {
  user_id: string;
  username: string;
  role?: string | null;
  business_user_id?: number | null;
}

function toCurrentUser(body: AuthBody): CurrentUser {
  if (!body.user_id || !body.username) {
    throw new Error("认证响应缺少用户身份");
  }
  return {
    userId: body.user_id,
    username: body.username,
    // 旧角色用于身份展示，实际业务权限由 /api/access/me 返回。
    role: isRole(body.role) ? body.role : null,
    businessUserId: body.business_user_id ?? null,
  };
}

export async function fetchCurrentUser(): Promise<CurrentUser> {
  return toCurrentUser(await requestJson<AuthBody>("/auth/me"));
}

export async function login(account: string, password: string): Promise<CurrentUser> {
  return toCurrentUser(await postJson<AuthBody>("/auth/login", { account, password }));
}

export async function logout(): Promise<void> {
  await postJson<void>("/auth/logout");
}
