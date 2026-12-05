import { HttpError, requestResult } from "@shared/src/http";
import type { PageResult } from "@shared/src/result";

export interface SceneModelNode { index: number; name: string; mesh: boolean }
export interface SceneModelAsset {
  id: number;
  name: string;
  sceneType: string;
  originalFilename: string;
  byteLength: number;
  sha256: string;
  nodeCount: number;
  meshCount: number;
  enabled: boolean;
  uploadedBy: number | null;
  createdAt: string;
  updatedAt: string;
  archivedAt: string | null;
  archivedBy: number | null;
}
export interface SceneModelDetail extends Omit<SceneModelAsset, "nodeCount"> { nodes: SceneModelNode[] }
export interface SceneModelUsage { usedBytes: number; limitBytes: number }

const base = "/api/scene-models";

export const sceneTypes = () => requestResult<Array<{ key: string; label: string }>>(
  "/api/system-management/dictionaries/scene_type/enabled",
);

export const listSceneModels = (current = 1) =>
  requestResult<PageResult<SceneModelAsset>>(`${base}?current=${current}&size=20`);
export const getSceneModelUsage = () => requestResult<SceneModelUsage>(`${base}/usage`);

export const getSceneModel = (id: number) => requestResult<SceneModelDetail>(`${base}/${id}`);

export function uploadSceneModel(name: string, sceneType: string, file: File) {
  const body = new FormData();
  body.append("name", name);
  body.append("sceneType", sceneType);
  body.append("file", file);
  return requestResult<SceneModelDetail>(base, { method: "POST", body });
}

export const setSceneModelEnabled = (id: number, enabled: boolean) =>
  requestResult<SceneModelDetail>(`${base}/${id}/enabled`, {
    method: "PUT", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ enabled }),
  });
export const archiveSceneModel = (id: number) =>
  requestResult<SceneModelDetail>(`${base}/${id}/archive`, { method: "POST" });

export async function fetchSceneModelFile(id: number): Promise<Blob> {
  const response = await fetch(`${base}/${id}/file`, { credentials: "same-origin", cache: "no-store" });
  if (!response.ok) {
    let message = `模型加载失败 (${response.status})`;
    try { message = (await response.json() as { message?: string }).message ?? message; } catch { /* non-JSON error */ }
    throw new HttpError(message, response.status);
  }
  return response.blob();
}
