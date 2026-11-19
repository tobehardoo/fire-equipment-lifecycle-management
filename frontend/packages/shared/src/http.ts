import type { ApiResult } from "./result";
import { unwrap } from "./result";

/** 携带 HTTP 状态码的错误，调用方据此区分 401（重新登录）与业务失败。 */
export class HttpError extends Error {
  readonly status: number;

  constructor(message: string, status: number) {
    super(message);
    this.name = "HttpError";
    this.status = status;
  }
}

/**
 * FastAPI 用 detail、Spring 用 message，统一取可读文本。
 * 不在这里做任何 UI 文案，避免把后端提示吞掉。
 */
async function readError(response: Response): Promise<string> {
  const text = await response.text();
  try {
    const body = JSON.parse(text) as { detail?: string; message?: string };
    return body.detail ?? body.message ?? text;
  } catch {
    return text || `请求失败 (${response.status})`;
  }
}

/** 登录态由 httponly Cookie 承载，前端不持有令牌，因此固定 same-origin 凭据。 */
export async function requestJson<T>(path: string, init: RequestInit = {}): Promise<T> {
  const response = await fetch(path, { credentials: "same-origin", ...init });
  if (!response.ok) {
    throw new HttpError(await readError(response), response.status);
  }
  if (response.status === 204) {
    return undefined as T;
  }
  return (await response.json()) as T;
}

export function postJson<T>(path: string, payload?: unknown): Promise<T> {
  return requestJson<T>(path, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: payload === undefined ? undefined : JSON.stringify(payload),
  });
}

/** 业务接口统一走 Result 包，成功即解包，失败抛后端 message。 */
export async function requestResult<T>(path: string, init: RequestInit = {}): Promise<T> {
  return unwrap(await requestJson<ApiResult<T>>(path, init));
}
