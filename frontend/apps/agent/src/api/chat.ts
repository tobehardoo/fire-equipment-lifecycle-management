import type { AsyncTaskStatus } from "../chat/asyncTask";
import type { SseHandlers } from "../chat/sse";
import { runSseStream } from "../chat/stream";
import { requestJson } from "@shared/src/http";

export interface ChatRequest {
  message: string;
  userId: string;
  username: string;
  threadId: string | null;
  signal?: AbortSignal;
}

export interface ResumeRequest {
  threadId: string;
  userId: string;
  username: string;
  resume: unknown;
  signal?: AbortSignal;
}

async function fetchSse(url: string, init: RequestInit, handlers: SseHandlers & { onStarted?: () => void }, signal?: AbortSignal) {
  const response = await fetch(url, { credentials: "same-origin", ...init, signal });
  if (!response.ok) {
    const text = await response.text();
    let detail = text;
    try {
      detail = JSON.parse(text).detail || text;
    } catch {
      /* 网关可能返回纯文本 */
    }
    throw new Error(typeof detail === "string" && detail ? detail : `请求失败 (${response.status})`);
  }
  if (!response.body) throw new Error("浏览器不支持流式响应");
  await runSseStream(response.body, handlers, { signal, onStarted: handlers.onStarted });
}

/** 发送新消息。请求体沿用后端 snake_case（协议冻结，见 ADR 0008）。 */
export function streamChat(request: ChatRequest, handlers: SseHandlers & { onStarted?: () => void }) {
  return fetchSse(
    "/chat/stream",
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        user_id: request.userId,
        name: request.username,
        message: request.message,
        thread_id: request.threadId,
      }),
    },
    handlers,
    request.signal,
  );
}

/** 恢复中断的 LangGraph 执行。 */
export function resumeChat(request: ResumeRequest, handlers: SseHandlers & { onStarted?: () => void }) {
  return fetchSse(
    `/chat/${encodeURIComponent(request.threadId)}/resume`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        user_id: request.userId,
        username: request.username,
        resume: request.resume,
      }),
    },
    handlers,
    request.signal,
  );
}

export async function getCurrentUser(signal?: AbortSignal) {
  return requestJson<{ user_id: string; username: string }>("/auth/me", { signal });
}

export async function getSessions(userId: string, signal?: AbortSignal) {
  return requestJson<Array<{ threadId: string; title: string; createdAt: string }>>(
    `/history?user_id=${encodeURIComponent(userId)}`,
    { signal },
  );
}

export async function createSession(userId: string, signal?: AbortSignal) {
  return requestJson<{ threadId: string }>(`/history?user_id=${encodeURIComponent(userId)}`, {
    method: "POST",
    signal,
  });
}

export async function requestAsyncTaskStatus(
  taskId: string,
  userId: string,
  signal?: AbortSignal,
): Promise<AsyncTaskStatus> {
  return requestJson<AsyncTaskStatus>(
    `/async-tasks/${encodeURIComponent(taskId)}?user_id=${encodeURIComponent(userId)}`,
    { signal },
  );
}

export async function getSessionMessages(userId: string, threadId: string, signal?: AbortSignal) {
  return requestJson<{ messages: Array<Record<string, unknown>> }>(
    `/history/${encodeURIComponent(threadId)}/messages?user_id=${encodeURIComponent(userId)}`,
    { signal },
  );
}
