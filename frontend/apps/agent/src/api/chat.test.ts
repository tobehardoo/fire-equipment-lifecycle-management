import { describe, expect, it, vi } from "vitest";
import { normalizeSession, normalizeSessionList } from "./chat";

describe("会话列表边界映射", () => {
  it("把后端 snake_case 包装对象转成前端数组", () => {
    const result = normalizeSessionList({
      sessions: [
        {
          thread_id: "t-1",
          title: "查询超期器材",
          created_at: "2026-11-19T10:00:00",
        },
      ],
    });
    expect(result).toEqual([
      { threadId: "t-1", title: "查询超期器材", createdAt: "2026-11-19T10:00:00" },
    ]);
  });

  it("空列表与缺字段都不抛错", () => {
    expect(normalizeSessionList({})).toEqual([]);
    expect(normalizeSessionList({ sessions: [] })).toEqual([]);
  });

  it("单条会话缺 title 时给可读兜底，不让侧栏出现空按钮", () => {
    const session = normalizeSession({ thread_id: "t-2", title: "", created_at: "" });
    expect(session).toEqual({ threadId: "t-2", title: "新对话", createdAt: "" });
  });
});
