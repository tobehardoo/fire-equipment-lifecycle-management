import { computed, onUnmounted, ref } from "vue";
import { HttpError } from "@shared/src/http";
import type { SseHandlers } from "../chat/sse";
import { extractAsyncTaskId, pollAsyncTask, type PollHandle } from "../chat/asyncTask";
import { normalizeReport, normalizeVisualization } from "../chat/artifacts";
import { describeToolActivity } from "../chat/chatState";
import { useChatStore, type ChatMessage } from "../stores/chat";
import * as api from "../api/chat";

export interface QueuedMessage {
  id: string;
  content: string;
}

let queueSeq = 0;

const THREAD_KEY = "fire-safety.current-thread-id";

/**
 * 后端 Message 是 snake_case 且工具结果字段叫 text（不是 result）、
 * 工具状态叫 tool_status（不是 toolStatus）。这些字段错配会让历史恢复后
 * 工具卡片一片空白且状态丢失——必须在边界一次对齐。
 */
export function normalize(raw: Record<string, unknown>): ChatMessage {
  const role = String(raw.role ?? "assistant");
  const toolStatus = raw.tool_status === "error"
    ? "failed"
    : raw.tool_status == null ? undefined : String(raw.tool_status) as ChatMessage["toolStatus"];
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
    visualization: normalizeVisualization(raw.visualization),
    report: normalizeReport(raw.report),
  };
}

/**
 * Agent 应用的运行时：把协议层（sse/stream）、状态层（chat store）与会话 API 接起来。
 * UI 只调用 send / resume / bootstrap / selectSession，不直接碰流细节。
 */
