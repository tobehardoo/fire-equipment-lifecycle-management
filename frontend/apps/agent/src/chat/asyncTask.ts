/**
 * 后台异步任务（子 Agent 长任务）的轮询状态机。
 *
 * <p>把它从组件里拆出来的理由：这段逻辑有三条容易写错的边界——
 * 执行终态与投递终态不是一回事、连续错误要能放弃、切走会话后要停止。
 * 它们错了界面不会报错，只会"卡片一直转圈"。
 */

export const POLL_INTERVAL_MS = 3_000;
export const MAX_ATTEMPTS = 240;
export const MAX_CONSECUTIVE_ERRORS = 3;

export interface AsyncTaskStatus {
  done: boolean;
  delivered?: boolean;
  result?: string;
  error?: string;
  visualization?: unknown;
  report?: unknown;
}

export interface PollOptions {
  /** 每次成功取到状态时调用。 */
  fetchStatus: (signal: AbortSignal) => Promise<AsyncTaskStatus>;
  onStatus?: (status: AsyncTaskStatus) => void;
  /** 执行完成且结果已投递（可以安全刷新会话）。 */
  onDelivered?: (status: AsyncTaskStatus) => void | Promise<void>;
  /** 放弃轮询：超出次数上限，或连续失败过多。 */
  onGiveUp?: (reason: "max-attempts" | "errors", message?: string) => void;
  intervalMs?: number;
  maxAttempts?: number;
  maxConsecutiveErrors?: number;
}

export interface PollHandle {
  stop: () => void;
  /** 已轮询次数，供测试与调试观察。 */
  readonly attempts: number;
}

/**
 * 开始轮询。返回句柄，调用 stop() 立即停止且不再触发任何回调。
 *
 * <p>首次探测延迟一个 interval：任务刚提交就查，几乎必然还是 calling。
 */
export function pollAsyncTask(options: PollOptions): PollHandle {
  const intervalMs = options.intervalMs ?? POLL_INTERVAL_MS;
  const maxAttempts = options.maxAttempts ?? MAX_ATTEMPTS;
  const maxErrors = options.maxConsecutiveErrors ?? MAX_CONSECUTIVE_ERRORS;

  const controller = new AbortController();
  let attempts = 0;
  let consecutiveErrors = 0;
  let timerId: ReturnType<typeof setTimeout> | null = null;
  let stopped = false;

  const stop = () => {
    stopped = true;
    controller.abort();
    if (timerId !== null) {
      clearTimeout(timerId);
      timerId = null;
    }
  };

  const poll = async () => {
    attempts += 1;
    try {
      const status = await options.fetchStatus(controller.signal);
      if (stopped) return;
      consecutiveErrors = 0;
      options.onStatus?.(status);

      if (status.done && status.delivered) {
        // 执行终态与投递终态分开：父会话暂停时结果可能还没写进去，此时不能停。
        stop();
        await options.onDelivered?.(status);
        return;
      }

      if (attempts >= maxAttempts) {
        stop();
        options.onGiveUp?.("max-attempts");
        return;
      }
    } catch (cause) {
      if (stopped) return;
      consecutiveErrors += 1;
      if (consecutiveErrors >= maxErrors) {
        stop();
        options.onGiveUp?.("errors", cause instanceof Error ? cause.message : undefined);
        return;
      }
    }
    if (!stopped) {
      timerId = setTimeout(poll, intervalMs);
    }
  };

  timerId = setTimeout(poll, intervalMs);

  return {
    stop,
    get attempts() {
      return attempts;
    },
  };
}

/** 从工具返回文本里捞出任务 ID：后端可能把它塞在 JSON 的任意一层。 */
export function extractAsyncTaskId(value: unknown): string | null {
  const candidates: string[] = [];
  const collect = (item: unknown): void => {
    if (!item) return;
    if (typeof item === "string") {
      candidates.push(item);
      return;
    }
    if (Array.isArray(item)) {
      item.forEach(collect);
      return;
    }
    if (typeof item === "object") {
      const record = item as Record<string, unknown>;
      for (const key of ["task_id", "thread_id", "id"]) {
        if (typeof record[key] === "string") candidates.push(record[key] as string);
      }
      Object.values(record).forEach(collect);
    }
  };

  if (typeof value === "string") {
    try {
      collect(JSON.parse(value));
    } catch {
      collect(value);
    }
  } else {
    collect(value);
  }

  const uuid = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
  for (const candidate of candidates) {
    const match = candidate.match(uuid);
    if (match) return match[0];
  }
  return null;
}

/** 后台任务状态映射成工具卡片状态。 */
export function asyncTaskToolStatus(status: AsyncTaskStatus): "done" | "failed" {
  const failed = Boolean(status.error);
  return failed ? "failed" : "done";
}
