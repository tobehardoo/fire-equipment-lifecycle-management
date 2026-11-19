import { computed, onUnmounted, ref } from "vue";
import type { SseEvent, SseHandlers } from "../chat/sse";
import { extractAsyncTaskId, pollAsyncTask, type PollHandle } from "../chat/asyncTask";
import { useChatStore, type ChatMessage } from "../stores/chat";
import * as api from "../api/chat";

const THREAD_KEY = "fire-safety.current-thread-id";

function normalize(raw: Record<string, unknown>): ChatMessage {
  return {
    id: String(raw.id ?? `msg-${Math.random().toString(36).slice(2)}`),
    role: (["user", "assistant", "tool", "delegation"].includes(String(raw.role))
      ? String(raw.role)
      : "assistant") as ChatMessage["role"],
    content: String(raw.content ?? ""),
    author: raw.author == null ? undefined : String(raw.author),
    toolName: raw.tool_name == null ? undefined : String(raw.tool_name),
    args: raw.args == null ? undefined : String(raw.args),
    result: raw.result == null ? undefined : String(raw.result),
    toolStatus: raw.toolStatus as ChatMessage["toolStatus"],
  };
}

/**
 * Agent 应用的运行时：把协议层（sse/stream）、状态层（chat store）与会话 API 接起来。
 * UI 只调用 send / resume / bootstrap / selectSession，不直接碰流细节。
 */
export function useChatRuntime() {
  const store = useChatStore();
  const currentUser = ref<{ userId: string; username: string } | null>(null);
  const threadId = ref<string | null>(null);
  const sessions = ref<Array<{ threadId: string; title: string; createdAt: string }>>([]);
  const isChecking = ref(true);
  const isBusy = computed(() => store.isStreaming || store.isResuming);
  const controller = new AbortController();
  const pollers = new Map<string, PollHandle>();

  function stopPolling() {
    for (const handle of pollers.values()) handle.stop();
    pollers.clear();
  }

  onUnmounted(stopPolling);

  function startPolling(taskId: string, message: ChatMessage) {
    if (pollers.has(taskId)) return;
    const handle = pollAsyncTask({
      intervalMs: 3_000,
      fetchStatus: (signal) =>
        api.requestAsyncTaskStatus(taskId, currentUser.value?.userId ?? "", signal),
      onStatus: (status) => {
        message.deliveryStatus = status.delivered ? "delivered" : "pending";
      },
      onDelivered: async (status) => {
        message.result = status.result || status.error || "后台任务未返回报告";
        message.toolStatus = status.error ? "failed" : "done";
        if (threadId.value) await reload(threadId.value);
      },
      onGiveUp: (reason) => {
        message.deliveryStatus = "retryable";
        store.error = reason === "max-attempts"
          ? "后台任务状态同步超时，请点击任务卡片重试。"
          : "后台任务状态查询失败，请点击任务卡片重试。";
      },
    });
    pollers.set(taskId, handle);
  }

  function handlers(): SseHandlers & { onStarted?: () => void } {
    return {
      onStarted: () => {
        store.isStreaming = true;
      },
      onToken: (event) => store.appendToken(String(event.content ?? "")),
      onToolStart: (event) => store.startTool(event),
      onToolArgs: (event) => store.appendToolArgs(event),
      onToolResult: (event) => {
        const message = store.completeTool(event);
        const taskId = extractAsyncTaskId(event.text);
        if (message && taskId) {
          message.asyncTaskId = taskId;
          startPolling(taskId, message);
        }
      },
      onToolEnd: (event) => store.endTool(event),
      onInterrupt: (event) => {
        if (event.thread_id) {
          threadId.value = String(event.thread_id);
          localStorage.setItem(THREAD_KEY, threadId.value);
        }
        store.setInterrupt(event);
      },
      onDone: (event) => {
        if (event.thread_id) {
          threadId.value = String(event.thread_id);
          localStorage.setItem(THREAD_KEY, threadId.value);
        }
        store.finish({ interrupted: Boolean(event.interrupted) });
      },
      onError: (error) => store.fail(error.message),
      onProtocolError: (message, raw) => {
        console.warn("[sse] 忽略坏帧:", message, raw);
      },
    };
  }

  async function refreshSessions() {
    if (!currentUser.value) return;
    sessions.value = await api.getSessions(currentUser.value.userId, controller.signal);
  }

  async function reload(targetThreadId: string) {
    if (!currentUser.value) return;
    const response = await api.getSessionMessages(
      currentUser.value.userId,
      targetThreadId,
      controller.signal,
    );
    store.restore(response.messages.map(normalize));
  }

  async function bootstrap() {
    try {
      const user = await api.getCurrentUser(controller.signal);
      currentUser.value = { userId: user.user_id, username: user.username };
      await refreshSessions();
      const saved = localStorage.getItem(THREAD_KEY);
      if (saved && sessions.value.some((s) => s.threadId === saved)) {
        threadId.value = saved;
        await reload(saved);
      } else {
        const created = await api.createSession(currentUser.value.userId, controller.signal);
        threadId.value = created.threadId;
        localStorage.setItem(THREAD_KEY, created.threadId);
        store.reset();
      }
    } catch {
      currentUser.value = null;
    } finally {
      isChecking.value = false;
    }
  }

  async function send(content: string) {
    if (!currentUser.value || !threadId.value || isBusy.value || !content.trim()) return;
    store.addUserMessage(content.trim(), currentUser.value.username);
    store.error = "";
    try {
      await api.streamChat(
        {
          message: content.trim(),
          userId: currentUser.value.userId,
          username: currentUser.value.username,
          threadId: threadId.value,
          signal: controller.signal,
        },
        handlers(),
      );
    } catch (error) {
      store.fail(error instanceof Error ? error.message : "请求失败");
    } finally {
      store.isStreaming = false;
      await refreshSessions().catch(() => undefined);
    }
  }

  async function resume(payload: unknown) {
    if (!currentUser.value || !threadId.value || !store.interrupt || isBusy.value) return;
    const previous = store.interrupt;
    const resumePayload = previous.interrupt_id
      ? { [String(previous.interrupt_id)]: payload }
      : payload;
    store.interrupt = null;
    store.isResuming = true;
    store.error = "";
    try {
      await api.resumeChat(
        {
          threadId: threadId.value,
          userId: currentUser.value.userId,
          username: currentUser.value.username,
          resume: resumePayload,
          signal: controller.signal,
        },
        handlers(),
      );
    } catch (error) {
      store.interrupt = previous;
      store.fail(error instanceof Error ? error.message : "恢复失败");
    } finally {
      store.isResuming = false;
      await refreshSessions().catch(() => undefined);
    }
  }

  async function selectSession(id: string) {
    if (isBusy.value) return;
    stopPolling();
    threadId.value = id;
    localStorage.setItem(THREAD_KEY, id);
    store.reset();
    await reload(id);
  }

  function newSession() {
    // 由 bootstrap 流程创建空会话；这里先切到空状态，下一次发送会带回 thread_id。
    threadId.value = null;
    localStorage.removeItem(THREAD_KEY);
    store.reset();
  }

  return {
    currentUser,
    threadId,
    sessions,
    isChecking,
    isBusy,
    bootstrap,
    send,
    resume,
    selectSession,
    newSession,
  };
}
