import { requestResult } from "@shared/src/http";
import { toQuery, type PageResult } from "@shared/src/result";

export type RemediationStatus = "REPORTED" | "ASSIGNED" | "REVIEW" | "RESOLVED" | "REFERRED_SCRAP";
export type RemediationDisposition = "ONSITE" | "MAINTENANCE" | "SCRAP";

export const REMEDIATION_STATUS_LABELS: Record<RemediationStatus, string> = {
  REPORTED: "待分派",
  ASSIGNED: "待整改",
  REVIEW: "待复验",
  RESOLVED: "已闭合",
  REFERRED_SCRAP: "已转报批报废",
};

export const DISPOSITION_LABELS: Record<RemediationDisposition, string> = {
  ONSITE: "现场整改",
  MAINTENANCE: "送维保",
  SCRAP: "报批报废",
};

export const REMEDIATION_EVENT_LABELS: Record<string, string> = {
  REMEDIATION_REPORTED: "发现巡检异常",
  REMEDIATION_ASSIGNED: "指派整改",
  REMEDIATION_RECTIFIED: "提交整改",
  REMEDIATION_REVIEWED: "复验整改",
  REMEDIATION_REFERRED: "转入报废流程",
};

export interface RemediationSummary {
  id: number;
  itemId: number;
  equipmentNo: string;
  inspectionId: number;
  locationId: number | null;
  locationName: string | null;
  anomalyDescription: string;
  reporterName: string | null;
  status: RemediationStatus;
  disposition: RemediationDisposition | null;
  assigneeId: number | null;
  assigneeName: string | null;
  dueDate: string;
  openedAt: string;
  closedAt: string | null;
}

export interface RemediationEvent {
  id: number;
  eventType: string;
  operatorId: number | null;
  operatorName: string | null;
  occurredAt: string;
  detail: string | null;
  evidenceId: number | null;
}

export interface RemediationDetail {
  remediation: RemediationSummary;
  events: RemediationEvent[];
}

export interface RemediationAssignee {
  id: number;
  name: string;
}

const root = "/api/remediations";

export function listRemediations(query: {
  current: number;
  size: number;
  open?: boolean;
  overdue?: boolean;
  itemId?: number | null;
  inspectionId?: number;
  status?: RemediationStatus | `${RemediationStatus},${RemediationStatus}`;
}): Promise<PageResult<RemediationSummary>> {
  return requestResult(`${root}/page?${toQuery(query)}`);
}

export function getRemediation(id: number): Promise<RemediationDetail> {
  return requestResult(`${root}/${id}`);
}

export function getRemediationAssignees(id: number): Promise<RemediationAssignee[]> {
  return requestResult(`${root}/${id}/assignees`);
}

export function remediationEvidenceUrl(id: number, evidenceId: number): string {
  return `${root}/${id}/evidence/${evidenceId}`;
}

export function submitRemediationAction(
  id: number,
  action: "assign" | "work" | "review" | "refer-scrap",
  payload: unknown,
): Promise<RemediationSummary> {
  return requestResult(`${root}/${id}/${action}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
}
