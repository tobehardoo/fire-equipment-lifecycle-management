export namespace AuthApi {
  export interface LoginParams {
    password?: string;
    username?: string;
  }

  export interface LoginResult {
    accessToken: string;
  }

  export interface SessionUser {
    business_user_id?: null | number;
    platform_admin?: boolean;
    role?: null | string;
    user_id: string;
    username: string;
  }
}

async function readErrorMessage(response: Response, fallback: string): Promise<string> {
  try {
    const body = (await response.json()) as { detail?: string; message?: string };
    return body.detail || body.message || fallback;
  } catch {
    return fallback;
  }
}

export async function loginApi(data: AuthApi.LoginParams): Promise<AuthApi.LoginResult> {
  const response = await fetch('/auth/login', {
    body: JSON.stringify({
      account: (data.username ?? '').trim(),
      password: data.password ?? '',
    }),
    credentials: 'include',
    headers: { 'Content-Type': 'application/json' },
    method: 'POST',
  });
  if (!response.ok) {
    throw new Error(await readErrorMessage(response, '账号或密码错误'));
  }
  const user = (await response.json()) as AuthApi.SessionUser;
  return { accessToken: user.user_id };
}

export async function fetchSessionApi(): Promise<AuthApi.SessionUser | null> {
  const response = await fetch('/auth/me', { credentials: 'include' });
  if (!response.ok) return null;
  return (await response.json()) as AuthApi.SessionUser;
}

export async function logoutApi(): Promise<void> {
  await fetch('/auth/logout', { credentials: 'include', method: 'POST' });
}

export async function refreshTokenApi(): Promise<{ data: string; status: number }> {
  const session = await fetchSessionApi();
  return { data: session?.user_id ?? '', status: session ? 200 : 401 };
}

export async function getAccessCodesApi(): Promise<string[]> {
  const response = await fetch('/api/access/me', { credentials: 'include' });
  if (!response.ok) return [];
  const body = (await response.json()) as {
    code?: number;
    data?: { permissions?: string[] };
  };
  return body.data?.permissions ?? [];
}
