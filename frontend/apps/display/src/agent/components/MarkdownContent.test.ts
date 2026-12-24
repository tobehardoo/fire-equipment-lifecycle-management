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
});
