import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { defineComponent, h } from "vue";
import { mount } from "@vue/test-utils";
import { HttpError } from "@shared/src/http";
import * as api from "../api/chat";
import { useChatStore } from "../stores/chat";
import { normalize, useChatRuntime } from "./useChatRuntime";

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

  it("恢复历史中的图表与报告，并由产物 ID 生成站内入口", () => {
    const artifactId = "a".repeat(32);
    const reportId = "b".repeat(32);
    const message = normalize({
      id: "report-message",
      visualization: { kind: "link", artifact_id: artifactId, src: "https://outside.invalid/chart" },
      report: { report_id: reportId, label: "下载合规报告", download_src: "https://outside.invalid/report" },
    });
    expect(message.visualization).toEqual({
      kind: "link",
      src: `/visualizations/${artifactId}`,
      downloadSrc: `/visualizations/${artifactId}?download=1`,
    });
    expect(message.report).toEqual({ id: reportId, label: "下载合规报告" });
  });

  it("丢弃无受控 ID 的外部资源和非栅格数据 URL", () => {
    const message = normalize({
      visualization: { kind: "image", src: "data:image/svg+xml;base64,PHN2Zy8+" },
      report: { report_id: "https://outside.invalid/" },
    });
    expect(message.visualization).toBeUndefined();
    expect(message.report).toBeUndefined();
  });
});

function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((callback) => {
    resolve = callback;
  });
  return { promise, resolve };
}

