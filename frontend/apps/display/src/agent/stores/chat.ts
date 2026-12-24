import { ref } from "vue";
import { defineStore } from "pinia";
import type { SseEvent } from "../chat/sse";
import { normalizeVisualization, type ReportArtifact, type Visualization } from "../chat/artifacts";

export type ToolStatus = "calling" | "pending" | "done" | "failed";

export type MessageRole = "user" | "assistant" | "tool" | "delegation";

export interface ChatMessage {
  id: string;
  role: MessageRole;
  content?: string;
  author?: string;
  /** 工具名，仅 tool / delegation 消息有。 */
  toolName?: string;
  args?: string;
  result?: string;
  toolStatus?: ToolStatus;
  source?: string;
  subagentName?: string;
  asyncTaskId?: string;
  deliveryStatus?: "pending" | "delivered" | "retryable";
  visualization?: Visualization;
  report?: ReportArtifact;
  turnState?: "stopped" | "interrupted";
}

const DELEGATION_TOOLS = ["task", "start_async_task"];

let sequence = 0;
function nextId(prefix: string): string {
  sequence += 1;
  return `${prefix}-${Date.now().toString(36)}-${sequence}`;
}

/**
 * 对话状态：消息列表 + 流式标志 + 当前中断。
 *
 * <p>这里只做"事件到达之后状态怎么变"，不发请求、不碰 UI——
 * 这样八种事件的状态效果可以单独断言，不依赖真实流。
 */
export const useChatStore = defineStore("chat", () => {
  const messages = ref<ChatMessage[]>([]);
  const isStreaming = ref(false);
  const isResuming = ref(false);
  const interrupt = ref<Record<string, unknown> | null>(null);
  const error = ref("");

  function findMessage(id: string): ChatMessage | undefined {
    return messages.value.find((message) => message.id === id);
  }

  function addUserMessage(content: string, author: string): ChatMessage {
    const message: ChatMessage = { id: nextId("user"), role: "user", content, author };
    messages.value.push(message);
    return message;
  }

  function ensureAssistantMessage(): ChatMessage {
    const last = messages.value[messages.value.length - 1];
    if (last?.role === "assistant") return last;
    const message: ChatMessage = { id: nextId("assistant"), role: "assistant", content: "" };
    messages.value.push(message);
    return message;
  }

  /** token 一律累加到当前这条助手消息上；没有就新建一条。 */
  function appendToken(text: string): void {
    if (!text) return;
    ensureAssistantMessage().content += text;
  }

  function startTool(event: SseEvent): ChatMessage {
    const id = String(event.tool_call_id ?? nextId("tool"));
    const existing = findMessage(id);
    if (existing) return existing;

    const toolName = String(event.tool_name ?? "");
    const isDelegation = DELEGATION_TOOLS.includes(toolName);
    const message: ChatMessage = {
      id,
      role: isDelegation ? "delegation" : "tool",
      toolName,
      args: "",
      result: "",
      toolStatus: "calling",
      source: String(event.source ?? "main"),
      subagentName: String(event.subagent_name ?? ""),
      asyncTaskId: "",
    };
    messages.value.push(message);
    return message;
  }

  function appendToolArgs(event: SseEvent): void {
    const message = findMessage(String(event.tool_call_id ?? ""));
    if (!message) return;
    message.args += String(event.args ?? "");
    if (message.role === "delegation" && event.subagent_name) {
      message.subagentName = String(event.subagent_name);
      message.source = String(event.subagent_name);
    }
  }

  /**
   * 工具返回。
   *
   * <p>异步任务提交（start_async_task）不用 result 判终态：那只是"已提交"，
   * 真正的终态要等轮询拿到，所以这里刻意不改它的 toolStatus。
   */
  function completeTool(event: SseEvent): ChatMessage | undefined {
    const message = findMessage(String(event.tool_call_id ?? ""));
    if (!message) return undefined;

    // 事件可能只带 tool_call_id；回退到建卡时记下的名字，避免把"已提交"误判成终态。
    const toolName = String(event.tool_name ?? message.toolName ?? "");
    const failed = Boolean(event.error || event.status === "error");
    if (failed || toolName !== "start_async_task") {
      message.toolStatus = failed ? "failed" : "done";
    }
    if (failed || message.role !== "delegation") {
      message.result = String(event.text ?? "") || "工具未返回文本结果";
    } else if (toolName === "task") {
      message.result = String(event.text ?? "") || "子 Agent 未返回最终报告";
    }
    if (event.source && !message.subagentName) {
      message.source = String(event.source);
    }
    message.visualization = normalizeVisualization(event.visualization);
    return message;
  }

  /** tool_end 只把"仍停留在 calling"的卡片降为 pending，已终态的不动。 */
  function endTool(event: SseEvent): void {
    const message = findMessage(String(event.tool_call_id ?? ""));
    if (!message) return;
    if (message.role === "delegation") return;
    if (message.toolStatus === "calling") {
      message.toolStatus = "pending";
    }
  }

  function finishPendingTools(status: ToolStatus = "pending"): void {
    for (const message of messages.value) {
      // 后台任务提交后 toolStatus 保持 calling 等待轮询；流结束/中断时不能把它
      // 改成 pending（更不能在 fail 时改成 failed），否则轮询完成前状态来回跳。
      if (message.role === "delegation" && message.asyncTaskId) continue;
      if (message.toolStatus === "calling") {
        message.toolStatus = status;
      }
    }
  }

  function setInterrupt(event: SseEvent | null): void {
    if (event) finishPendingTools("pending");
    interrupt.value = event as Record<string, unknown> | null;
  }

  function finish(options: { interrupted?: boolean } = {}): void {
    finishPendingTools();
    if (!options.interrupted) interrupt.value = null;
    isStreaming.value = false;
  }

  function fail(message: string): void {
    finishPendingTools("failed");
    error.value = message;
    isStreaming.value = false;
  }

  function reset(): void {
    messages.value = [];
    interrupt.value = null;
    error.value = "";
    isStreaming.value = false;
  }

  /** 在当前回合末尾标注「已停止」或「已打断」，保留已生成的部分内容作为上下文。 */
  function markTurnState(state: "stopped" | "interrupted"): void {
    for (let i = messages.value.length - 1; i >= 0; i -= 1) {
      const msg = messages.value[i];
      if (msg.role === "assistant" || msg.role === "tool" || msg.role === "delegation") {
        msg.turnState = state;
        if (msg.toolStatus === "calling" || msg.toolStatus === "pending") {
          msg.toolStatus = "failed";
        }
        return;
      }
      if (msg.role === "user") break;
    }
    messages.value.push({ id: nextId("assistant"), role: "assistant", content: "", turnState: state });
  }

  function restore(list: ChatMessage[], restoredInterrupt: Record<string, unknown> | null = null): void {
    messages.value = list;
    finishPendingTools("pending");
    interrupt.value = restoredInterrupt;
  }

  return {
    messages,
    isStreaming,
    isResuming,
    interrupt,
    error,
    findMessage,
    addUserMessage,
    appendToken,
    startTool,
    appendToolArgs,
    completeTool,
    endTool,
    finishPendingTools,
    setInterrupt,
    finish,
    fail,
    reset,
    restore,
    markTurnState,
  };
});
