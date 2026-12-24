export interface SceneBuilding {
  key: string;
  label: string;
  x: number;
  z: number;
  width: number;
  depth: number;
  height: number;
  region?: string;
}

export interface SceneFloorMarker {
  locationId: number;
  label: string;
  area: string;
  x: number;
  y: number;
  z: number;
}

export interface SceneFloor {
  building: string;
  floor: string;
  label: string;
  modelUrl: string | null;
  markers: SceneFloorMarker[];
}

export interface DisplayScene {
  source: "sample" | "published";
  version: string;
  buildings: SceneBuilding[];
  model: unknown | null;
  floors?: SceneFloor[];
}

export interface InspectionProgress { completed: number; pending: number }
export type MarkerRiskStatus = "normal" | "dueSoon" | "overdue" | "abnormal";
export interface MarkerStatus {
  locationId: number;
  status: MarkerRiskStatus;
  total: number;
  normal: number;
  dueSoon: number;
  overdue: number;
  abnormal: number;
  facilityCategories?: string[];
}
export interface FloorMetrics {
  floor: string;
  total: number;
  normal: number;
  dueSoon: number;
  overdue: number;
  abnormal: number;
  markers: MarkerStatus[];
}
export interface BuildingMetrics {
  key: string;
  facilitySystems: number;
  categories: { code: string; label: string; count: number }[];
  inspection: InspectionProgress;
  floors?: FloorMetrics[];
}
export interface DisplayMetrics {
  updatedAt: string;
  campus: {
    buildingCount: number;
    facilitySystems: number;
    unresolvedAreas: number;
    inspection: InspectionProgress;
  };
  buildings: BuildingMetrics[];
}

export interface CoverageLocation {
  locationId: number;
  locationCode: string;
  locationName: string;
  building: string;
  floor: string;
  area: string;
  requiredCount: number;
  availableCount: number;
  gapCount: number;
}
export interface LocationCoverageReport {
  asOf: string;
  locations: CoverageLocation[];
}

export interface ComplianceTrendDay {
  date: string;
  capturedLocations: number;
  inspectionsDue: number;
  inspectionsOnTime: number;
  overdueRemediations: number;
  gapCount: number;
}
export interface ComplianceTrendReport {
  from: string;
  through: string;
  days: ComplianceTrendDay[];
}

export interface ComplianceRiskReport {
  asOf: string;
  total: number;
  riskCounts: Record<string, number>;
}

export interface FacilityBoardSource {
  caseId: number;
  summary: string;
  kind: string;
  circuitName: string;
  status: string;
}
export interface FacilityBoardArea {
  areaId: number;
  areaName: string;
  building: string;
  floor: string;
  status: string;
  openCount: number;
  sources: FacilityBoardSource[];
}

export interface MaintenanceSummary {
  recordCount: number;
  totalCost: number;
}

async function getPublic<T>(path: string, signal?: AbortSignal): Promise<T> {
  const response = await fetch(`/api/public-display/${path}`, { cache: "no-store", signal });
  if (!response.ok) throw new Error(`服务返回 ${response.status}`);
  const envelope = (await response.json()) as { code: number; message?: string; data?: T };
  if (envelope.code !== 200 || !envelope.data) throw new Error(envelope.message || "公开数据不可用");
  return envelope.data;
}

/** 登录后按 RBAC 权限拉取细粒度数据；未登录或无权限时静默返回 null。 */
async function getAuthApi<T>(url: string, signal?: AbortSignal): Promise<T | null> {
  try {
    const response = await fetch(url, { cache: "no-store", credentials: "include", signal });
    if (response.status === 401 || response.status === 403 || !response.ok) return null;
    const envelope = (await response.json()) as { code?: number; data?: T };
    if (envelope.code !== 200 || envelope.data === undefined) return null;
    return envelope.data;
  } catch {
    return null;
  }
}

export const getScene = (signal?: AbortSignal) => getPublic<DisplayScene>("scene", signal);
export const getMetrics = (signal?: AbortSignal) => getPublic<DisplayMetrics>("metrics", signal);

export const getComplianceRiskReport = (signal?: AbortSignal) =>
  getAuthApi<ComplianceRiskReport>("/api/compliance/risk-report?size=1", signal);
export const getComplianceCoverage = (signal?: AbortSignal) =>
  getAuthApi<LocationCoverageReport>("/api/compliance/coverage", signal);
export const getComplianceTrends = (days = 30, signal?: AbortSignal) =>
  getAuthApi<ComplianceTrendReport>(`/api/compliance/trends?days=${days}`, signal);
export const getFacilityBoard = (signal?: AbortSignal) =>
  getAuthApi<FacilityBoardArea[]>("/api/facility-cases/board", signal);
export const getMaintenanceSummary = (signal?: AbortSignal) =>
  getAuthApi<MaintenanceSummary>("/api/maintenance-records/summary", signal);

export async function loginWithPassword(account: string, password: string): Promise<void> {
  const response = await fetch("/auth/login", {
    method: "POST",
    credentials: "include",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ account: account.trim(), password }),
  });
  if (!response.ok) {
    const body = (await response.json().catch(() => ({}))) as { detail?: string; message?: string };
    throw new Error(body.detail || body.message || "账号或密码错误");
  }
}

export async function logoutSession(): Promise<void> {
  await fetch("/auth/logout", { method: "POST", credentials: "include" }).catch(() => {});
}
