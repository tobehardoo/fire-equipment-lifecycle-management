import { describe, expect, it } from "vitest";
import { mount } from "@vue/test-utils";
import InterruptPanel from "./InterruptPanel.vue";

const approvalData = {
  interrupt_type: "hitl_approval",
  action_requests: [
    { id: "1", name: "scrap_equipment", args: { itemId: 7, reason: "超期" } },
    { id: "2", name: "purchase_request_create", args: { modelId: 1, quantity: 2 } },
  ],
};

describe("HITL 审批面板", () => {
  it("把待确认的动作逐条展示出来", () => {
    const wrapper = mount(InterruptPanel, { props: { interruptData: approvalData } });
    expect(wrapper.text()).toContain("需要确认操作");
    expect(wrapper.text()).toContain("scrap_equipment");
    expect(wrapper.text()).toContain("purchase_request_create");
    // 参数以 JSON 形式铺开，避免"同意"一个看不见内容的动作
    expect(wrapper.text()).toContain('"itemId": 7');
  });

  it("同意：每个动作一条 approve 决策，顺序与请求一致", async () => {
    const wrapper = mount(InterruptPanel, { props: { interruptData: approvalData } });
    await wrapper.find(".btn.primary").trigger("click");
    const emitted = wrapper.emitted("resume");
    expect(emitted).toHaveLength(1);
    expect(emitted?.[0][0]).toEqual({
      decisions: [{ type: "approve" }, { type: "approve" }],
    });
  });

  it("拒绝：决策类型全部为 reject", async () => {
    const wrapper = mount(InterruptPanel, { props: { interruptData: approvalData } });
    await wrapper.find(".btn.danger").trigger("click");
    expect(wrapper.emitted("resume")?.[0][0]).toEqual({
      decisions: [{ type: "reject" }, { type: "reject" }],
    });
  });

  it("提交中按钮禁用，重复点击不会再发一次恢复请求", async () => {
    const wrapper = mount(InterruptPanel, {
      props: { interruptData: approvalData, submitting: true },
    });
    await wrapper.find(".btn.primary").trigger("click");
    expect(wrapper.emitted("resume")).toBeUndefined();
  });

  it("没有待确认动作时不发空决策", async () => {
    const wrapper = mount(InterruptPanel, {
      props: { interruptData: { interrupt_type: "hitl_approval", action_requests: [] } },
    });
    await wrapper.find(".btn.primary").trigger("click");
    expect(wrapper.emitted("resume")).toBeUndefined();
  });
});

describe("补充信息面板", () => {
  it("输入后提交，载荷是去空白的补充内容", async () => {
    const wrapper = mount(InterruptPanel, {
      props: { interruptData: { interrupt_type: "information_request", information_needed: "请提供点位" } },
    });
    expect(wrapper.text()).toContain("请提供点位");
    await wrapper.find("textarea").setValue("  1号楼3层走廊  ");
    await wrapper.find(".btn.primary").trigger("click");
    expect(wrapper.emitted("resume")?.[0][0]).toEqual({ information: "1号楼3层走廊" });
  });

  it("空内容时提交按钮不可用", () => {
    const wrapper = mount(InterruptPanel, {
      props: { interruptData: { interrupt_type: "information_request" } },
    });
    expect(wrapper.find(".btn.primary").attributes("disabled")).toBeDefined();
  });

  it("输入法组合期间的回车不提交", async () => {
    const wrapper = mount(InterruptPanel, {
      props: { interruptData: { interrupt_type: "information_request" } },
    });
    const textarea = wrapper.find("textarea");
    await textarea.setValue("拼音中");
    await textarea.trigger("compositionstart");
    await textarea.trigger("keydown", { key: "Enter", isComposing: true });
    expect(wrapper.emitted("resume")).toBeUndefined();
  });

  it("普通回车提交", async () => {
    const wrapper = mount(InterruptPanel, {
      props: { interruptData: { interrupt_type: "information_request" } },
    });
    const textarea = wrapper.find("textarea");
    await textarea.setValue("补充内容");
    await textarea.trigger("keydown", { key: "Enter" });
    expect(wrapper.emitted("resume")?.[0][0]).toEqual({ information: "补充内容" });
  });
});

describe("未知中断类型", () => {
  it("兜底显示为暂停，而不是白屏", () => {
    const wrapper = mount(InterruptPanel, {
      props: { interruptData: { interrupt_type: "unknown", interrupt_value: "等待人工处理" } },
    });
    expect(wrapper.text()).toContain("对话已暂停");
    expect(wrapper.text()).toContain("等待人工处理");
  });
});
