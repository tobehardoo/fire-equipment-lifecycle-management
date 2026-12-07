import { requestResult } from "@shared/src/http";

export interface SceneBinding {
  building: string;
  nodeIndex: number | null;
  x: number;
  y: number;
  z: number;
  rotationY: number;
  scale: number;
}

export interface FloorMarker {
  locationId: number;
  x: number;
  y: number;
  z: number;
}

export interface FloorBinding {
  building: string;
  floor: string;
  assetId: number | null;
  label: string;
  markers: FloorMarker[];
}

export interface LocationOption {
  id: number;
  locationCode: string;
  name: string;
  building: string;
  floor: string;
  area: string;
}

export interface SceneDraft {
  revision: number;
  assetId: number | null;
  bindings: SceneBinding[];
  floorBindings?: FloorBinding[];
  updatedBy: number | null;
  updatedAt: string;
}

export interface ScenePublication {
  id: number;
  assetId: number;
  sceneType: string;
  bindings: SceneBinding[];
  floorBindings?: FloorBinding[];
  publishedBy: number;
  publishedAt: string;
}

const base = "/api/scene-composition";
export const getSceneBuildings = () => requestResult<string[]>(`${base}/buildings`);
export const getSceneLocations = () => requestResult<LocationOption[]>(`${base}/locations`);
export const getSceneDraft = () => requestResult<SceneDraft>(`${base}/draft`);
export const getActiveScene = () => requestResult<ScenePublication | null>(`${base}/active`);
export const saveSceneDraft = (
  revision: number,
  assetId: number | null,
  bindings: SceneBinding[],
  floorBindings: FloorBinding[] = [],
) =>
  requestResult<SceneDraft>(`${base}/draft`, {
    method: "PUT", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ revision, assetId, bindings, floorBindings }),
  });
export const publishScene = (revision: number) =>
  requestResult<ScenePublication>(`${base}/publish`, {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ revision }),
  });
