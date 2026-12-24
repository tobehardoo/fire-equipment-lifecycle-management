import { mount } from "@vue/test-utils";
import { describe, expect, it } from "vitest";
import MarkdownContent from "./MarkdownContent.vue";

describe("MarkdownContent inline echarts", () => {
  it("renders valid echarts fence via InlineChart while keeping markdown", () => {
    const content = [
      "## 统计概览",
      "",
      "```echarts",
      JSON.stringify({
        type: "bar",
        title: "超期分布",
        xAxis: ["1号楼", "2号楼"],
        series: [{ name: "超期", data: [5, 2] }],
      }),
      "```",
      "",
      "表格说明完毕。",
    ].join("\n");

    const wrapper = mount(MarkdownContent, {
      props: { content },
      global: { stubs: { InlineChart: { props: ["spec"], template: "<div class='chart-stub'>{{ spec.title }}</div>" } } },
    });
    expect(wrapper.find(".chart-stub").text()).toBe("超期分布");
    expect(wrapper.text()).toContain("统计概览");
    expect(wrapper.text()).toContain("表格说明完毕。");
  });

  it("falls back safely to code block when echarts json is invalid", () => {
    const wrapper = mount(MarkdownContent, {
      props: { content: "```echarts\n{not-json\n```" },
      global: { stubs: { InlineChart: { template: "<div class='chart-stub' />" } } },
    });
    expect(wrapper.find(".chart-stub").exists()).toBe(false);
    expect(wrapper.find("pre code").text()).toContain("{not-json");
  });

  it("falls back to code block when pie items or bar series have invalid shapes", () => {
    const badPie = "```echarts\n" + JSON.stringify({ type: "pie", items: [{ name: "超期", value: "bad" }] }) + "\n```";
    const pieWrapper = mount(MarkdownContent, {
      props: { content: badPie },
      global: { stubs: { InlineChart: { template: "<div class='chart-stub' />" } } },
    });
    expect(pieWrapper.find(".chart-stub").exists()).toBe(false);

    const badBar = "```echarts\n" + JSON.stringify({ type: "bar", xAxis: [1, 2], series: [{ name: "a", data: ["x"] }] }) + "\n```";
    const barWrapper = mount(MarkdownContent, {
      props: { content: badBar },
      global: { stubs: { InlineChart: { template: "<div class='chart-stub' />" } } },
    });
    expect(barWrapper.find(".chart-stub").exists()).toBe(false);
  });
});
