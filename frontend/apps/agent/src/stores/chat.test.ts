import { beforeEach, describe, expect, it } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { useChatStore } from "./chat";

describe("对话状态：八种事件的状态效果", () => {
  beforeEach(() => {
    setActivePinia(createPinia());
  });

  it("token 累加到同一条助手消息，而不是每片一条", () => {
    const chat = useChatStore();
    chat.appendToken("消");
    chat.appendToken("防");
    chat.appendToken("器材");
    expect(chat.messages).toHaveLength(1);
    expect(chat.messages[0]).toMatchObject({ role: "assistant", content: "消防器材" });
  });

  it("空 token 不产生空气泡", () => {
    const chat = useChatStore();
    chat.appendToken("");
    expect(chat.messages).toHaveLength(0);
  });

  it("tool_start 建卡片并置 calling；重复的 tool_start 不重复插入", () => {
    const chat = useChatStore();
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "equipment_search" });
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "equipment_search" });
    expect(chat.messages).toHaveLength(1);
    expect(chat.messages[0]).toMatchObject({ role: "tool", toolStatus: "calling" });
  });

  it("task 类工具记为 delegation 卡片，普通工具记为 tool", () => {
    const chat = useChatStore();
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "equipment_search" });
    chat.startTool({ type: "tool_start", tool_call_id: "t2", tool_name: "start_async_task" });
    expect(chat.messages.map((m) => m.role)).toEqual(["tool", "delegation"]);
  });

  it("tool_args 累加参数串", () => {
    const chat = useChatStore();
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "equipment_search" });
    chat.appendToolArgs({ type: "tool_args", tool_call_id: "t1", args: '{"key' });
    chat.appendToolArgs({ type: "tool_args", tool_call_id: "t1", args: 'word":"FE"}' });
    expect(chat.findMessage("t1")?.args).toBe('{"keyword":"FE"}');
  });

  it("tool_result 成功置 done 并带结果；error 置 failed", () => {
    const chat = useChatStore();
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "equipment_search" });
    chat.completeTool({ type: "tool_result", tool_call_id: "t1", text: "找到 2 台" });
    expect(chat.findMessage("t1")).toMatchObject({ toolStatus: "done", result: "找到 2 台" });

    chat.startTool({ type: "tool_start", tool_call_id: "t2", tool_name: "scrap_equipment" });
    chat.completeTool({ type: "tool_result", tool_call_id: "t2", error: "状态不允许" });
    expect(chat.findMessage("t2")?.toolStatus).toBe("failed");
  });

  it("tool_result 没有文本时给可读兜底，不显示空白卡片", () => {
    const chat = useChatStore();
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "equipment_detail" });
    chat.completeTool({ type: "tool_result", tool_call_id: "t1" });
    expect(chat.findMessage("t1")?.result).toBe("工具未返回文本结果");
  });

  it("start_async_task 的返回不改终态：它只表示已提交", () => {
    const chat = useChatStore();
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "start_async_task" });
    chat.completeTool({ type: "tool_result", tool_call_id: "t1", text: "已提交" });
    // 真正的终态要等轮询，这里必须还停在 calling
    expect(chat.findMessage("t1")?.toolStatus).toBe("calling");
  });

  it("tool_end 把 calling 降为 pending，但不动已有终态", () => {
    const chat = useChatStore();
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "a" });
    chat.endTool({ type: "tool_end", tool_call_id: "t1" });
    expect(chat.findMessage("t1")?.toolStatus).toBe("pending");

    chat.startTool({ type: "tool_start", tool_call_id: "t2", tool_name: "b" });
    chat.completeTool({ type: "tool_result", tool_call_id: "t2", text: "ok" });
    chat.endTool({ type: "tool_end", tool_call_id: "t2" });
    expect(chat.findMessage("t2")?.toolStatus).toBe("done");
  });
});

describe("中断与收尾", () => {
  beforeEach(() => {
    setActivePinia(createPinia());
  });

  it("interrupt 到达时把仍在 calling 的卡片收为 pending，并保存中断数据", () => {
    const chat = useChatStore();
    chat.isStreaming = true;
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "scrap_equipment" });
    chat.setInterrupt({
      type: "interrupt",
      interrupt_type: "hitl_approval",
      interrupt_id: "int-1",
    });
    expect(chat.findMessage("t1")?.toolStatus).toBe("pending");
    expect(chat.interrupt).toMatchObject({ interrupt_type: "hitl_approval" });
  });

  it("done 未标记 interrupted 时收起审批面板", () => {
    const chat = useChatStore();
    chat.setInterrupt({ type: "interrupt", interrupt_type: "hitl_approval" });
    chat.finish({ interrupted: false });
    expect(chat.interrupt).toBeNull();
    expect(chat.isStreaming).toBe(false);
  });

  it("done 标记 interrupted 时保留面板，等待用户恢复", () => {
    const chat = useChatStore();
    chat.setInterrupt({ type: "interrupt", interrupt_type: "hitl_approval" });
    chat.finish({ interrupted: true });
    expect(chat.interrupt).not.toBeNull();
  });

  it("error 事件把未完成卡片标失败并给出错误文案", () => {
    const chat = useChatStore();
    chat.isStreaming = true;
    chat.startTool({ type: "tool_start", tool_call_id: "t1", tool_name: "a" });
    chat.fail("模型超时");
    expect(chat.findMessage("t1")?.toolStatus).toBe("failed");
    expect(chat.error).toBe("模型超时");
    expect(chat.isStreaming).toBe(false);
  });

  it("恢复历史消息时把遗留的 calling 收为 pending", () => {
    const chat = useChatStore();
    chat.restore([
      { id: "a1", role: "user", content: "查一下" },
      { id: "t1", role: "tool", toolName: "x", toolStatus: "calling" },
    ]);
    expect(chat.findMessage("t1")?.toolStatus).toBe("pending");
  });
});
