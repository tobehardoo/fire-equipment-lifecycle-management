import { describe, expect, it, vi } from "vitest";
import { extractData, parseSseFrame, processSseFrame } from "./sse";

const frame = (payload: unknown) => `data: ${JSON.stringify(payload)}`;

function collect() {
  const calls: string[] = [];
  const handlers = {
    onToken: vi.fn((event) => calls.push(`token:${String(event.content ?? "")}`)),
    onToolStart: vi.fn(() => calls.push("tool_start")),
    onToolArgs: vi.fn(() => calls.push("tool_args")),
    onToolResult: vi.fn(() => calls.push("tool_result")),
    onToolEnd: vi.fn(() => calls.push("tool_end")),
    onInterrupt: vi.fn(() => calls.push("interrupt")),
    onDone: vi.fn(() => calls.push("done")),
    onError: vi.fn(() => calls.push("error")),
    onProtocolError: vi.fn(() => calls.push("protocol_error")),
  };
  return { calls, handlers };
}

describe("SSE 八分支", () => {
  it("token 交给文本回调，且不是终态", () => {
    const { calls, handlers } = collect();
    const result = processSseFrame(frame({ type: "token", content: "你好" }), handlers);
    expect(result.terminal).toBe(false);
    expect(calls).toEqual(["token:你好"]);
  });

  it("tool_start / tool_args / tool_result / tool_end 各自分流", () => {
    const { calls, handlers } = collect();
    processSseFrame(frame({ type: "tool_start", name: "equipment_search" }), handlers);
    processSseFrame(frame({ type: "tool_args", args: { keyword: "FE" } }), handlers);
    processSseFrame(frame({ type: "tool_result", result: { ok: true } }), handlers);
    processSseFrame(frame({ type: "tool_end", status: "success" }), handlers);
    expect(calls).toEqual(["tool_start", "tool_args", "tool_result", "tool_end"]);
  });

  it("interrupt 是终态：拿到后不再期待后续事件", () => {
    const { calls, handlers } = collect();
    const result = processSseFrame(frame({ type: "interrupt", interrupt_type: "hitl_approval" }), handlers);
    expect(result.terminal).toBe(true);
    expect(calls).toEqual(["interrupt"]);
  });

  it("done 是终态，一次工具往返不应被当成 done", () => {
    const { calls, handlers } = collect();
    expect(processSseFrame(frame({ type: "tool_end" }), handlers).terminal).toBe(false);
    expect(processSseFrame(frame({ type: "done" }), handlers).terminal).toBe(true);
    expect(calls).toEqual(["tool_end", "done"]);
  });

  it("error 既回调也带回错误，由流循环抛给调用方", () => {
    const { calls, handlers } = collect();
    const result = processSseFrame(frame({ type: "error", message: "模型超时" }), handlers);
    expect(result.terminal).toBe(true);
    expect(result.error?.message).toBe("模型超时");
    expect(calls).toEqual(["error"]);
  });

  it("error 缺少 message 时给可读的兜底文案", () => {
    const { handlers } = collect();
    const result = processSseFrame(frame({ type: "error" }), handlers);
    expect(result.error?.message).toBe("Agent 调用失败");
  });
});

describe("边界：坏帧不打断整条流", () => {
  it("未知 type 被忽略，不抛错也不是终态", () => {
    const { handlers, calls } = collect();
    const result = processSseFrame(frame({ type: "heartbeat" }), handlers);
    expect(result).toEqual({ terminal: false });
    expect(calls).toEqual([]);
  });

  it("空 data 帧跳过", () => {
    const { handlers } = collect();
    expect(processSseFrame("data:   ", handlers)).toEqual({ terminal: false });
    expect(handlers.onProtocolError).not.toHaveBeenCalled();
  });

  it("多行 data 拼成一个 JSON", () => {
    const { handlers } = collect();
    const multi = 'data: {"type":"token",\ndata: "content":"分两行"}';
    processSseFrame(multi, handlers);
    expect(handlers.onToken).toHaveBeenCalledOnce();
    expect((handlers.onToken.mock.calls[0][0] as { content: string }).content).toBe("分两行");
  });

  it("非法 JSON 记协议错误但不终止", () => {
    const { handlers } = collect();
    const result = processSseFrame("data: {not json", handlers);
    expect(result.terminal).toBe(false);
    expect(handlers.onProtocolError).toHaveBeenCalledOnce();
  });

  it("缺少 type 字段的帧同样记协议错误", () => {
    const { handlers } = collect();
    processSseFrame('data: {"content":"无类型"}', handlers);
    expect(handlers.onProtocolError).toHaveBeenCalledOnce();
  });
});

describe("data 行提取", () => {
  it("只有注释行时返回 null", () => {
    expect(extractData(": ping")).toBeNull();
  });

  it("支持 data: 后带一个空格与不带空格两种写法", () => {
    expect(extractData('data:{"a":1}')).toBe('{"a":1}');
    expect(extractData('data: {"a":1}')).toBe('{"a":1}');
  });

  it("parseSseFrame 对空帧返回 null", () => {
    expect(parseSseFrame("")).toBeNull();
    expect(parseSseFrame("   ")).toBeNull();
  });
});
