import { flushPromises, mount } from "@vue/test-utils";
import { createPinia } from "pinia";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { HttpError } from "@shared/src/http";
import * as api from "./api/chat";
import App from "./App.vue";

vi.mock("./api/chat", () => ({
  getCurrentUser: vi.fn(),
  getSessions: vi.fn(),
  getSessionMessages: vi.fn(),
}));

describe("Agent 登录入口与交付物", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    localStorage.clear();
  });

  it("未登录时从对话页打开后台登录", async () => {
    vi.mocked(api.getCurrentUser).mockRejectedValueOnce(new HttpError("请先登录", 401));
    const wrapper = mount(App, { global: { plugins: [createPinia()] } });
    try {
      await flushPromises();
      expect(wrapper.get("a[href='/admin/login']").text()).toBe("前往登录");
      expect(wrapper.get("textarea").element.disabled).toBe(true);
    } finally {
      wrapper.unmount();
    }
  });

  it("刷新后展示当前会话中图表和沙箱报告的站内入口", async () => {
    const artifactId = "a".repeat(32);
    const reportId = "b".repeat(32);
    localStorage.setItem("fire-safety.current-thread-id", "thread-1");
    vi.mocked(api.getCurrentUser).mockResolvedValueOnce({ user_id: "u-1", username: "巡检员" });
    vi.mocked(api.getSessions).mockResolvedValueOnce([
      { threadId: "thread-1", title: "合规报告", createdAt: "" },
    ]);
    vi.mocked(api.getSessionMessages).mockResolvedValueOnce({
      messages: [{
        id: "message-1",
        role: "assistant",
        content: "报告已生成",
        visualization: { kind: "link", artifact_id: artifactId },
        report: { report_id: reportId, label: "下载合规报告" },
      }],
      interrupt: null,
    });
    const wrapper = mount(App, { global: { plugins: [createPinia()] } });
    try {
      await flushPromises();
      expect(wrapper.get(`a[href="/visualizations/${artifactId}"]`).attributes("rel")).toContain("noopener");
      expect(wrapper.get(`a[href="/visualizations/${artifactId}?download=1"]`).text()).toBe("下载图表");
      expect(wrapper.get(`a[href="/analysis/reports/${reportId}?user_id=u-1"]`).text()).toBe("下载合规报告");
    } finally {
      wrapper.unmount();
    }
  });
});
