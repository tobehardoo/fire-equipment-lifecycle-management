import { requestResult } from '@shared/src/http';

export interface LocationNode {
  area: null | string;
  building: null | string;
  buildingId: null | number;
  categoryRequired?: null | string;
  description?: null | string;
  floor: null | string;
  id: number;
  locationCode: string;
  name: string;
  regionId: null | number;
  responsibleUserId?: null | number;
}

export interface BuildingNode {
  code: string;
  enabled: boolean;
  floors: string[];
  id: number;
  locations: LocationNode[];
  name: string;
  regionId: number;
  sortOrder: number;
}

export interface RegionNode {
  buildings: BuildingNode[];
  code: string;
  enabled: boolean;
  id: number;
  name: string;
  sortOrder: number;
}

export interface RegionDraft {
  code?: string;
  enabled: boolean;
  name: string;
  sortOrder: number;
}

export interface BuildingDraft {
  code?: string;
  enabled: boolean;
  name: string;
  regionId: number;
  sortOrder: number;
}

export interface LocationDraft {
  area?: string;
  building?: string;
  buildingId: number;
  categoryRequired?: string;
  description?: string;
  floor?: string;
  locationCode: string;
  name: string;
  regionId: number;
  responsibleUserId?: null | number;
}

export function fetchSpatialTree(includeDisabled = false): Promise<RegionNode[]> {
  return requestResult<RegionNode[]>(
    `/api/spatial/tree${includeDisabled ? '?includeDisabled=true' : ''}`,
  );
}

export function createRegion(draft: RegionDraft): Promise<number> {
  return requestResult<number>('/api/spatial/regions', {
    body: JSON.stringify(draft),
    headers: { 'Content-Type': 'application/json' },
    method: 'POST',
  });
}

export function updateRegion(id: number, draft: RegionDraft): Promise<void> {
  return requestResult<void>(`/api/spatial/regions/${id}`, {
    body: JSON.stringify(draft),
    headers: { 'Content-Type': 'application/json' },
    method: 'PUT',
  });
}

export function createBuilding(draft: BuildingDraft): Promise<number> {
  return requestResult<number>('/api/spatial/buildings', {
    body: JSON.stringify(draft),
    headers: { 'Content-Type': 'application/json' },
    method: 'POST',
  });
}

export function updateBuilding(id: number, draft: BuildingDraft): Promise<void> {
  return requestResult<void>(`/api/spatial/buildings/${id}`, {
    body: JSON.stringify(draft),
    headers: { 'Content-Type': 'application/json' },
    method: 'PUT',
  });
}

export function createLocation(draft: LocationDraft): Promise<unknown> {
  return requestResult<unknown>('/api/locations/create', {
    body: JSON.stringify(draft),
    headers: { 'Content-Type': 'application/json' },
    method: 'POST',
  });
}

export function updateLocation(id: number, draft: LocationDraft): Promise<unknown> {
  return requestResult<unknown>(`/api/locations/update/${id}`, {
    body: JSON.stringify(draft),
    headers: { 'Content-Type': 'application/json' },
    method: 'PUT',
  });
}
