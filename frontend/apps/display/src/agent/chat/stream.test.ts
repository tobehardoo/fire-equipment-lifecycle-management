import { describe, expect, it, vi } from "vitest";
import { runSseStream } from "./stream";

function streamOf(chunks: string[]): ReadableStream<Uint8Array> {
  const encoder = new TextEncoder();
  let index = 0;
  return new ReadableStream<Uint8Array>({
    pull(controller) {
      if (index < chunks.length) {
        controller.enqueue(encoder.encode(chunks[index]));
        index += 1;
      } else {
        controller.close();
      }
    },
  });
}

const handlers = () => ({
  tokens: [] as string[],
  done: vi.fn(),
  interrupt: vi.fn(),
  onToken: (event: { content?: string }) => {
    /* 由每个用例覆盖 */
  },
});

describe("流循环与分片", () => {
  it("一个事件被网络切成两半分发仍然只触发一次", async () => {
    const onToken = vi.fn();
    // 把 "data: {...}\n\n" 从 JSON 中间切断
    const payload = JSON.stringify({ type: "token", content: "你好" });
    const cut = 12;
    const full = `data: ${payload}\n\ndata: ${JSON.stringify({ type: "done" })}\n\n`;
    await runSseStream(
      streamOf([full.slice(0, cut), full.slice(cut)]),
      { onToken },
    );
    expect(onToken).toHaveBeenCalledOnce();
    expect(onToken.mock.calls[0][0]).toMatchObject({ content: "你好" });
  });

  it("CRLF 换行同样识别为事件分隔", async () => {
    const onToken = vi.fn();
    await runSseStream(
      streamOf([
        `data: ${JSON.stringify({ type: "token", content: "a" })}\r\n\r\n`,
        `data: ${JSON.stringify({ type: "done" })}\r\n\r\n`,
      ]),
      { onToken },
    );
    expect(onToken).toHaveBeenCalledOnce();
  });

  it("最后一帧没有空行收尾也能收下（服务端少发一个换行不致命）", async () => {
    const onDone = vi.fn();
    await runSseStream(
      streamOf([`data: ${JSON.stringify({ type: "token", content: "尾" })}\n\ndata: ${JSON.stringify({ type: "done" })}`]),
      { onDone },
    );
    expect(onDone).toHaveBeenCalledOnce();
  });

  it("打断在半途：没有终态帧就结束，必须报错而不是静默完成", async () => {
    await expect(
      runSseStream(
        streamOf([`data: ${JSON.stringify({ type: "token", content: "半句" })}\n\n`]),
        {},
      ),
    ).rejects.toThrow("连接意外中断");
  });

  it("interrupt 视为终态：之后流结束不再报错", async () => {
    const onInterrupt = vi.fn();
    await runSseStream(
      streamOf([`data: ${JSON.stringify({ type: "interrupt", interrupt_type: "hitl_approval" })}\n\n`]),
      { onInterrupt },
    );
    expect(onInterrupt).toHaveBeenCalledOnce();
  });

  it("error 事件把错误抛给调用方", async () => {
    await expect(
      runSseStream(
        streamOf([`data: ${JSON.stringify({ type: "error", message: "工具失败" })}\n\n`]),
        {},
      ),
    ).rejects.toThrow("工具失败");
  });

  it("abort 之后的读取立即失败", async () => {
    const controller = new AbortController();
    controller.abort(new Error("用户取消"));
    await expect(
      runSseStream(
        streamOf([`data: ${JSON.stringify({ type: "token", content: "x" })}\n\n`]),
        {},
        { signal: controller.signal },
      ),
    ).rejects.toThrow("用户取消");
  });

  it("onStarted 只在拿到响应体时触发一次", async () => {
    const onStarted = vi.fn();
    await runSseStream(streamOf([`data: ${JSON.stringify({ type: "done" })}\n\n`]), {}, { onStarted });
    expect(onStarted).toHaveBeenCalledOnce();
  });
});
