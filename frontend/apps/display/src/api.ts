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
  model: PublishedModel | null;
  floors?: SceneFloor[];
}

export interface SceneBinding {
  building: string;
  nodeIndex: number | null;
  x: number; y: number; z: number;
  rotationY: number; scale: number;
}
export interface PublishedModel {
  sceneType: "campus" | "building";
  bindings: SceneBinding[];
  modelUrl: string;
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

async function get<T>(path: string, signal?: AbortSignal): Promise<T> {
  const response = await fetch(`/api/public-display/${path}`, { cache: "no-store", signal });
  if (!response.ok) throw new Error(`服务返回 ${response.status}`);
  const envelope = await response.json() as { code: number; message?: string; data?: T };
  if (envelope.code !== 200 || !envelope.data) throw new Error(envelope.message || "公开数据不可用");
  return envelope.data;
}

export const getScene = (signal?: AbortSignal) => get<DisplayScene>("scene", signal);
export const getMetrics = (signal?: AbortSignal) => get<DisplayMetrics>("metrics", signal);
