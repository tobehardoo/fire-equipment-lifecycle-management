import { requestResult } from "@shared/src/http";
import { toQuery, type PageResult } from "@shared/src/result";
import { facilityRequest, type FacilityCoverage } from "./facilities";

export type FacilityCaseKind = "FAULT" | "PLANNED";
export type FacilityCaseSource = "MANUAL" | "SIMULATION" | "SCHEDULED";
export type FacilityCaseStatus = "REPORTED" | "OPEN" | "ACTIVE" | "CLOSED" | "CANCELLED";
export type FacilityApproval = "UNSUBMITTED" | "PENDING" | "APPROVED" | "REJECTED" | "CANCELLED";
export type FacilityImpactStatus = "ACTIVE" | "REINSPECTION_PASSED" | "REINSPECTION_FAILED" | "RESTORED";
export type FacilityCaseAction = "VERIFY" | "PLAN" | "APPROVE" | "EXECUTE" | "CANCEL" | "WORK" | "RESTORE" | "CLOSE";
export type FacilityCaseStage = "INTAKE" | "PLAN" | "WORK" | "RESTORE";
export type FacilityCaseEntry = "faults" | "replay" | "planned";

export interface FacilityCaseSummary {
  id: number;
  kind: FacilityCaseKind;
  source: FacilityCaseSource;
  status: FacilityCaseStatus;
  facilityId: number;
  facilityCode: string;
  facilityName: string;
  building: string;
  summary: string;
  occurredAt?: string | null;
  reportedAt: string;
  reportedBy: number;
  reporterName?: string | null;
  verifiedAt?: string | null;
  actualStartedAt?: string | null;
  closedAt?: string | null;
  latestVersion: number;
  approvalStatus: FacilityApproval;
  assigneeId?: number | null;
  assigneeName?: string | null;
  dueAt?: string | null;
  openImpactCount: number;
}

export interface FacilityImpact extends FacilityCoverage {
  id: number;
  status: FacilityImpactStatus;
  activatedAt: string;
  testedBy?: number | null;
  testedAt?: string | null;
  restoredBy?: number | null;
  restoredAt?: string | null;
}

export interface FacilityPlanVersion {
  version: number;
  status: FacilityApproval;
  impacts: FacilityCoverage[];
  windowStart?: string | null;
  windowEnd?: string | null;
  assigneeId?: number | null;
  assigneeName?: string | null;
  measures?: string | null;
  dueAt?: string | null;
  submittedAt?: string | null;
  submittedBy?: number | null;
  approvedAt?: string | null;
  approvedBy?: number | null;
  decisionNote?: string | null;
  executedAt?: string | null;
}

export interface FacilityTimelineEvent {
  id: number;
  type: string;
  actorId?: number | null;
  actorName?: string | null;
  occurredAt: string;
  note?: string | null;
  detail?: { impactIds?: number[] } | null;
}

export interface FacilityAttachment {
  id: number;
  name: string;
  mediaType: string;
  size: number;
  digest: string;
  eventId?: number | null;
}

export interface FacilityCaseDetails {
  summary: FacilityCaseSummary;
  candidates: FacilityCoverage[];
  impacts: FacilityImpact[];
  versions: FacilityPlanVersion[];
  events: FacilityTimelineEvent[];
  attachments: FacilityAttachment[];
  evidence: { closedAt: string; closedBy: number; closedByName?: string | null } | null;
  allowedActions: FacilityCaseAction[];
}

export interface FacilityAreaBoardSource {
  caseId: number;
  summary: string;
  kind: FacilityCaseKind;
  source?: FacilityCaseSource;
  approvalStatus: FacilityApproval;
  assigneeId?: number | null;
  assigneeName?: string | null;
  dueAt?: string | null;
  impactId: number;
  circuitId: number;
  circuitCode: string;
  circuitName: string;
  status: FacilityImpactStatus;
  activatedAt: string;
  restoredAt?: string | null;
}

export interface FacilityBoardArea {
  areaId: number;
  areaCode: string;
  areaName: string;
  building: string;
  floor?: string | null;
  status: "AFFECTED" | "NO_ACTIVE_IMPACT";
  openCount: number;
  sources: FacilityAreaBoardSource[];
}

export interface FacilityAssignee { id: number; name: string }

const root = "/api/facility-cases";

export function listFacilityCases(query: { current: number; size: number; building?: string; kind?: FacilityCaseKind; stage?: FacilityCaseStage }) {
  return requestResult<PageResult<FacilityCaseSummary>>(`${root}?${toQuery(query)}`);
}

export function getFacilityBoard(building?: string) {
  return requestResult<FacilityBoardArea[]>(building ? `${root}/board?${toQuery({ building })}` : `${root}/board`);
}

export function getFacilityCase(id: number) {
  return requestResult<FacilityCaseDetails>(`${root}/${id}`);
}

export function getFacilityAssignees(facilityId: number) {
  return requestResult<FacilityAssignee[]>(`${root}/assignees?${toQuery({ facilityId })}`);
}

export function createFacilityCase(entry: FacilityCaseEntry, payload: unknown) {
  return facilityRequest<FacilityCaseDetails>(`${root}/${entry}`, "POST", payload);
}

export function submitFacilityCaseAction(id: number, action: FacilityCaseAction, payload: unknown) {
  return facilityRequest<FacilityCaseDetails>(`${root}/${id}/${action.toLowerCase()}`, "POST", payload);
}

export function facilityAttachmentUrl(id: number, attachmentId: number) {
  return `${root}/${id}/attachments/${attachmentId}`;
}

export function facilityEvidenceUrl(id: number) {
  return `${root}/${id}/evidence/export`;
}

export const facilityCaseKindLabels: Record<FacilityCaseKind, string> = { FAULT: "突发故障", PLANNED: "计划停用" };
export const facilityEntryLabels: Record<FacilityCaseEntry, string> = { faults: "上报故障", replay: "重放模拟事件", planned: "发起计划停用" };
export const facilityCaseSourceLabels: Record<FacilityCaseSource, string> = { MANUAL: "现场上报", SIMULATION: "模拟事件", SCHEDULED: "计划停用" };
export const facilityCaseStatusLabels: Record<FacilityCaseStatus, string> = { REPORTED: "待核实", OPEN: "处理中", ACTIVE: "影响处置中", CLOSED: "已结案", CANCELLED: "已取消" };
export const facilityApprovalLabels: Record<FacilityApproval, string> = { UNSUBMITTED: "待提交", PENDING: "待审批", APPROVED: "已批准", REJECTED: "已驳回", CANCELLED: "已取消" };
export const facilityImpactLabels: Record<FacilityImpactStatus, string> = { ACTIVE: "受影响", REINSPECTION_PASSED: "复验通过 · 待确认", REINSPECTION_FAILED: "复验未通过", RESTORED: "已恢复" };

export function facilityTime(value?: string | null) {
  return value ? value.replace("T", " ").slice(0, 16) : "—";
}
