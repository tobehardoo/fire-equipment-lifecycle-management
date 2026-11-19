import { beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { normalize } from "./useChatRuntime";

// api 模块用 vi.mock 隔离；composable 中不产生真实请求
vi.mock("../api/chat", () => ({
  getSessions: vi.fn(),
  createSession: vi.fn(),
  getSessionMessages: vi.fn(),
  requestAsyncTaskStatus: vi.fn(),
  streamChat: vi.fn(),
  resumeChat: vi.fn(),
  getCurrentUser: vi.fn(),
}));

describe("历史消息字段对齐后端 Message", () => {
  beforeEach(() => setActivePinia(createPinia()));

  it("工具结果取 text、状态取 tool_status，而不是前端臆想的 result/toolStatus", () => {
    const message = normalize({
      id: "m-1",
      role: "tool",
      tool_name: "equipment_search",
      tool_status: "done",
      text: "找到 2 台超期器材",
      args: '{"keyword":"FE"}',
    });
    expect(message).toMatchObject({
      id: "m-1",
      role: "tool",
      toolName: "equipment_search",
      toolStatus: "done",
      result: "找到 2 台超期器材",
      args: '{"keyword":"FE"}',
    });
  });

  it("异步任务 ID 取 async_task_id，并标记待轮询", () => {
    const message = normalize({
      id: "m-2",
      role: "delegation",
      tool_status: "calling",
      async_task_id: "task-123",
      source: "analysis-agent",
    });
    expect(message).toMatchObject({
      asyncTaskId: "task-123",
      deliveryStatus: "pending",
      source: "analysis-agent",
    });
  });

  it("已完成的异步任务不再重启轮询", () => {
    const message = normalize({
      id: "m-3",
      role: "delegation",
      tool_status: "done",
      async_task_id: "task-456",
      text: "报告",
    });
    expect(message.deliveryStatus).toBeUndefined();
  });

  it("未知 role 归为 assistant，不让历史消息变成空气泡", () => {
    expect(normalize({ id: "m-4" }).role).toBe("assistant");
  });
});
