import { grantTestPermissions } from "../test/access";
import { flushPromises, mount } from "@vue/test-utils";
import { createPinia, setActivePinia } from "pinia";
import { afterEach, expect, it, vi } from "vitest";
import { useAuthStore } from "../stores/auth";
import FacilityCaseDetail from "../components/FacilityCaseDetail.vue";
import type { FacilityCaseDetails } from "../api/facilityOperations";
import FacilityOperationsView from "./FacilityOperationsView.vue";

afterEach(() => vi.unstubAllGlobals());

const system = { id: 10, locationId: 1, building: "教学楼", code: "FAS-A", name: "教学楼火灾自动报警系统" };
const summary = {
  id: 42, kind: "FAULT", source: "MANUAL" as const, status: "OPEN", facilityId: 10,
  facilityCode: "FAS-A", facilityName: system.name, building: "教学楼", summary: "两条回路异常",
  occurredAt: "2026-11-29T09:00:00", reportedAt: "2026-11-29T09:03:00", reportedBy: 3,
  reporterName: "巡检员", verifiedAt: "2026-11-29T09:10:00", actualStartedAt: "2026-11-29T09:00:00",
  closedAt: null, latestVersion: 1, approvalStatus: "PENDING", assigneeId: 3, assigneeName: "巡检员",
  dueAt: "2026-11-29T15:00:00", openImpactCount: 1,
};
const candidate = {
  circuitId: 10, circuitCode: "R1", circuitName: "回路 1", areaId: 20, areaCode: "EA", areaName: "东区",
  floor: "二楼", coverageVersion: 3,
};

it("待批修订保留已执行方案的责任与措施，分区履历标出复验附件的适用范围", () => {
  const pinia = createPinia();
  const detail: FacilityCaseDetails = {
    summary: { ...summary, kind: "PLANNED", status: "ACTIVE", latestVersion: 2, approvalStatus: "PENDING" },
    candidates: [], allowedActions: [],
    versions: [
      { version: 2, status: "PENDING", impacts: [candidate], assigneeName: "拟任人员", measures: "拟定措施" },
      { version: 1, status: "APPROVED", impacts: [candidate], assigneeName: "当前人员", measures: "当前措施",
        executedAt: "2026-11-29T09:00:00" },
    ],
    impacts: [{ ...candidate, id: 49, status: "RESTORED", activatedAt: summary.occurredAt }],
    events: [{ id: 8, type: "REINSPECTION_PASSED", occurredAt: summary.occurredAt, detail: { impactIds: [49] } }],
    attachments: [{ id: 9, eventId: 8, name: "复验.png", mediaType: "image/png", size: 42, digest: "digest" }],
    evidence: null,
  };
  const view = mount(FacilityCaseDetail, { props: { detail }, global: { plugins: [pinia] } });
  expect(view.get(".facility-case-facts").text()).toContain("当前人员");
  expect(view.get(".facility-case-facts").text()).toContain("当前措施");
  expect(view.get(".facility-case-facts").text()).not.toContain("拟任人员");
  const event = view.get(".facility-timeline li").text();
  expect(event).toContain("R1");
  expect(event).toContain("东区");
  expect(event).toContain("复验.png");
  view.unmount();
});