export function useChatRuntime() {
  const store = useChatStore();
  const currentUser = ref<{ userId: string; username: string; role?: string | null; platformAdmin: boolean } | null>(null);
  const threadId = ref<string | null>(null);
  const sessions = ref<api.Session[]>([]);
  const archivedSessions = ref<api.Session[]>([]);
  const isChecking = ref(true);
  const isSending = ref(false);
  const isOpening = ref(false);
  const isManagingSession = ref(false);
  const queuedMessages = ref<QueuedMessage[]>([]);
  const queuePaused = ref(false);
  const hasActiveChat = computed(() => isSending.value || store.isResuming);
  const isBusy = computed(() => isChecking.value || isOpening.value || isManagingSession.value || hasActiveChat.value);
  const liveActivity = computed(() => {
    if (store.isResuming) return "正在继续执行原任务…";
    if (!hasActiveChat.value) {
      if (queuePaused.value && queuedMessages.value.length > 0) {
        return `队列已暂停（${queuedMessages.value.length} 条待发送）`;
      }
      return "";
    }
    for (let i = store.messages.length - 1; i >= 0; i -= 1) {
      const m = store.messages[i];
      if ((m.role === "tool" || m.role === "delegation") && (m.toolStatus === "calling" || m.toolStatus === "pending")) {
        return `${describeToolActivity(m.toolName, m.toolStatus, m.subagentName)}…`;
      }
      if (m.role === "user") break;
    }
    return store.isStreaming ? "正在整理回复…" : "正在分析需求…";
  });
  const controller = new AbortController();
  let turnAbort: AbortController | null = null;
  let turnSeq = 0;
  const pollers = new Map<string, PollHandle>();
  let navigationRequest = 0;
  let listRequest = 0;

  function stopPolling() {
    for (const handle of pollers.values()) handle.stop();
    pollers.clear();
  }

  onUnmounted(() => {
    stopPolling();
    controller.abort();
  });

  function clearSession() {
    navigationRequest += 1;
    listRequest += 1;
    turnSeq += 1;
    turnAbort?.abort();
    turnAbort = null;
    queuedMessages.value = [];
    queuePaused.value = false;
    stopPolling();
    currentUser.value = null;
    threadId.value = null;
    sessions.value = [];
    archivedSessions.value = [];
    isOpening.value = false;
    store.reset();
  }

  function expireSession(error: unknown): boolean {
    if (!(error instanceof HttpError) || error.status !== 401) return false;
    const wasLoggedIn = Boolean(currentUser.value);
    clearSession();
    if (wasLoggedIn) store.error = "登录已失效，请重新登录。";
    return true;
  }

  function startPolling(taskId: string, message: ChatMessage) {
    const user = currentUser.value;
    if (!user || pollers.has(taskId)) return;
    const handle = pollAsyncTask({
      fetchStatus: async (signal) => {
        try {
          return await api.requestAsyncTaskStatus(taskId, user.userId, signal);
        } catch (error) {
          if (!signal.aborted && currentUser.value === user) expireSession(error);
          throw error;
        }
      },
      onStatus: (status) => {
        if (status.done && !status.delivered) {
          message.result = "分析已完成，等待当前对话确认完成后自动投递结果…";
        }
      },
      onDelivered: (status) => {
        pollers.delete(taskId);
        message.deliveryStatus = "delivered";
        message.result = status.result || status.error || "后台任务未返回报告";
        message.toolStatus = status.error ? "failed" : "done";
        // 投递已持久化。只更新对应卡片，避免旧历史覆盖此时正在流式输出的新消息。
        message.visualization = normalizeVisualization(status.visualization);
        message.report = normalizeReport(status.report);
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

  function handlers(runId?: number, signal?: AbortSignal): SseHandlers & { onStarted?: () => void } {
    const user = currentUser.value;
    const active = () =>
      !controller.signal.aborted
      && !signal?.aborted
      && (runId === undefined || runId === turnSeq)
      && currentUser.value === user;
    return {
      onStarted: () => {
        if (active()) store.isStreaming = true;
      },
      onToken: (event) => {
        if (active()) store.appendToken(String(event.content ?? ""));
      },
      onToolStart: (event) => {
        if (active()) store.startTool(event);
      },
      onToolArgs: (event) => {
        if (active()) store.appendToolArgs(event);
      },
      onToolResult: (event) => {
        if (!active()) return;
        const message = store.completeTool(event);
        if (message?.toolName !== "start_async_task" || message.toolStatus === "failed") return;
        const taskId = extractAsyncTaskId(event.async_task_id) ?? extractAsyncTaskId(event.text);
        if (taskId) {
          message.asyncTaskId = taskId;
          message.deliveryStatus = "pending";
          startPolling(taskId, message);
        } else {
          message.toolStatus = "failed";
          message.result = "后台任务未返回可查询的标识。";
        }
      },
      onToolEnd: (event) => {
        if (active()) store.endTool(event);
      },
      onInterrupt: (event) => {
        if (active()) store.setInterrupt(event);
      },
      onDone: (event) => {
        if (active()) store.finish({ interrupted: Boolean(event.interrupted) });
      },
      onError: (error) => {
        if (active()) store.fail(error.message);
      },
      onProtocolError: (message) => {
        console.warn("[sse] 忽略坏帧:", message);
      },
    };
  }

  async function refreshSessions() {
    const user = currentUser.value;
    if (!user) return;
    const request = ++listRequest;
    const active = () => request === listRequest && !controller.signal.aborted;
    try {
      const list = await api.getSessions(user.userId, controller.signal);
      if (active()) sessions.value = list;
    } catch (error) {
      if (active()) throw error;
    }
  }

  function refreshSessionList() {
    return refreshSessions().catch(expireSession);
  }

  function restoreHistory(response: api.SessionMessages) {
    const history = response.messages.map(normalize);
    const taskCards = new Map<string, ChatMessage>();
    for (const message of history) {
      if (message.role === "delegation" && message.asyncTaskId) {
        taskCards.set(message.asyncTaskId, message);
      }
    }
    const restored = history.filter((message) => {
      const taskId = message.asyncTaskId;
      if (!taskId || message.role !== "assistant" || message.id !== `async-task-result:${taskId}`) return true;
      const task = taskCards.get(taskId);
      if (!task) return true;
      // 后端以独立消息持久化投递，前台还原为轮询完成时的任务卡片。
      task.deliveryStatus = "delivered";
      task.toolStatus = task.toolStatus === "failed" ? "failed" : "done";
      task.result = message.content;
      task.visualization = message.visualization;
      task.report = message.report;
      return false;
    });
    store.restore(restored, response.interrupt);
    for (const message of store.messages) {
      if (message.asyncTaskId && message.deliveryStatus === "pending") {
        startPolling(message.asyncTaskId, message);
      }
    }
  }

  async function bootstrap() {
    isChecking.value = true;
    try {
      const user = await api.getCurrentUser(controller.signal);
      if (controller.signal.aborted) return;
      currentUser.value = { userId: user.user_id, username: user.username, role: user.role,
        platformAdmin: user.platform_admin === true };
      await refreshSessions();
      if (controller.signal.aborted) return;
      const saved = localStorage.getItem(THREAD_KEY);
      if (saved && sessions.value.some((s) => s.threadId === saved)) {
        await openSession(saved);
      } else {
        await openSession();
      }
    } catch (error) {
      if (controller.signal.aborted || expireSession(error)) return;
      clearSession();
      store.error = error instanceof Error ? error.message : "无法恢复登录状态。";
    } finally {
      isChecking.value = false;
    }
  }

  function enqueue(content: string) {
    const cleaned = content.trim();
    if (!cleaned) return;
    queueSeq += 1;
    queuedMessages.value.push({ id: `q-${Date.now().toString(36)}-${queueSeq}`, content: cleaned });
  }

  function moveQueued(id: string, delta: -1 | 1) {
    const idx = queuedMessages.value.findIndex((item) => item.id === id);
    const target = idx + delta;
    if (idx < 0 || target < 0 || target >= queuedMessages.value.length) return;
    const next = [...queuedMessages.value];
    const [item] = next.splice(idx, 1);
    next.splice(target, 0, item);
    queuedMessages.value = next;
  }

  function removeQueued(id: string) {
    queuedMessages.value = queuedMessages.value.filter((item) => item.id !== id);
    if (queuedMessages.value.length === 0) queuePaused.value = false;
  }

  function editQueued(id: string): string {
    const item = queuedMessages.value.find((entry) => entry.id === id);
    if (!item) return "";
    removeQueued(id);
    return item.content;
  }

  function stop(reason: "stopped" | "interrupted" = "stopped") {
    if (!hasActiveChat.value && !turnAbort) return;
    turnSeq += 1;
    turnAbort?.abort();
    turnAbort = null;
    isSending.value = false;
    store.isStreaming = false;
    store.isResuming = false;
    store.markTurnState(reason);
    if (reason === "stopped" && queuedMessages.value.length > 0) {
      queuePaused.value = true;
    }
  }

  async function drainNextIfReady() {
    if (queuePaused.value || isBusy.value || store.interrupt || queuedMessages.value.length === 0) return;
    const next = queuedMessages.value.shift();
    if (!next) return;
    await send(next.content);
  }

  function resumeQueue() {
    queuePaused.value = false;
    void drainNextIfReady();
  }

  async function sendQueuedNow(id: string) {
    const item = queuedMessages.value.find((entry) => entry.id === id);
    if (!item) return;
    queuedMessages.value = queuedMessages.value.filter((entry) => entry.id !== id);
    queuePaused.value = false;
    if (hasActiveChat.value) {
      stop("interrupted");
    }
    if (store.interrupt) {
      await discardInterruptAndSend(item.content);
      return;
    }
    await send(item.content);
  }

  async function discardInterruptAndSend(content: string) {
    const cleaned = content.trim();
    if (!cleaned) return;
    store.interrupt = null;
    store.messages.push({
      id: `notice-${Date.now().toString(36)}`,
      role: "assistant",
      content: "已放弃上一待确认操作。",
    });
    await send(cleaned);
  }

  async function send(content: string) {
    const user = currentUser.value;
    const thread = threadId.value;
    const message = content.trim();
    if (!user || !thread || !message) return;
    // 执行中自动进入队列，不丢消息也不阻塞用户输入。
    if (isBusy.value) {
      enqueue(message);
      return;
    }
    if (store.interrupt) return;

    const myTurn = ++turnSeq;
    const localAbort = new AbortController();
    turnAbort = localAbort;
    const onParentAbort = () => localAbort.abort();
    controller.signal.addEventListener("abort", onParentAbort, { once: true });

    isSending.value = true;
    store.addUserMessage(message, user.username);
    store.error = "";
    try {
      await api.streamChat(
        {
          message,
          userId: user.userId,
          username: user.username,
          threadId: thread,
          signal: localAbort.signal,
        },
        handlers(myTurn, localAbort.signal),
      );
    } catch (error) {
      if (myTurn === turnSeq && currentUser.value === user && !localAbort.signal.aborted && !expireSession(error)) {
        store.fail(error instanceof Error ? error.message : "请求失败");
      }
    } finally {
      controller.signal.removeEventListener("abort", onParentAbort);
      if (myTurn === turnSeq) {
        turnAbort = null;
        isSending.value = false;
        store.isStreaming = false;
        await refreshSessionList();
        await drainNextIfReady();
      }
    }
  }

  async function resume(payload: unknown) {
    const user = currentUser.value;
    const thread = threadId.value;
    if (!user || !thread || !store.interrupt || isBusy.value) return;
    const previous = store.interrupt;
    const resumePayload = previous.interrupt_id
      ? { [String(previous.interrupt_id)]: payload }
      : payload;
    store.interrupt = null;
    store.isResuming = true;
    store.error = "";
    const myTurn = ++turnSeq;
    const localAbort = new AbortController();
    turnAbort = localAbort;
    const onParentAbort = () => localAbort.abort();
    controller.signal.addEventListener("abort", onParentAbort, { once: true });
    try {
      await api.resumeChat(
        {
          threadId: thread,
          userId: user.userId,
          username: user.username,
          resume: resumePayload,
          signal: localAbort.signal,
        },
        handlers(myTurn, localAbort.signal),
      );
    } catch (error) {
      if (myTurn === turnSeq && currentUser.value === user && !localAbort.signal.aborted && !expireSession(error)) {
        // 先向服务端核对最新会话状态，避免后端已提交状态转移时重新展示过期审批卡片。
        try {
          const refreshed = await api.getSessionMessages(user.userId, thread, controller.signal);
          if (currentUser.value === user && threadId.value === thread) {
            restoreHistory(refreshed);
          }
        } catch {
          store.interrupt ??= previous;
        }
        store.fail(error instanceof Error ? error.message : "恢复失败");
      }
    } finally {
      controller.signal.removeEventListener("abort", onParentAbort);
      if (myTurn === turnSeq) {
        turnAbort = null;
        store.isStreaming = false;
        store.isResuming = false;
        await refreshSessionList();
        await drainNextIfReady();
      }
    }
  }

  /** 只提交最后一次选择，失败时保留原对话和原对话的轮询。 */
  async function openSession(targetThreadId?: string) {
    const user = currentUser.value;
    if (!user) return;
    const request = ++navigationRequest;
    const active = () => request === navigationRequest && !controller.signal.aborted;
    isOpening.value = true;
    try {
      const response = targetThreadId
        ? await api.getSessionMessages(user.userId, targetThreadId, controller.signal)
        : null;
      const id = targetThreadId ?? (await api.createSession(user.userId, controller.signal)).threadId;
      if (!active()) return;
      stopPolling();
      threadId.value = id;
      localStorage.setItem(THREAD_KEY, id);
      store.reset();
      if (response) restoreHistory(response);
      else await refreshSessionList();
    } catch (error) {
      if (active() && !expireSession(error)) {
        store.error = error instanceof Error ? error.message : "无法打开会话";
      }
    } finally {
      if (active()) isOpening.value = false;
    }
  }

  async function selectSession(id: string) {
    if (isChecking.value || isManagingSession.value || hasActiveChat.value) return;
    if (id !== threadId.value || isOpening.value) await openSession(id);
  }

  async function newSession() {
    if (!isBusy.value) await openSession();
  }

  async function renameSession(id: string, title: string): Promise<boolean> {
    const user = currentUser.value;
    const cleaned = title.trim();
    if (!user || isBusy.value || !cleaned || Array.from(cleaned).length > 80) return false;
    isManagingSession.value = true;
    store.error = "";
    try {
      const updated = await api.renameSession(id, cleaned, controller.signal);
      if (currentUser.value !== user || controller.signal.aborted) return false;
      listRequest += 1;
      sessions.value = sessions.value.map((session) => session.threadId === id ? updated : session);
      return true;
    } catch (error) {
      if (currentUser.value === user && !controller.signal.aborted && !expireSession(error)) {
        store.error = error instanceof Error ? error.message : "无法重命名会话。";
      }
      return false;
    } finally {
      isManagingSession.value = false;
    }
  }

  async function deleteSession(id: string): Promise<boolean> {
    const user = currentUser.value;
    if (!user || isBusy.value) return false;
    isManagingSession.value = true;
    store.error = "";
    try {
      await api.deleteSession(id, controller.signal);
      if (currentUser.value !== user || controller.signal.aborted) return false;
      listRequest += 1;
      sessions.value = sessions.value.filter((session) => session.threadId !== id);
      if (threadId.value === id) {
        stopPolling();
        threadId.value = null;
        localStorage.removeItem(THREAD_KEY);
        store.reset();
        if (sessions.value.length) await openSession(sessions.value[0].threadId);
      }
      return true;
    } catch (error) {
      if (currentUser.value === user && !controller.signal.aborted && !expireSession(error)) {
        store.error = error instanceof Error ? error.message : "无法删除会话。";
      }
      return false;
    } finally {
      isManagingSession.value = false;
    }
  }

  async function loadArchivedSessions(): Promise<void> {
    const user = currentUser.value;
    if (!user) return;
    try {
      const list = await api.getSessions(user.userId, controller.signal, true);
      if (currentUser.value === user && !controller.signal.aborted) {
        archivedSessions.value = list;
      }
    } catch (error) {
      if (currentUser.value === user && !controller.signal.aborted && !expireSession(error)) {
        store.error = error instanceof Error ? error.message : "无法读取已归档会话。";
      }
    }
  }

  async function archiveSession(id: string): Promise<boolean> {
    const user = currentUser.value;
    if (!user || isBusy.value) return false;
    isManagingSession.value = true;
    store.error = "";
    try {
      const updated = await api.setSessionArchived(id, true, controller.signal);
      if (currentUser.value !== user || controller.signal.aborted) return false;
      listRequest += 1;
      sessions.value = sessions.value.filter((session) => session.threadId !== id);
      archivedSessions.value = [updated, ...archivedSessions.value.filter((s) => s.threadId !== id)];
      if (threadId.value === id) {
        stopPolling();
        threadId.value = null;
        localStorage.removeItem(THREAD_KEY);
        store.reset();
        if (sessions.value.length) await openSession(sessions.value[0].threadId);
      }
      return true;
    } catch (error) {
      if (currentUser.value === user && !controller.signal.aborted && !expireSession(error)) {
        store.error = error instanceof Error ? error.message : "无法归档会话。";
      }
      return false;
    } finally {
      isManagingSession.value = false;
    }
  }

  async function restoreSession(id: string): Promise<boolean> {
    const user = currentUser.value;
    if (!user || isBusy.value) return false;
    isManagingSession.value = true;
    store.error = "";
    try {
      const updated = await api.setSessionArchived(id, false, controller.signal);
      if (currentUser.value !== user || controller.signal.aborted) return false;
      listRequest += 1;
      archivedSessions.value = archivedSessions.value.filter((session) => session.threadId !== id);
      sessions.value = [updated, ...sessions.value.filter((s) => s.threadId !== id)];
      return true;
    } catch (error) {
      if (currentUser.value === user && !controller.signal.aborted && !expireSession(error)) {
        store.error = error instanceof Error ? error.message : "无法恢复会话。";
      }
      return false;
    } finally {
      isManagingSession.value = false;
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
    archivedSessions,
    queuedMessages,
    queuePaused,
    liveActivity,
    isChecking,
    isBusy,
    hasActiveChat,
    bootstrap,
    send,
    stop,
    enqueue,
    moveQueued,
    removeQueued,
    editQueued,
    sendQueuedNow,
    resumeQueue,
    discardInterruptAndSend,
    resume,
    selectSession,
    newSession,
    renameSession,
    archiveSession,
    restoreSession,
    loadArchivedSessions,
    deleteSession,
    clearSession,
    retryTask,
  };
}
