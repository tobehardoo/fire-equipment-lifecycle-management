import { describe, expect, it } from "vitest";
import {
  approvalDecisions,
  isInternalAgentNarration,
  shouldSendOnEnter,
  userVisibleAssistantContent,
} from "./chatState";

function key(init: Partial<KeyboardEvent> & { key: string }): KeyboardEvent {
  return {
    key: init.key,
    isComposing: init.isComposing ?? false,
    keyCode: init.keyCode ?? 13,
    shiftKey: init.shiftKey ?? false,
    ctrlKey: init.ctrlKey ?? false,
    altKey: init.altKey ?? false,
    metaKey: init.metaKey ?? false,
  } as KeyboardEvent;
}

describe("Enter 发送判定", () => {
  it("裸 Enter 发送", () => {
    expect(shouldSendOnEnter(key({ key: "Enter" }))).toBe(true);
  });

  it("Shift/Ctrl/Alt/Meta + Enter 都是换行或快捷键，不发送", () => {
    for (const modifier of ["shiftKey", "ctrlKey", "altKey", "metaKey"] as const) {
      expect(shouldSendOnEnter(key({ key: "Enter", [modifier]: true }))).toBe(false);
    }
  });

  it("输入法组合中（含 keyCode 229）不发送", () => {
    expect(shouldSendOnEnter(key({ key: "Enter", isComposing: true }))).toBe(false);
    expect(shouldSendOnEnter(key({ key: "Enter", keyCode: 229 }))).toBe(false);
    expect(shouldSendOnEnter(key({ key: "Enter" }), true)).toBe(false);
  });

  it("其它键不发送", () => {
    expect(shouldSendOnEnter(key({ key: "a" }))).toBe(false);
  });
});

describe("审批决策载荷", () => {
  it("每个动作一条决策", () => {
    expect(approvalDecisions([{ id: "1" }, { id: "2" }, { id: "3" }], "approve")).toEqual({
      decisions: [{ type: "approve" }, { type: "approve" }, { type: "approve" }],
    });
  });

  it("空或缺失时返回空数组，调用方据此不发请求", () => {
    expect(approvalDecisions([], "reject")).toEqual({ decisions: [] });
    expect(approvalDecisions(null, "reject")).toEqual({ decisions: [] });
  });
});

describe("消息净化", () => {
  it("识别委派类旁白", () => {
    expect(isInternalAgentNarration("I'll delegate this to a sub-agent")).toBe(true);
    expect(isInternalAgentNarration("我将委派给子 Agent 处理")).toBe(true);
    expect(isInternalAgentNarration("已生成合规报告")).toBe(false);
    expect(isInternalAgentNarration(undefined)).toBe(false);
  });

  it("框架限额错误改写成业务可读结论，而不是原样抛出", () => {
    expect(userVisibleAssistantContent("Tool call limit reached")).toContain("未能形成完整结论");
  });

  it("去掉内部前缀与资源路径行", () => {
    const raw = "主 Agent：已完成分析\n- 资源 ID: abc123\n结论是两台待报废";
    const cleaned = userVisibleAssistantContent(raw);
    expect(cleaned).not.toContain("主 Agent");
    expect(cleaned).not.toContain("资源 ID");
    expect(cleaned).toContain("结论是两台待报废");
  });

  it("业务句子里的资源 ID 不被当成内部前缀抹掉", () => {
    const raw = "资源 ID 为 FE-001 的器材已报废";
    expect(userVisibleAssistantContent(raw)).toBe(raw);
  });

  it("整句委派才过滤，业务句子里的 delegate 不误杀", () => {
    expect(isInternalAgentNarration("We must delegate this approval to the officer")).toBe(false);
    expect(isInternalAgentNarration("I'll delegate this to a sub-agent")).toBe(true);
  });
});
