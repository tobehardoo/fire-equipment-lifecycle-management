import { flushPromises, mount } from "@vue/test-utils";
import { expect, it, vi } from "vitest";
import PurchaseOrderReceipt from "../components/PurchaseOrderReceipt.vue";

it("可登记同一采购明细的两个批次，并在历史中看到退回原因", async () => {
  const order = { id: 21, orderNumber: "PO-021", status: 30, supplierId: 1 };
  const numbers = ["FE-2026-0011", "FE-2026-0012"];
  let received = false;
  const result = (data: unknown) => Promise.resolve(Response.json({ code: 200, data }));
  const fetcher = vi.fn((url: string, _options?: RequestInit) => {
    if (url === "/api/purchase-orders/21/lines") return result([
      { id: 7, modelId: 1, quantity: 4, inboundQuantity: received ? 2 : 0 },
    ]);
    if (url === "/api/purchase-orders/21/receive") {
      received = true;
      return result({ orderNumber: "PO-021", status: 30, receiptId: 12, generated: 2, rejected: 1, equipmentNumbers: numbers });
    }
    if (url.startsWith("/api/purchase-orders/21/receipts?")) {
      return result({ total: 1, records: [{
        id: 12, receivedAt: "2026-11-28T14:00:00", receivedBy: 4, orderStatus: 30,
        batches: [{ lineId: 7, producedAt: "2025-10-13", acceptedQuantity: 1,
          rejectedQuantity: 1, rejectionReason: "铭牌损坏", equipmentNumbers: [numbers[0]] }],
      }] });
    }
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);
  const wrapper = mount(PurchaseOrderReceipt, {
    attachTo: document.body,
    props: { order, models: [{ id: 1, name: "手提式干粉灭火器" }], canReceive: true },
  });
  const click = async (label: string) => {
    const button = wrapper.findAll("button").find((node) => node.text().replace(/\s/g, "") === label);
    expect(button, `应显示「${label}」`).toBeDefined();
    await button!.trigger("click");
  };

  try {
    await flushPromises();
    await click("添加生产批次");
    await wrapper.get('input[aria-label="批次 1 入库台数"]').setValue("1");
    await wrapper.get('input[aria-label="批次 1 退回台数"]').setValue("1");
    await wrapper.get('input[aria-label="批次 1 实际生产日期"]').setValue("2025-10-13");
    await wrapper.get('input[aria-label="批次 1 退回原因"]').setValue("铭牌损坏");
    await wrapper.get('input[aria-label="批次 2 入库台数"]').setValue("1");
    await wrapper.get('input[aria-label="批次 2 实际生产日期"]').setValue("2025-11-15");
    await click("确认入库");
    await flushPromises();
    const payload = fetcher.mock.calls.find(([url]) => url.endsWith("/receive"))?.[1]?.body;
    expect(JSON.parse(String(payload))).toEqual({ receiptKey: expect.any(String), batches: [
      { lineId: 7, producedAt: "2025-10-13", acceptedQuantity: 1, rejectedQuantity: 1, rejectionReason: "铭牌损坏" },
      { lineId: 7, producedAt: "2025-11-15", acceptedQuantity: 1, rejectedQuantity: 0 },
    ] });
    expect(wrapper.emitted("received")).toHaveLength(1);
    expect(wrapper.text()).toContain("已入库 2 / 4 台");
    await click("查看收货记录");
    await flushPromises();
    expect(wrapper.text()).toContain("铭牌损坏");
  } finally {
    wrapper.unmount();
    vi.unstubAllGlobals();
  }
});
