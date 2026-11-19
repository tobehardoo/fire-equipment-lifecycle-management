import { computed, onUnmounted, ref } from "vue";
import type { SseEvent, SseHandlers } from "../chat/sse";
import { extractAsyncTaskId, pollAsyncTask, type PollHandle } from "../chat/asyncTask";
import { useChatStore, type ChatMessage } from "../stores/chat";
import * as api from "../api/chat";

const THREAD_KEY = "fire-safety.current-thread-id";

/**
 * 后端 Message 是 snake_case 且工具结果字段叫 text（不是 result）、
 * 工具状态叫 tool_status（不是 toolStatus）。这些字段错配会让历史恢复后
 * 工具卡片一片空白且状态丢失——必须在边界一次对齐。
 */
export function normalize(raw: Record<string, unknown>): ChatMessage {
  const role = String(raw.role ?? "assistant");
  const toolStatus = raw.tool_status == null ? undefined : String(raw.tool_status) as ChatMessage["toolStatus"];
  const asyncTaskId = raw.async_task_id == null ? "" : String(raw.async_task_id);
  return {
    id: String(raw.id ?? `msg-${Math.random().toString(36).slice(2)}`),
    role: (["user", "assistant", "tool", "delegation"].includes(role)
      ? role
      : "assistant") as ChatMessage["role"],
    content: String(raw.content ?? ""),
    author: raw.author == null ? undefined : String(raw.author),
    toolName: raw.tool_name == null ? undefined : String(raw.tool_name),
    args: raw.args == null ? undefined : String(raw.args),
    // 后端用 text 存工具结果；result 字段根本不存在
    result: raw.text == null && raw.result == null ? undefined : String(raw.text ?? raw.result ?? ""),
    toolStatus,
    source: raw.source == null ? undefined : String(raw.source),
    subagentName: raw.subagent_name == null ? undefined : String(raw.subagent_name),
    asyncTaskId,
    // 历史里未完成的任务仍要重启轮询，让卡片继续走到终态
    deliveryStatus: asyncTaskId && toolStatus !== "done" && toolStatus !== "failed" ? "pending" : undefined,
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

  onUnmounted(() => {
    stopPolling();
    // 主链路的 SSE fetch 也要取消；否则卸载后回调仍在写 store
    controller.abort();
  });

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
        pollers.delete(taskId);
        message.result = status.result || status.error || "后台任务未返回报告";
        message.toolStatus = status.error ? "failed" : "done";
        if (threadId.value) await reload(threadId.value).catch(() => undefined);
      },
      onGiveUp: (reason) => {
        pollers.delete(taskId);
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
    const restored = response.messages.map(normalize);
    store.restore(restored, response.interrupt);
    // 历史里可能还有在跑的后台任务；不重启轮询，卡片会永远停在"处理中"
    for (const message of restored) {
      if (message.asyncTaskId && message.deliveryStatus === "pending") {
        startPolling(message.asyncTaskId, message);
      }
    }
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
        await refreshSessionList();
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

  /** 先把历史取到手再切状态；失败时保留当前会话，不让界面变成空白。 */
  async function selectSession(id: string) {
    if (isBusy.value || id === threadId.value) return;
    try {
      const response = await api.getSessionMessages(
        currentUser.value?.userId ?? "",
        id,
        controller.signal,
      );
      stopPolling();
      threadId.value = id;
      localStorage.setItem(THREAD_KEY, id);
      const restored = response.messages.map(normalize);
      store.restore(restored, response.interrupt);
      for (const message of restored) {
        if (message.asyncTaskId && message.deliveryStatus === "pending") {
          startPolling(message.asyncTaskId, message);
        }
      }
    } catch (error) {
      store.error = error instanceof Error ? error.message : "切换会话失败";
    }
  }

  function refreshSessionList() {
    return refreshSessions().catch(() => undefined);
  }

  /**
   * 新建会话必须真的调用后端并回填 threadId。
   * 旧实现只把 threadId 置 null 就返回，而 send() 见到 null 直接 return，
   * 用户点完"新会话"后再也发不出消息（B6b 重构漏掉的旧 startNewThread 行为）。
   */
  async function newSession() {
    if (!currentUser.value || isBusy.value) return;
    stopPolling();
    try {
      const created = await api.createSession(currentUser.value.userId, controller.signal);
      threadId.value = created.threadId;
      localStorage.setItem(THREAD_KEY, created.threadId);
      store.reset();
      await refreshSessionList();
    } catch (error) {
      store.error = error instanceof Error ? error.message : "创建会话失败";
    }
  }

  /** 轮询放弃后用户可点卡片重试，不再是一条没有出口的错误提示。 */
  function retryTask(message: ChatMessage) {
    if (!message.asyncTaskId || message.deliveryStatus !== "retryable") return;
    pollers.delete(message.asyncTaskId);
    message.deliveryStatus = "pending";
    store.error = "";
    startPolling(message.asyncTaskId, message);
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
    retryTask,
  };
}
