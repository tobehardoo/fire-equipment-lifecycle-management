import type { SseHandlers } from "./sse";
import { processSseFrame } from "./sse";

/** 事件分隔符：CRLF 必须作为整体处理，因为它可能跨网络分片。 */
export const SSE_BOUNDARY = /\r\n\r\n|\n\n|\r\r/;

export interface StreamOptions {
  signal?: AbortSignal;
  /** 首次拿到响应体时触发，用于把"思考中"状态点亮。 */
  onStarted?: () => void;
}

/**
 * 消费一条 SSE 响应流。
 *
 * <p>网络分片不保证"一个 read = 一个事件"，所以保留未完成的尾部继续拼接；
 * 流结束时若从未收到终态帧，说明连接被中途掐断——此时必须报错，
 * 否则界面会停在一句半截的回答上，看起来像"模型没说话"。
 */
export async function runSseStream(
  body: ReadableStream<Uint8Array>,
  handlers: SseHandlers,
  options: StreamOptions = {},
): Promise<void> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  let terminal = false;

  try {
    options.onStarted?.();
    while (true) {
      const { done, value } = await reader.read();
      if (options.signal?.aborted) {
        throw options.signal.reason ?? new Error("请求已取消");
      }
      buffer += decoder.decode(value ?? new Uint8Array(), { stream: !done });

      let boundary = SSE_BOUNDARY.exec(buffer);
      while (boundary) {
        const result = processSseFrame(buffer.slice(0, boundary.index), handlers);
        terminal = result.terminal || terminal;
        if (result.error) throw result.error;
        buffer = buffer.slice(boundary.index + boundary[0].length);
        boundary = SSE_BOUNDARY.exec(buffer);
      }

      if (done) {
        // 兼容服务端最后一帧没附空行的响应；但没有任何终态帧仍算断流。
        if (buffer.trim()) {
          const result = processSseFrame(buffer, handlers);
          terminal = result.terminal || terminal;
          if (result.error) throw result.error;
        }
        if (!terminal) {
          throw new Error("连接意外中断，回答可能不完整，请重试。");
        }
        return;
      }
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}
