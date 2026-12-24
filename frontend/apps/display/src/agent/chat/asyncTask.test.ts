import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { AsyncTaskStatus } from "./asyncTask";
import { asyncTaskToolStatus, extractAsyncTaskId, pollAsyncTask } from "./asyncTask";

const status = (overrides: Partial<AsyncTaskStatus> = {}): AsyncTaskStatus => ({
  done: false,
  ...overrides,
});

describe("异步任务轮询状态机", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("首次探测延迟一个 interval（刚提交必然还是 running）", async () => {
    const fetchStatus = vi.fn().mockResolvedValue(status());
    pollAsyncTask({ fetchStatus, intervalMs: 1000 });
    expect(fetchStatus).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1000);
    expect(fetchStatus).toHaveBeenCalledOnce();
  });

  it("执行完成但未投递时继续轮询，直到投递完成", async () => {
    const fetchStatus = vi
      .fn()
      .mockResolvedValueOnce(status({ done: true, delivered: false }))
      .mockResolvedValueOnce(status({ done: true, delivered: true, result: "报告" }));
    const onDelivered = vi.fn();
    const onStatus = vi.fn();

    pollAsyncTask({ fetchStatus, intervalMs: 100, onDelivered, onStatus });

    await vi.advanceTimersByTimeAsync(100);
    expect(onDelivered).not.toHaveBeenCalled();
    expect(onStatus).toHaveBeenCalledOnce();

    await vi.advanceTimersByTimeAsync(100);
    expect(onDelivered).toHaveBeenCalledOnce();
    expect(onDelivered.mock.calls[0][0]).toMatchObject({ result: "报告" });
    expect(fetchStatus).toHaveBeenCalledTimes(2);
  });

  it("投递完成后停止，不再继续请求", async () => {
    const fetchStatus = vi.fn().mockResolvedValue(status({ done: true, delivered: true }));
    pollAsyncTask({ fetchStatus, intervalMs: 100 });
    await vi.advanceTimersByTimeAsync(100);
    await vi.advanceTimersByTimeAsync(500);
    expect(fetchStatus).toHaveBeenCalledOnce();
  });

  it("连续 3 次查询失败后放弃，并把最后一次错误带出来", async () => {
    const fetchStatus = vi.fn().mockRejectedValue(new Error("网络抖动"));
    const onGiveUp = vi.fn();
    pollAsyncTask({ fetchStatus, intervalMs: 100, onGiveUp });

    await vi.advanceTimersByTimeAsync(100);
    await vi.advanceTimersByTimeAsync(100);
    expect(onGiveUp).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(100);

    expect(onGiveUp).toHaveBeenCalledWith("errors", "网络抖动");
    const calls = fetchStatus.mock.calls.length;
    await vi.advanceTimersByTimeAsync(500);
    expect(fetchStatus).toHaveBeenCalledTimes(calls);
  });

  it("中间成功一次会把连续错误计数清零", async () => {
    const fetchStatus = vi
      .fn()
      .mockRejectedValueOnce(new Error("1"))
      .mockRejectedValueOnce(new Error("2"))
      .mockResolvedValueOnce(status())
      .mockRejectedValueOnce(new Error("3"))
      .mockRejectedValueOnce(new Error("4"));
    const onGiveUp = vi.fn();
    pollAsyncTask({ fetchStatus, intervalMs: 10, onGiveUp });

    for (let i = 0; i < 5; i += 1) await vi.advanceTimersByTimeAsync(10);
    expect(onGiveUp).not.toHaveBeenCalled();
  });

  it("达到次数上限后放弃（长任务不会无限轮询）", async () => {
    const fetchStatus = vi.fn().mockResolvedValue(status());
    const onGiveUp = vi.fn();
    pollAsyncTask({ fetchStatus, intervalMs: 10, maxAttempts: 3, onGiveUp });

    await vi.advanceTimersByTimeAsync(30);
    expect(onGiveUp).toHaveBeenCalledWith("max-attempts");
  });

  it("stop() 之后不再请求也不再回调", async () => {
    const fetchStatus = vi.fn().mockResolvedValue(status());
    const onStatus = vi.fn();
    const handle = pollAsyncTask({ fetchStatus, intervalMs: 10, onStatus });

    await vi.advanceTimersByTimeAsync(10);
    handle.stop();
    await vi.advanceTimersByTimeAsync(100);
    expect(fetchStatus).toHaveBeenCalledOnce();
    expect(onStatus).toHaveBeenCalledOnce();
  });
});

describe("任务 ID 提取", () => {
  const uuid = "3f2b8c1e-9a4d-4c6f-8b2a-1d5e7f9a0b3c";

  it("从 JSON 文本的任意层级里捞出 UUID", () => {
    expect(extractAsyncTaskId(JSON.stringify({ data: { task_id: uuid } }))).toBe(uuid);
  });

  it("从纯文本里捞出 UUID", () => {
    expect(extractAsyncTaskId(`已提交，任务 ${uuid} 运行中`)).toBe(uuid);
  });

  it("没有 UUID 时返回 null，调用方据此把卡片标失败", () => {
    expect(extractAsyncTaskId("已提交")).toBeNull();
    expect(extractAsyncTaskId(null)).toBeNull();
    expect(extractAsyncTaskId({ status: "ok" })).toBeNull();
  });

  it("嵌套数组里的 ID 也能取到", () => {
    expect(extractAsyncTaskId({ items: [{ id: uuid }] })).toBe(uuid);
  });
});

describe("工具状态映射", () => {
  it("有 error 即 failed，否则 done", () => {
    expect(asyncTaskToolStatus({ done: true, error: "超时" })).toBe("failed");
    expect(asyncTaskToolStatus({ done: true, result: "报告" })).toBe("done");
  });
});