it("仍有影响来源时，区域看板保留受影响状态并能下钻查看独立的停用审批", async () => {
  const fetcher = vi.fn(async (url: string) => {
    const path = url.split("?")[0];
    if (path === "/api/facilities") return ok({ systems: [system], locations: [{ id: 1, name: "一楼", code: "A", building: "教学楼" }] });
    if (path === "/api/facility-cases") return ok({ current: 1, size: 20, total: 1, records: [summary] });
    if (path === "/api/facility-cases/board") return ok([{
      areaId: 20, areaName: "东区", areaCode: "EA", building: "教学楼", floor: "二楼", status: "AFFECTED", openCount: 1,
      sources: [{ ...summary, caseId: 42, impactId: 50, circuitId: 11, circuitCode: "R2", circuitName: "回路 2", status: "ACTIVE", activatedAt: summary.occurredAt, restoredAt: null }],
    }]);
    if (path === "/api/facility-cases/42") return ok({
      summary, candidates: [candidate], versions: [], events: [], evidence: null, attachments: [], allowedActions: [],
      impacts: [
        { ...candidate, id: 49, status: "RESTORED", activatedAt: summary.occurredAt, testedBy: 3, testedAt: summary.verifiedAt, restoredBy: 4, restoredAt: summary.verifiedAt },
        { ...candidate, id: 50, circuitId: 11, circuitCode: "R2", circuitName: "回路 2", status: "ACTIVE", activatedAt: summary.occurredAt, testedBy: null, testedAt: null, restoredBy: null, restoredAt: null },
      ],
    });
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);
  const view = mountAuthorized();
  try {
    await flushPromises();
    expect(view.get('[aria-label="区域现场状态"]').text()).toContain("受影响");
    await view.get('button[aria-label="查看东区影响来源"]').trigger("click");
    expect(view.get('[aria-label="东区的影响来源"]').text()).toContain("R2");
    await view.get('button[aria-label="打开事件 42"]').trigger("click");
    await flushPromises();
    const workspace = view.get('[aria-label="设施事件详情"]');
    expect(workspace.text()).toContain("待审批");
    expect(workspace.text()).toContain("R1");
    expect(workspace.text()).toContain("已恢复");
    expect(workspace.text()).toContain("R2");
    expect(workspace.text()).not.toContain("确认恢复");
  } finally {
    view.unmount();
  }
});

it("核实以明确选择和覆盖版本提交，并在方案批准前刷新现场影响", async () => {
  let verified = false;
  const pendingSummary = { ...summary, status: "REPORTED", approvalStatus: "UNSUBMITTED", verifiedAt: null,
    actualStartedAt: null, openImpactCount: 0, latestVersion: 0 };
  const verifiedSummary = { ...summary, status: "ACTIVE", approvalStatus: "UNSUBMITTED", latestVersion: 0 };
  const verifiedImpact = { ...candidate, id: 49, status: "ACTIVE", activatedAt: summary.occurredAt };
  const details = () => ({
    summary: verified ? verifiedSummary : pendingSummary, candidates: [candidate],
    impacts: verified ? [verifiedImpact] : [], versions: [], events: [], evidence: null, attachments: [],
    allowedActions: verified ? ["PLAN"] : ["VERIFY"],
  });
  const fetcher = vi.fn(async (url: string, config?: RequestInit) => {
    const path = url.split("?")[0];
    if (path === "/api/facilities") return ok({ systems: [system], locations: [{ id: 1, name: "一楼", code: "A", building: "教学楼" }] });
    if (path === "/api/facility-cases") return ok({ current: 1, size: 20, total: 1, records: [details().summary] });
    if (path === "/api/facility-cases/board") return ok([{
      areaId: 20, areaName: "东区", areaCode: "EA", building: "教学楼", floor: "二楼",
      status: verified ? "AFFECTED" : "NO_ACTIVE_IMPACT", openCount: verified ? 1 : 0, sources: [],
    }]);
    if (path === "/api/facility-cases/42") return ok(details());
    if (path === "/api/facility-cases/42/verify") {
      expect(config?.method).toBe("POST");
      expect(JSON.parse(config?.body as string)).toEqual({ impacts: [{ circuitId: 10, areaId: 20, coverageVersion: 3 }], note: "东区确认受影响" });
      verified = true;
      return ok(details());
    }
    throw new Error(`意外请求 ${url}`);
  });
  vi.stubGlobal("fetch", fetcher);
  const view = mountAuthorized();
  try {
    await flushPromises();
    await view.get('button[aria-label="打开事件 42"]').trigger("click");
    await flushPromises();
    const verifyButton = view.findAll("button").find((button) => button.text() === "核实影响范围");
    expect(verifyButton).toBeDefined();
    await verifyButton!.trigger("click");
    const form = view.get('form[aria-label="核实影响范围"]');
    await form.get('input[name="scope-pair"]').setValue(true);
    await form.get("textarea").setValue("东区确认受影响");
    await form.trigger("submit");
    await flushPromises();
    expect(verified).toBe(true);
    expect(view.get('[aria-label="区域现场状态"]').text()).toContain("受影响");
    expect(view.get('[aria-label="设施事件详情"]').text()).toContain("待提交");
  } finally {
    view.unmount();
  }
});

function mountAuthorized() {
  const pinia = createPinia();
  setActivePinia(pinia);
  useAuthStore().user = { userId: "u", username: "safety", role: "safety_officer", businessUserId: 4 };
  grantTestPermissions(["facility.report", "facility.plan", "facility.replay", "facility.verify", "facility.work", "facility.restore"]);
  return mount(FacilityOperationsView, { global: { plugins: [pinia] } });
}

function ok(data: unknown) {
  return Response.json({ code: 200, data });
}
