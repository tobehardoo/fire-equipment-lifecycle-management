import type { AsyncTaskStatus } from "../chat/asyncTask";
import type { SseHandlers } from "../chat/sse";
import { reportDownloadUrl, type ReportArtifact } from "../chat/artifacts";
import { runSseStream } from "../chat/stream";
import { HttpError, requestJson } from "@shared/src/http";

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
    throw new HttpError(
      typeof detail === "string" && detail ? detail : `请求失败 (${response.status})`,
      response.status,
    );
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
  return requestJson<{ user_id: string; username: string; role?: string | null; platform_admin?: boolean }>("/auth/me", { signal });
}

/** 后端 Session 是 snake_case；在接口边界一次性转成前端命名，与 admin 的 toCurrentUser 同一模式。 */
export interface Session {
  threadId: string;
  title: string;
  createdAt: string;
  archived?: boolean;
  archivedAt?: string | null;
}

interface RawSession {
  thread_id: string;
  title: string;
  created_at: string;
  archived?: boolean;
  archived_at?: string | null;
}

export function normalizeSession(raw: RawSession): Session {
  return {
    threadId: String(raw.thread_id ?? ""),
    title: String(raw.title || "新对话"),
    createdAt: String(raw.created_at ?? ""),
    archived: Boolean(raw.archived),
    archivedAt: raw.archived_at ?? null,
  };
}

/** 后端 /history 返回 { sessions: [...] } 包装对象，不是裸数组。 */
export function normalizeSessionList(body: { sessions?: RawSession[] }): Session[] {
  return (body.sessions ?? []).map(normalizeSession);
}

export async function getSessions(
  userId: string,
  signal?: AbortSignal,
  archived = false,
): Promise<Session[]> {
  const body = await requestJson<{ sessions?: RawSession[] }>(
    `/history?user_id=${encodeURIComponent(userId)}&include_message_counts=false&archived=${archived ? "true" : "false"}`,
    { signal },
  );
  return normalizeSessionList(body);
}

export async function setSessionArchived(
  threadId: string,
  archived: boolean,
  signal?: AbortSignal,
): Promise<Session> {
  const raw = await requestJson<RawSession>(`/history/${encodeURIComponent(threadId)}/archive`, {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ archived }),
    signal,
  });
  return normalizeSession(raw);
}

export async function createSession(userId: string, signal?: AbortSignal): Promise<Session> {
  const raw = await requestJson<RawSession>(`/history?user_id=${encodeURIComponent(userId)}`, {
    method: "POST",
    signal,
  });
  return normalizeSession(raw);
}

export async function renameSession(threadId: string, title: string, signal?: AbortSignal): Promise<Session> {
  const raw = await requestJson<RawSession>(`/history/${encodeURIComponent(threadId)}`, {
    method: "PATCH",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ title }),
    signal,
  });
  return normalizeSession(raw);
}

export async function deleteSession(threadId: string, signal?: AbortSignal): Promise<void> {
  await requestJson(`/history/${encodeURIComponent(threadId)}`, { method: "DELETE", signal });
}

export async function getReportText(report: ReportArtifact, userId: string, signal?: AbortSignal): Promise<string> {
  const response = await fetch(reportDownloadUrl(report, userId), { credentials: "same-origin", signal });
  if (!response.ok) throw new HttpError("无法预览此报告。", response.status);
  return response.text();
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

export interface SessionMessages {
  messages: Array<Record<string, unknown>>;
  /** 图中断点未恢复时非空，刷新页面后必须原样还给 store，否则审批面板丢失。 */
  interrupt: Record<string, unknown> | null;
}

export async function getSessionMessages(
  userId: string,
  threadId: string,
  signal?: AbortSignal,
): Promise<SessionMessages> {
  const body = await requestJson<{
    messages?: Array<Record<string, unknown>>;
    interrupt?: Record<string, unknown> | null;
  }>(
    `/history/${encodeURIComponent(threadId)}/messages?user_id=${encodeURIComponent(userId)}`,
    { signal },
  );
  return {
    messages: body.messages ?? [],
    interrupt: body.interrupt ?? null,
  };
}
