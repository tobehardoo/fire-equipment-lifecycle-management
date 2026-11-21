import { requestResult } from "@shared/src/http";
import { toQuery, type PageResult } from "@shared/src/result";
import type { RiskLevel } from "@shared/src/risk";
import type { EquipmentItemView } from "./equipment";

export type DueWindow = 7 | 15 | 30;

export type RiskReportItem = Pick<
  EquipmentItemView,
  "id" | "equipmentNo" | "modelName" | "locationId" | "locationName" | "riskLevel" | "daysToDue" | "status"
>;

export interface LocationRisk {
  locationId: number | null;
  locationName: string;
  total: number;
  attentionCount: number;
}

export interface RiskReport {
  asOf: string;
  total: number;
  riskCounts: Record<RiskLevel, number>;
  dueWindows: Record<DueWindow, number>;
  locations: LocationRisk[];
  items: PageResult<RiskReportItem>;
}

export interface RiskReportQuery {
  modelId: number | null;
  locationId: number | null;
  riskLevel: RiskLevel | null;
  dueWindow: DueWindow | null;
  current: number;
  size: number;
}

export function fetchRiskReport(query: RiskReportQuery, signal: AbortSignal): Promise<RiskReport> {
  return requestResult<RiskReport>(`/api/compliance/risk-report?${toQuery({ ...query })}`, { signal });
}
