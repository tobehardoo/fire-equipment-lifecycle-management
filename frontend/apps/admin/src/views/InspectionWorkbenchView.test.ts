import { flushPromises, mount } from "@vue/test-utils";
import { expect, it, vi } from "vitest";
import * as inspections from "../api/inspection";
import * as remediations from "../api/remediation";
import InspectionWorkbenchView from "./InspectionWorkbenchView.vue";

vi.mock("../hooks/useRole", () => ({ useRole: () => ({ can: () => true }) }));
vi.mock("../api/inspection", () => ({ listInspections: vi.fn(), getInspection: vi.fn() }));
vi.mock("../api/todo", () => ({ fetchTodos: vi.fn().mockResolvedValue({ total: 0, records: [] }) }));
vi.mock("../api/remediation", async (original) => ({
  ...(await original<typeof remediations>()), listRemediations: vi.fn(), getRemediation: vi.fn(),
}));

function page<T>(records: T[]) { return { records, current: 1, pages: 1, total: records.length, size: 10 }; }

it("loads only remediation records linked to the selected inspection", async () => {
  const record = { id: 14, itemId: 7, todoId: 5, inspectedAt: "2026-12-05 12:00:00", result: 2 as const };
  const issue: remediations.RemediationSummary = {
    id: 19, inspectionId: 14, itemId: 7, equipmentNo: "FE-7", locationId: 8, locationName: "2号楼",
    anomalyDescription: "需复验", reporterName: null, status: "REVIEW", disposition: null, assigneeId: null,
    assigneeName: null, dueDate: "2026-12-06", openedAt: "2026-12-05", closedAt: null,
  };
  vi.mocked(inspections.listInspections).mockResolvedValue(page([record]));
  vi.mocked(remediations.listRemediations)
    .mockImplementation(async ({ inspectionId, status }) => page(inspectionId === 14 || status === "REVIEW" ? [issue] : []));
  vi.mocked(remediations.getRemediation).mockResolvedValue({ remediation: issue,
    events: [{ id: 25, eventType: "REMEDIATION_REVIEWED", operatorName: "安全员", operatorId: 10, occurredAt: "2026-12-05", detail: null, evidenceId: null }] });
  const view = mount(InspectionWorkbenchView, { global: { stubs: { TodoView: true, RouterLink: true } } });
  try {
    await flushPromises();
    await view.findAll("nav button")[1]!.trigger("click");
    await flushPromises();
    await view.get('[aria-label="巡检阶段队列"] li button').trigger("click");
    await flushPromises();
    expect(remediations.listRemediations).toHaveBeenCalledWith({ current: 1, size: 1, inspectionId: 14 });
    const detail = view.get('[aria-label="单笔巡检全流程"]').text();
    expect(detail).toContain("待办 #5");
    expect(detail).toContain("#19 · 待复验");
    expect(detail).toContain("安全员");
    await view.findAll("nav button")[3]!.trigger("click");
    await flushPromises();
    expect(remediations.listRemediations).toHaveBeenCalledWith({ current: 1, size: 10, status: "REVIEW" });
  } finally { view.unmount(); }
});
