import { postJson, requestJson, requestResult } from "@shared/src/http";
import { toQuery, unwrap, type ApiResult, type PageResult } from "@shared/src/result";

export type InspectionResult = 1 | 2;

export interface InspectionRecord {
  id: number;
  itemId: number;
  todoId?: number | null;
  inspectedAt: string;
  result: InspectionResult;
  anomalyDesc?: string | null;
}

export function listInspections(query: { current: number; size: number; todoId?: number }) {
  return requestResult<PageResult<InspectionRecord>>(`/api/inspections/page?${toQuery(query)}`);
}

export function getInspection(id: number) {
  return requestResult<InspectionRecord>(`/api/inspections/get/${id}`);
}

export interface InspectionDraft {
  equipment_no: string | null;
  result: InspectionResult | null;
  anomaly_desc: string | null;
  evidence: string | null;
  message?: string | null;
}

export function extractInspectionDraft(equipmentNo: string, file: File, signal: AbortSignal) {
  const mediaType = file.name.toLowerCase().endsWith(".pdf") ? "application/pdf" : "text/plain";
  const query = new URLSearchParams({ equipment_no: equipmentNo });
  return requestJson<InspectionDraft>(`/analysis/inspection-draft?${query}`, {
    method: "POST",
    headers: { "Content-Type": mediaType },
    body: file,
    signal,
  });
}

export async function encodeInspectionPhoto(file: File | null): Promise<string | undefined> {
  if (file === null) return undefined;
  if (file.size === 0 || file.size > 2 * 1024 * 1024
    || (file.type ? !["image/jpeg", "image/png"].includes(file.type) : !/\.(jpe?g|png)$/i.test(file.name))) {
    throw new Error("请选择不超过 2 MB 的 JPEG 或 PNG 照片");
  }
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const encoded = String(reader.result ?? "");
      const comma = encoded.indexOf(",");
      if (comma < 0) {
        reject(new Error("无法读取照片"));
      } else {
        resolve(encoded.slice(comma + 1));
      }
    };
    reader.onerror = () => reject(new Error("无法读取照片"));
    reader.readAsDataURL(file);
  });
}

export async function submitInspection(payload: {
  itemId: number;
  todoId?: number;
  result: InspectionResult;
  anomalyDesc?: string;
  photoBase64?: string;
  source?: "AGENT_DRAFT";
}) {
  const response = await postJson<ApiResult<{ id: number; remediationId?: number | null }>>(
    "/api/inspections/create",
    payload,
  );
  return unwrap(response);
}
