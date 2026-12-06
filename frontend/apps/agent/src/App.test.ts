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
  renameSession: vi.fn(),
  deleteSession: vi.fn(),
  getReportText: vi.fn(),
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
        visualization: { kind: "link", artifact_id: artifactId, png_available: true },
        report: { report_id: reportId, label: "下载合规报告" },
      }],
      interrupt: null,
    });
    const wrapper = mount(App, { global: { plugins: [createPinia()] } });
    try {
      await flushPromises();
      expect(wrapper.get(`a[href="/visualizations/${artifactId}"]`).attributes("rel")).toContain("noopener");
      expect(wrapper.get(`a[href="/visualizations/${artifactId}?download=1"]`).text()).toBe("下载 HTML");
      expect(wrapper.get(`a[href="/visualizations/${artifactId}/png"]`).text()).toBe("导出 PNG");
      expect(wrapper.get(`a[href="/analysis/reports/${reportId}?user_id=u-1"]`).text()).toBe("下载 .md");
      await wrapper.findAll("button").find((button) => button.text() === "预览图表")!.trigger("click");
      expect(wrapper.get(`iframe[src="/visualizations/${artifactId}"]`).attributes("sandbox")).toBe("allow-scripts");
      vi.mocked(api.getReportText).mockResolvedValueOnce("# 合规结论\n\n风险已核对。");
      await wrapper.findAll("button").find((button) => button.text() === "预览报告")!.trigger("click");
      await flushPromises();
      expect(wrapper.get("section[aria-label='报告预览'] h1").text()).toBe("合规结论");
    } finally {
      wrapper.unmount();
    }
  });

  it("刷新后将后台结论和图表还原到同一张任务卡", async () => {
    const taskId = "3f2b8c1e-9a4d-4c6f-8b2a-1d5e7f9a0b3c";
    const artifactId = "a".repeat(32);
    const wrapper = mountThread("inspector", [
      { id: "start", role: "delegation", tool_name: "start_async_task", tool_status: "done", async_task_id: taskId },
      { id: `async-task-result:${taskId}`, role: "assistant", async_task_id: taskId, content: "机房最多，共 **3 台**。",
        visualization: { kind: "link", artifact_id: artifactId, png_available: true } },
    ]);

    try {
      await flushPromises();
      const cards = wrapper.findAll("article.message");
      expect(cards).toHaveLength(1);
      expect(cards[0].get("strong:first-child").text()).toBe("后台分析");
      expect(cards[0].text()).toContain("机房最多，共 3 台");
      expect(cards[0].get(`a[href="/visualizations/${artifactId}/png"]`).text()).toBe("导出 PNG");
    } finally {
      wrapper.unmount();
    }
  });

  it("刷新后后台任务失败仍在原任务卡上显示", async () => {
    const taskId = "3f2b8c1e-9a4d-4c6f-8b2a-1d5e7f9a0b3c";
    const wrapper = mountThread("inspector", [
      { id: "start", role: "delegation", tool_name: "start_async_task", tool_status: "error", async_task_id: taskId },
      { id: `async-task-result:${taskId}`, role: "assistant", async_task_id: taskId, content: "后台任务已取消。" },
    ]);
    try {
      await flushPromises();
      const cards = wrapper.findAll("article.message");
      expect(cards).toHaveLength(1);
      expect(cards[0].get(".tool-status").text()).toBe("失败");
      expect(cards[0].text()).toContain("后台任务已取消。");
    } finally {
      wrapper.unmount();
    }
  });

  it("以安全 Markdown 渲染助手回复里的表格、标题与裸网址", async () => {
    const wrapper = mountThread("safety_officer", [{
      id: "answer", role: "assistant",
      content: ["## 巡检", "", "| 编号 | 结论 |", "| --- | --- |", "| FE-1 | **正常** |", "",
        "https://example.org/rule", "", '<img src="x" onerror="alert(1)">', "[错误](javascript:alert(1))"].join("\n"),
    }]);
    try {
      await flushPromises();
      expect(wrapper.get(".message h2").text()).toBe("巡检");
      expect(wrapper.get(".message table tbody td strong").text()).toBe("正常");
      expect(wrapper.get(".message a[href='https://example.org/rule']").attributes("rel")).toContain("noopener");
      expect(wrapper.find(".message img").exists()).toBe(false);
      expect(wrapper.find(".message a[href^='javascript:']").exists()).toBe(false);
    } finally {
      wrapper.unmount();
    }
  });

  it("默认隐藏工具明细，管理员可切换查看", async () => {
    const wrapper = mountThread("admin", [{
      id: "lookup", role: "tool", tool_name: "risk_report", tool_status: "done",
      args: '{"limit":3}', text: "风险查询结果",
    }]);
    try {
      await flushPromises();
      expect(wrapper.text()).not.toContain('"limit":3');
      await wrapper.get("button[aria-label='切换详细模式']").trigger("click");
      expect(wrapper.text()).toContain('"limit":3');
      expect(wrapper.text()).toContain("风险查询结果");
    } finally {
      wrapper.unmount();
    }
  });

  it("旧角色字段为管理员但当前无平台任职时不能切换详细模式", async () => {
    const wrapper = mountThread("admin", [{ id: "lookup", role: "tool", tool_name: "risk_report",
      tool_status: "done", args: '{"limit":3}', text: "工具明细" }], false);
    try {
      await flushPromises();
      expect(wrapper.find("button[aria-label='切换详细模式']").exists()).toBe(false);
      expect(wrapper.text()).not.toContain('"limit":3');
    } finally { wrapper.unmount(); }
  });

  it("普通账号看不到详细模式，也不展示意外收到的工具明细", async () => {
    const wrapper = mountThread("inspector", [{
      id: "lookup", role: "tool", tool_name: "risk_report", tool_status: "calling",
      args: '{"limit":3}', text: "工具明细",
    }]);
    try {
      await flushPromises();
      expect(wrapper.find("button[aria-label='切换详细模式']").exists()).toBe(false);
      expect(wrapper.text()).not.toContain('"limit":3');
      expect(wrapper.text()).not.toContain("工具明细");
      expect(wrapper.text()).toContain("正在查询台账");
    } finally {
      wrapper.unmount();
    }
  });

  it("重命名后刷新侧栏标题，确认删除后移出会话", async () => {
    const wrapper = mountThread("admin", []);
    vi.mocked(api.renameSession).mockResolvedValueOnce({ threadId: "thread-1", title: "十一月报告", createdAt: "" });
    vi.mocked(api.deleteSession).mockResolvedValueOnce(undefined);
    try {
      await flushPromises();
      await wrapper.get("button[aria-label='会话操作']").trigger("click");
      await wrapper.findAll("button").find((button) => button.text() === "重命名")!.trigger("click");
      await wrapper.get("input#session-title").setValue("  十一月报告  ");
      await wrapper.get(".session-dialog form").trigger("submit");
      await flushPromises();
      expect(vi.mocked(api.renameSession)).toHaveBeenCalledWith("thread-1", "十一月报告", expect.any(AbortSignal));
      expect(wrapper.get(".session").text()).toContain("十一月报告");
      await wrapper.get("button[aria-label='会话操作']").trigger("click");
      await wrapper.findAll("button").find((button) => button.text() === "删除")!.trigger("click");
      expect(api.deleteSession).not.toHaveBeenCalled();
      await wrapper.get(".session-dialog form").trigger("submit");
      await flushPromises();
      expect(vi.mocked(api.deleteSession)).toHaveBeenCalledWith("thread-1", expect.any(AbortSignal));
      expect(wrapper.find(".session").exists()).toBe(false);
      expect(localStorage.getItem("fire-safety.current-thread-id")).toBeNull();
    } finally {
      wrapper.unmount();
    }
  });

  function mountThread(role: string, messages: Array<Record<string, unknown>>, platformAdmin = role === "admin") {
    localStorage.setItem("fire-safety.current-thread-id", "thread-1");
    vi.mocked(api.getCurrentUser).mockResolvedValueOnce({ user_id: "u-1", username: "巡检员", role, platform_admin: platformAdmin } as Awaited<ReturnType<typeof api.getCurrentUser>>);
    vi.mocked(api.getSessions).mockResolvedValueOnce([{ threadId: "thread-1", title: "合规报告", createdAt: "" }]);
    vi.mocked(api.getSessionMessages).mockResolvedValueOnce({ messages, interrupt: null });
    return mount(App, { global: { plugins: [createPinia()] } });
  }
});
