import { requestResult } from "@shared/src/http";
import { toQuery, type PageResult } from "@shared/src/result";

export interface ImportedRow {
  row: number;
  equipmentNo: string;
  modelCode: string;
  locationCode: string;
  producedAt: string;
  errors: string[];
}

export interface ImportPreview {
  rows: ImportedRow[];
  valid: number;
  invalid: number;
}

export interface ScopeUser {
  id: number;
  username: string;
  realName: string | null;
  role: string;
  restricted: boolean;
  buildings: string[];
}

export interface ScopeDirectory {
  buildings: string[];
  users: ScopeUser[];
  businessIdentityRequired: boolean;
}

export interface AuditEntry {
  id: number;
  actorName: string | null;
  userId: number | null;
  approverName: string | null;
  approvedBy: number | null;
  createdAt: string | null;
  approvedAt: string | null;
  action: string;
  equipmentNo: string | null;
  result: string | null;
  threadId: string | null;
  toolCallId: string | null;
}

export interface MobileAsset {
  id: number;
  equipmentNo: string;
  modelName: string;
  locationId: number | null;
  locationName: string | null;
  status: number;
  inspectionHold: boolean;
}

export interface CheckAnswer { label: string; passed: boolean }

export interface MobileLookup {
  asset: MobileAsset;
  checklist: string[];
  recent: { id: number; inspectedAt: string; result: 1 | 2; answers: CheckAnswer[]; hasPhoto: boolean }[];
}

const importPath = "/api/equipment-import";
const adminPath = "/api/business-administration";
const fieldPath = "/api/mobile-inspection";

function upload<T>(path: string, file: File) {
  const body = new FormData();
  body.append("file", file);
  return requestResult<T>(path, { method: "POST", body });
}

function jsonMutation<T>(path: string, method: "PUT" | "POST", data: unknown) {
  return requestResult<T>(path, {
    method,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(data),
  });
}

export const importTemplateUrl = `${importPath}/template`;
export const previewEquipmentImport = (file: File) => upload<ImportPreview>(`${importPath}/preview`, file);
export const commitEquipmentImport = (file: File) => upload<{ imported: number }>(`${importPath}/commit`, file);
export const fetchScopeDirectory = () => requestResult<ScopeDirectory>(`${adminPath}/scopes`);
export const saveScope = (id: number, restricted: boolean, buildings: string[]) =>
  jsonMutation<void>(`${adminPath}/scopes/${id}`, "PUT", { restricted, buildings });

export function fetchAudit(query: { current: number; size: number; userId?: number; action?: string;
  equipmentNo?: string; result?: string }) {
  return requestResult<PageResult<AuditEntry>>(`${adminPath}/audit?${toQuery(query)}`);
}

export const lookupMobileAsset = (number: string) =>
  requestResult<MobileLookup>(`${fieldPath}/lookup?${toQuery({ equipmentNo: number })}`);
export const decodeEquipmentLabel = (file: File) => upload<MobileLookup>(`${fieldPath}/decode`, file);
export const equipmentLabelUrl = (number: string) => `${fieldPath}/label?${toQuery({ equipmentNo: number })}`;
export const mobilePhotoUrl = (itemId: number, inspectionId: number) => `${fieldPath}/photos/${itemId}/${inspectionId}`;
export const fetchChecklist = (modelId: number) => requestResult<string[]>(`${fieldPath}/checklists/${modelId}`);
export const saveChecklist = (modelId: number, labels: string[]) =>
  jsonMutation<void>(`${fieldPath}/checklists/${modelId}`, "PUT", { labels });

export function submitMobileInspection(payload: { itemId: number; answers: CheckAnswer[]; submissionKey: string;
  anomalyDescription: string; photoBase64?: string }) {
  return jsonMutation<{ id: number; remediationId?: number }>(`${fieldPath}/submit`, "POST", payload);
}
