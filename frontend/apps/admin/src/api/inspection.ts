import { postJson } from "@shared/src/http";
import { unwrap, type ApiResult } from "@shared/src/result";

export type InspectionResult = 1 | 2;

export async function submitInspection(payload: {
  itemId: number;
  todoId?: number;
  result: InspectionResult;
  anomalyDesc?: string;
}) {
  const response = await postJson<ApiResult<{ id: number }>>("/api/inspections/create", payload);
  return unwrap(response);
}
