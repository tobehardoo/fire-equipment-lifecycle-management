import type { BuildingMetrics, MarkerRiskStatus } from "./api";

export type FacilityCount = BuildingMetrics["categories"][number];

export type OverlayMode = "none" | "risk" | "inspection";

export interface RiskSummary {
  normal: number;
  dueSoon: number;
  overdue: number;
  abnormal: number;
  total: number;
}

export interface BuildingOverlayState {
  key: string;
  riskLevel: MarkerRiskStatus;
  risk: RiskSummary;
  hasPendingInspection: boolean;
  pendingCount: number;
  completedCount: number;
  matchesFacility: boolean;
}

export const RISK_META: Record<
  MarkerRiskStatus,
  { label: string; badge: string; hex: number; css: string }
> = {
  normal: { label: "正常", badge: "●", hex: 0x16a34a, css: "var(--display-risk-ok)" },
  dueSoon: { label: "临期", badge: "▲", hex: 0xd97706, css: "var(--display-risk-soon)" },
  overdue: { label: "超期", badge: "■", hex: 0xdc2626, css: "var(--display-risk-over)" },
  abnormal: { label: "异常", badge: "◆", hex: 0x7c3aed, css: "var(--display-risk-abnormal)" },
};

export function highestRiskLevel(risk: Omit<RiskSummary, "total">): MarkerRiskStatus {
  if (risk.abnormal > 0) return "abnormal";
  if (risk.overdue > 0) return "overdue";
  if (risk.dueSoon > 0) return "dueSoon";
  return "normal";
}

export function summarizeBuildingRisk(metrics: BuildingMetrics | undefined): RiskSummary {
  const floors = metrics?.floors ?? [];
  let normal = 0;
  let dueSoon = 0;
  let overdue = 0;
  let abnormal = 0;
  let total = 0;
  for (const floor of floors) {
    normal += floor.normal;
    dueSoon += floor.dueSoon;
    overdue += floor.overdue;
    abnormal += floor.abnormal;
    total += floor.total;
  }
  return { normal, dueSoon, overdue, abnormal, total };
}

export function summarizeBuildingOverlay(
  key: string,
  metrics: BuildingMetrics | undefined,
  facilityFilter: string[],
): BuildingOverlayState {
  const risk = summarizeBuildingRisk(metrics);
  const completedCount = metrics?.inspection.completed ?? 0;
  const pendingCount = metrics?.inspection.pending ?? 0;
  const categoryCodes = new Set((metrics?.categories ?? []).map((item) => item.code));
  const matchesFacility =
    facilityFilter.length === 0 || facilityFilter.some((code) => categoryCodes.has(code));

  return {
    key,
    riskLevel: highestRiskLevel(risk),
    risk,
    hasPendingInspection: pendingCount > 0,
    pendingCount,
    completedCount,
    matchesFacility,
  };
}

export function aggregateCampusRisk(buildings: BuildingMetrics[]): RiskSummary {
  const totals: RiskSummary = { normal: 0, dueSoon: 0, overdue: 0, abnormal: 0, total: 0 };
  for (const building of buildings) {
    const item = summarizeBuildingRisk(building);
    totals.normal += item.normal;
    totals.dueSoon += item.dueSoon;
    totals.overdue += item.overdue;
    totals.abnormal += item.abnormal;
    totals.total += item.total;
  }
  return totals;
}

export function collectFacilityOptions(buildings: BuildingMetrics[]): FacilityCount[] {
  const map = new Map<string, FacilityCount>();
  for (const building of buildings) {
    for (const category of building.categories) {
      const existing = map.get(category.code);
      if (existing) {
        existing.count += category.count;
      } else {
        map.set(category.code, { ...category });
      }
    }
  }
  return Array.from(map.values()).sort((a, b) => b.count - a.count);
}

export function prefersReducedMotion(): boolean {
  return typeof window !== "undefined" &&
    typeof window.matchMedia === "function" &&
    window.matchMedia("(prefers-reduced-motion: reduce)").matches;
}
