/** Java 侧统一响应包：com.firesafety.common.Result */
export interface ApiResult<T> {
  code: number;
  message: string;
  data: T;
  timestamp: number;
}

/** Java 侧分页包：com.firesafety.common.PageResult */
export interface PageResult<T> {
  current: number;
  size: number;
  total: number;
  pages: number;
  records: T[];
}

/** 成功码取自 ResultCode；失败时把后端 message 直接抛给调用方，不做二次包装。 */
export function unwrap<T>(result: ApiResult<T>): T {
  if (result.code !== 200) {
    throw new Error(result.message || `接口返回 ${result.code}`);
  }
  return result.data;
}

export type QueryParams = Record<string, string | number | boolean | null | undefined>;

/** 后端参数名一律用原名（current/size/keyword/...），此处不做命名翻译。 */
export function toQuery(params: QueryParams): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null || value === "") continue;
    search.set(key, String(value));
  }
  return search.toString();
}
