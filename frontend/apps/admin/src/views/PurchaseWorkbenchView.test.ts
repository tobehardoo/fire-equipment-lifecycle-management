import { flushPromises, mount } from "@vue/test-utils";
import { beforeEach, expect, it, vi } from "vitest";
import type { Permission } from "@shared/src/role";
import * as purchase from "../api/purchase";
import PurchaseWorkbenchView from "./PurchaseWorkbenchView.vue";

const access = vi.hoisted(() => ({ permissions: new Set<string>(), locations: new Set<number>() }));
vi.mock("../hooks/useRole", () => ({ useRole: () => ({
  can: (key: Permission) => access.permissions.has(key),
  canAt: (key: Permission, location: number | null) =>
    access.permissions.has(key) && location != null && access.locations.has(location),
}) }));
vi.mock("../api/purchase", async (original) => ({
  ...(await original<typeof purchase>()), fetchRequests: vi.fn(), fetchOrders: vi.fn(),
  approveRequest: vi.fn(), rejectRequest: vi.fn(), convertRequest: vi.fn(), fetchSuppliers: vi.fn(),
}));
vi.mock("../api/equipment", () => ({ fetchModelOptions: vi.fn().mockResolvedValue([]) }));

function page<T>(records: T[]) { return { records, current: 1, pages: 1, total: records.length, size: 10 }; }
const request = { id: 7, requestNo: "PR-7", modelId: 2, quantity: 3, status: 10, reason: 1, targetLocationId: 11 };
const order = { id: 8, orderNumber: "PO-8", requestId: 7, status: 30, targetLocationId: 11 };
function open() { return mount(PurchaseWorkbenchView, { global: { stubs: { RouterLink: true, PurchaseOrderReceipt: true } } }); }

beforeEach(() => {
  vi.clearAllMocks();
  access.permissions = new Set(["request.view", "request.approve", "order.view", "order.receive"]);
  access.locations = new Set([11]);
  vi.mocked(purchase.fetchRequests).mockResolvedValue(page([request]));
  vi.mocked(purchase.fetchOrders).mockImplementation(async (query) => page(query.status === 30 ? [order] : []));
});

it("selects the approval queue and refreshes the exact request after approval", async () => {
  const view = open(); try {
    await flushPromises();
    await view.findAll("nav button")[1]!.trigger("click");
    await flushPromises();
    expect(purchase.fetchRequests).toHaveBeenCalledWith({ current: 1, size: 10, status: 10 });
    await view.get('[aria-label="阶段队列"] li button').trigger("click");
    await flushPromises();
    expect(purchase.fetchOrders).toHaveBeenCalledWith({ current: 1, size: 1, status: null, requestId: 7 });
    expect(view.text()).toContain("尚未生成");
    await view.findAll("button").find((button) => button.text() === "批准")!.trigger("click");
    vi.mocked(purchase.fetchRequests).mockResolvedValue(page([{ ...request, status: 20 }]));
    await view.get("form").trigger("submit");
    await flushPromises();
    expect(purchase.approveRequest).toHaveBeenCalledWith(7);
    expect(purchase.fetchRequests).toHaveBeenCalledWith({ current: 1, size: 1, requestId: 7 });
    expect(view.text()).toContain("已批准");
  } finally { view.unmount(); }
});

it("separates missing read permission and denies cross-location actions", async () => {
  access.permissions.delete("order.view");
  access.locations = new Set([22]);
  const view = open(); try {
    await flushPromises();
    expect(view.findAll("nav button")[3]!.attributes("disabled")).toBeDefined();
    await view.get('[aria-label="阶段队列"] li button').trigger("click");
    await flushPromises();
    expect(purchase.fetchOrders).not.toHaveBeenCalled();
    expect(view.findAll("button").some((button) => button.text() === "批准")).toBe(false);
  } finally { view.unmount(); }
});
