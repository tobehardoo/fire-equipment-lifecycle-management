import type { UserInfo } from '@vben/types';

import { useAuthStore as useLegacyAuthStore } from '@legacy-admin/stores/auth';

import { fetchSessionApi } from './auth';

interface AccessPayload {
  code?: number;
  data?: {
    menus?: Array<{ group: string; icon: string; key: string; label: string; order: number }>;
    permissions?: string[];
    platformAdmin?: boolean;
    roles?: Array<{ key: string; name: string }>;
    scopes?: Record<string, { locationIds: number[]; restricted: boolean }>;
  };
}

/**
 * 获取当前登录用户信息与服务端有效 RBAC 权限，并同步填充给业务页面复用的 auth store。
 */
export async function getUserInfoApi(): Promise<UserInfo> {
  const session = await fetchSessionApi();
  if (!session) {
    throw new Error('登录已失效，请重新登录');
  }

  const accessResponse = await fetch('/api/access/me', { credentials: 'include' });
  let permissions: string[] = [];
  let roleNames: string[] = [];
  let accessData: AccessPayload['data'];
  if (accessResponse.ok) {
    const payload = (await accessResponse.json()) as AccessPayload;
    accessData = payload.data;
    permissions = accessData?.permissions ?? [];
    roleNames = (accessData?.roles ?? []).map((r) => r.name);
  }

  // 同步填充业务视图依赖的 legacy auth store，保证页面内所有 allow/allowAt 权限判定一致
  const legacyAuth = useLegacyAuthStore();
  legacyAuth.user = {
    businessUserId: session.business_user_id ?? null,
    role: (session.role as any) ?? null,
    userId: session.user_id,
    username: session.username,
  };
  legacyAuth.access = accessData
    ? {
        menus: accessData.menus,
        permissions,
        platformAdmin: Boolean(accessData.platformAdmin),
        roles: accessData.roles ?? [],
        scopes: accessData.scopes ?? {},
      }
    : null;
  legacyAuth.resolved = true;

  return {
    avatar: '',
    desc: roleNames.join('、') || '系统用户',
    homePath: '/dashboard',
    realName: session.username,
    // Vben 前端路由守卫通过 userInfo.roles 匹配路由 meta.authority，因此直接传入权限码集合
    roles: permissions,
    token: session.user_id,
    userId: session.user_id,
    username: session.username,
  };
}