describe("会话运行时", () => {
  const thread = { threadId: "current", title: "当前对话", createdAt: "" };
  let runtime: ReturnType<typeof useChatRuntime>;
  let store: ReturnType<typeof useChatStore>;
  let wrapper: ReturnType<typeof mount>;

  beforeEach(async () => {
    vi.resetAllMocks();
    localStorage.clear();
    vi.mocked(api.getCurrentUser).mockResolvedValue({ user_id: "user-1", username: "巡检员" });
    vi.mocked(api.getSessions).mockResolvedValue([thread]);
    vi.mocked(api.createSession).mockResolvedValue(thread);
    wrapper = mount(defineComponent({
      setup() {
        store = useChatStore();
        runtime = useChatRuntime();
        return () => h("div");
      },
    }), { global: { plugins: [createPinia()] } });
    await runtime.bootstrap();
  });

  afterEach(() => {
    wrapper.unmount();
    vi.useRealTimers();
  });

  it("请求发出后锁定会话切换，新消息自动进入排队并在前序完成后发送", async () => {
    const firstStream = deferred<void>();
    const queuedStream = deferred<void>();
    vi.mocked(api.streamChat)
      .mockReturnValueOnce(firstStream.promise)
      .mockReturnValueOnce(queuedStream.promise);
    const first = runtime.send("第一次发送");
    expect(runtime.isBusy.value).toBe(true);
    await runtime.send("排队消息");
    await runtime.selectSession("other");
    expect(api.streamChat).toHaveBeenCalledOnce();
    expect(runtime.queuedMessages.value.map((q) => q.content)).toEqual(["排队消息"]);
    expect(api.getSessionMessages).not.toHaveBeenCalled();
    queuedStream.resolve(undefined);
    firstStream.resolve(undefined);
    await first;
    expect(api.streamChat).toHaveBeenCalledTimes(2);
    expect(runtime.queuedMessages.value).toEqual([]);
    expect(runtime.isBusy.value).toBe(false);
  });

  it("支持队列排序、停止暂停队列、立即发送打断与放弃挂起审批", async () => {
    const firstStream = deferred<void>();
    vi.mocked(api.streamChat)
      .mockReturnValueOnce(firstStream.promise)
      .mockResolvedValueOnce(undefined)
      .mockResolvedValueOnce(undefined);

    const first = runtime.send("任务一");
    await runtime.send("任务二");
    await runtime.send("任务三");
    const secondId = runtime.queuedMessages.value[0].id;
    runtime.moveQueued(secondId, 1);
    expect(runtime.queuedMessages.value.map((q) => q.content)).toEqual(["任务三", "任务二"]);

    // 点停止：标注已停止并暂停队列
    runtime.stop("stopped");
    expect(runtime.queuePaused.value).toBe(true);
    expect(store.messages.at(-1)?.turnState).toBe("stopped");
    firstStream.resolve(undefined);
    await first;
    expect(api.streamChat).toHaveBeenCalledOnce();

    // 队列项立即发送：执行任务三并在其完成后自动顺延执行剩余队列项（任务二）
    const thirdId = runtime.queuedMessages.value[0].id;
    await runtime.sendQueuedNow(thirdId);
    expect(api.streamChat).toHaveBeenCalledTimes(3);
    expect(runtime.queuedMessages.value).toEqual([]);

    // HITL 挂起时放弃并发送新指令
    store.interrupt = { interrupt_id: "i-pending", interrupt_type: "hitl_approval" };
    await runtime.discardInterruptAndSend("改为查询台账");
    expect(store.interrupt).toBeNull();
    expect(store.messages.some((m) => m.content === "已放弃上一待确认操作。")).toBe(true);
    expect(api.streamChat).toHaveBeenCalledTimes(4);
  });

  it("多次选择时只提交最后选中的会话和中断", async () => {
    const first = deferred<api.SessionMessages>();
    const latest = deferred<api.SessionMessages>();
    vi.mocked(api.getSessionMessages)
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(latest.promise);
    const openingFirst = runtime.selectSession("old");
    const openingLatest = runtime.selectSession("latest");
    latest.resolve({
      messages: [{ id: "m-latest", content: "最新会话" }],
      interrupt: { interrupt_id: "latest-approval" },
    });
    await openingLatest;
    first.resolve({ messages: [{ id: "m-old", content: "旧会话" }], interrupt: null });
    await openingFirst;
    expect(runtime.threadId.value).toBe("latest");
    expect(store.messages.map((message) => message.id)).toEqual(["m-latest"]);
    expect(store.interrupt).toEqual({ interrupt_id: "latest-approval" });
  });

  it("异步投递直接更新所属任务卡片，保留进行中的对话", async () => {
    vi.useFakeTimers();
    const taskId = "3f2b8c1e-9a4d-4c6f-8b2a-1d5e7f9a0b3c";
    vi.mocked(api.streamChat).mockImplementationOnce(async (_request, handlers) => {
      handlers.onToolStart?.({ type: "tool_start", tool_call_id: "task", tool_name: "start_async_task" });
      handlers.onToolResult?.({ type: "tool_result", tool_call_id: "task", text: JSON.stringify({ task_id: taskId }) });
    });
    vi.mocked(api.requestAsyncTaskStatus).mockResolvedValueOnce({
      done: true,
      delivered: true,
      result: "报告已生成",
      visualization: { kind: "link", artifact_id: "a".repeat(32) },
      report: { report_id: "b".repeat(32) },
    });
    await runtime.send("生成合规报告");
    const stream = deferred<void>();
    vi.mocked(api.streamChat).mockReturnValueOnce(stream.promise);
    const followUp = runtime.send("顺便说明巡检口径");
    await vi.advanceTimersByTimeAsync(3_000);
    expect(store.findMessage("task")).toMatchObject({
      result: "报告已生成",
      toolStatus: "done",
      visualization: { kind: "link" },
      report: { id: "b".repeat(32) },
    });
    expect(store.messages.at(-1)?.content).toBe("顺便说明巡检口径");
    expect(api.getSessionMessages).not.toHaveBeenCalled();
    stream.resolve(undefined);
    await followUp;
  });

  it("普通工具返回的 UUID 不会被当成后台任务", async () => {
    vi.useFakeTimers();
    vi.mocked(api.streamChat).mockImplementationOnce(async (_request, handlers) => {
      handlers.onToolStart?.({ type: "tool_start", tool_call_id: "tool", tool_name: "equipment_search" });
      handlers.onToolResult?.({ type: "tool_result", tool_call_id: "tool", text: "3f2b8c1e-9a4d-4c6f-8b2a-1d5e7f9a0b3c" });
    });
    await runtime.send("查询器材");
    await vi.advanceTimersByTimeAsync(3_000);
    expect(api.requestAsyncTaskStatus).not.toHaveBeenCalled();
  });

  it("请求返回 401 时退出对话并清理当前身份和消息", async () => {
    vi.mocked(api.streamChat).mockRejectedValueOnce(new HttpError("登录已失效", 401));
    await runtime.send("发送时过期");
    expect(runtime.currentUser.value).toBeNull();
    expect(runtime.threadId.value).toBeNull();
    expect(store.messages).toEqual([]);
    expect(store.error).toContain("重新登录");
  });

  it("恢复审批失败时按正确参数顺序拉取服务端最新状态并还原消息", async () => {
    store.interrupt = { interrupt_id: "i-1", interrupt_type: "hitl_approval" };
    vi.mocked(api.resumeChat).mockRejectedValueOnce(new Error("网络中断"));
    vi.mocked(api.getSessionMessages).mockResolvedValueOnce({
      messages: [{ id: "m-synced", role: "assistant", content: "已同步" }],
      interrupt: null,
    });
    await runtime.resume({ decisions: [{ type: "approve" }] });
    expect(api.getSessionMessages).toHaveBeenCalledWith("user-1", "current", expect.any(AbortSignal));
    expect(store.messages.map((message) => message.id)).toEqual(["m-synced"]);
    expect(store.interrupt).toBeNull();
  });
});
