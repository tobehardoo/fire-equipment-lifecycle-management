/**
 * SSE 帧解析与分发。
 *
 * <p>这是 Agent 侧唯一的协议入口：八种事件类型在此分流，其它模块只消费回调。
 * 之所以先把它单独抽出来并配上断言，是因为重写期间最容易悄悄坏掉、
 * 而肉眼又看不出来的就是这里——流照样在刷，但工具卡片、审批面板可能已经不再出现。
 */

export interface SseEvent {
  type: string;
  [key: string]: unknown;
}

export interface SseHandlers {
  onToken?: (event: SseEvent) => void;
  onToolStart?: (event: SseEvent) => void;
  onToolArgs?: (event: SseEvent) => void;
  onToolResult?: (event: SseEvent) => void;
  onToolEnd?: (event: SseEvent) => void;
  onInterrupt?: (event: SseEvent) => void;
  onDone?: (event: SseEvent) => void;
  onError?: (error: Error) => void;
  /** 帧内容不是合法 JSON：记录但不中断整条流。 */
  onProtocolError?: (message: string, raw: string) => void;
}

export interface DispatchResult {
  /** 终态帧（done / interrupt / error）：拿到之后不应再期待更多事件。 */
  terminal: boolean;
  /** error 帧携带的错误，由流循环负责抛出。 */
  error?: Error;
}

/**
 * 取出 `data:` 行并拼接。
 *
 * <p>SSE 允许一个事件的数据跨多行；后端目前只发单行 JSON，但拼接规则必须保留，
 * 否则将来一旦有多行 data 就会静默丢字段。
 */
export function extractData(rawFrame: string): string | null {
  const lines = rawFrame
    .split(/\r\n|\r|\n/)
    .filter((line) => line === "data" || line.startsWith("data:"))
    .map((line) => line.slice(5).replace(/^ /, ""));
  if (lines.length === 0) return null;
  const data = lines.join("\n");
  return data.trim() ? data : null;
}

/** 解析一帧；空帧返回 null，坏帧返回错误信息而不是抛异常。 */
export function parseSseFrame(rawFrame: string): { event: SseEvent } | { error: string } | null {
  const data = extractData(rawFrame);
  if (data === null) return null;
  try {
    const parsed = JSON.parse(data) as SseEvent;
    if (!parsed || typeof parsed !== "object" || typeof parsed.type !== "string") {
      return { error: "SSE 帧缺少 type 字段" };
    }
    return { event: parsed };
  } catch (cause) {
    return { error: cause instanceof Error ? cause.message : "SSE 帧不是合法 JSON" };
  }
}

/** 按 type 分发；未知 type 忽略（后端加新事件时旧前端不该崩）。 */
export function dispatchSseEvent(event: SseEvent, handlers: SseHandlers): DispatchResult {
  switch (event.type) {
    case "token":
      handlers.onToken?.(event);
      return { terminal: false };
    case "tool_start":
      handlers.onToolStart?.(event);
      return { terminal: false };
    case "tool_args":
      handlers.onToolArgs?.(event);
      return { terminal: false };
    case "tool_result":
      handlers.onToolResult?.(event);
      return { terminal: false };
    case "tool_end":
      handlers.onToolEnd?.(event);
      return { terminal: false };
    case "interrupt":
      handlers.onInterrupt?.(event);
      return { terminal: true };
    case "done":
      handlers.onDone?.(event);
      return { terminal: true };
    case "error": {
      const error = new Error(String(event.message ?? "Agent 调用失败"));
      handlers.onError?.(error);
      return { terminal: true, error };
    }
    default:
      return { terminal: false };
  }
}

/** 解析 + 分发一帧。返回值表示是否为终态帧。 */
export function processSseFrame(rawFrame: string, handlers: SseHandlers): DispatchResult {
  const parsed = parseSseFrame(rawFrame);
  if (parsed === null) return { terminal: false };
  if ("error" in parsed) {
    handlers.onProtocolError?.(parsed.error, rawFrame);
    return { terminal: false };
  }
  return dispatchSseEvent(parsed.event, handlers);
}
