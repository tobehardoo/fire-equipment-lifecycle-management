import { describe, expect, it, vi } from "vitest";
import { useTable } from "./useTable";
import type { PageResult } from "@shared/src/result";

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

describe("useTable 并发竞态", () => {
  it("先发后到的旧响应不覆盖新结果", async () => {
    const first = deferred<PageResult<string>>();
    const second = deferred<PageResult<string>>();
    const fetcher = vi
      .fn()
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise);

    const table = useTable<string, { keyword: string }>(fetcher, { keyword: "" }, 10);
    const oldLoad = table.load();
    const newLoad = table.load();

    second.resolve({ current: 1, size: 10, total: 1, pages: 1, records: ["新的"] });
    await newLoad;
    first.resolve({ current: 1, size: 10, total: 1, pages: 1, records: ["旧的"] });
    await oldLoad;

    expect(table.rows.value).toEqual(["新的"]);
    expect(fetcher).toHaveBeenCalledTimes(2);
  });

  it("旧请求失败不会清空新请求已写入的数据", async () => {
    const first = deferred<PageResult<string>>();
    const second = deferred<PageResult<string>>();
    const fetcher = vi
      .fn()
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise);

    const table = useTable<string, { keyword: string }>(fetcher, { keyword: "" }, 10);
    const oldLoad = table.load();
    const newLoad = table.load();

    second.resolve({ current: 1, size: 10, total: 1, pages: 1, records: ["新数据"] });
    await newLoad;
    first.reject(new Error("旧请求失败"));
    await oldLoad;

    expect(table.rows.value).toEqual(["新数据"]);
    expect(table.error.value).toBe("");
  });

  it("最后一次请求的加载态才决定 loading", async () => {
    const first = deferred<PageResult<string>>();
    const second = deferred<PageResult<string>>();
    const fetcher = vi
      .fn()
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise);

    const table = useTable<string, { keyword: string }>(fetcher, { keyword: "" }, 10);
    const oldLoad = table.load();
    const newLoad = table.load();

    first.resolve({ current: 1, size: 10, total: 0, pages: 0, records: [] });
    await oldLoad;
    expect(table.loading.value).toBe(true); // 新的还在飞

    second.resolve({ current: 1, size: 10, total: 0, pages: 0, records: [] });
    await newLoad;
    expect(table.loading.value).toBe(false);
  });
});
