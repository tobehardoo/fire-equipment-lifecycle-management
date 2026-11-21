import { postJson, requestJson } from "@shared/src/http";
import { unwrap, type ApiResult } from "@shared/src/result";

export type InspectionResult = 1 | 2;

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

export async function submitInspection(payload: {
  itemId: number;
  todoId?: number;
  result: InspectionResult;
  anomalyDesc?: string;
  source?: "AGENT_DRAFT";
}) {
  const response = await postJson<ApiResult<{ id: number }>>("/api/inspections/create", payload);
  return unwrap(response);
}
