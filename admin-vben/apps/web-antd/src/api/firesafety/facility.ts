import { requestResult } from '@shared/src/http';
import { toQuery, type PageResult } from '@shared/src/result';
import type { FacilityCatalog } from '@legacy-admin/api/facilities';
import type {
  FacilityBoardArea,
  FacilityCaseKind,
  FacilityCaseStage,
  FacilityCaseSummary,
} from '@legacy-admin/api/facilityOperations';

export * from '@legacy-admin/api/facilities';
export * from '@legacy-admin/api/facilityOperations';

export interface FacilitySpatialQuery {
  building?: string;
  floor?: string;
  regionId?: null | number;
}

export function fetchScopedFacilityCatalog(
  params: FacilitySpatialQuery,
): Promise<FacilityCatalog> {
  return requestResult<FacilityCatalog>(`/api/facilities?${toQuery({ ...params })}`);
}

export function fetchScopedFacilityCases(
  query: FacilitySpatialQuery & {
    current: number;
    kind?: FacilityCaseKind;
    size: number;
    stage?: FacilityCaseStage;
  },
): Promise<PageResult<FacilityCaseSummary>> {
  return requestResult<PageResult<FacilityCaseSummary>>(
    `/api/facility-cases?${toQuery({ ...query })}`,
  );
}

export function fetchFacilityStageCounts(
  query: FacilitySpatialQuery & { kind?: FacilityCaseKind },
): Promise<Record<FacilityCaseStage, number>> {
  return requestResult<Record<FacilityCaseStage, number>>(
    `/api/facility-cases/stage-counts?${toQuery({ ...query })}`,
  );
}

export function fetchScopedFacilityBoard(
  query: FacilitySpatialQuery & { areaId?: number },
): Promise<FacilityBoardArea[]> {
  return requestResult<FacilityBoardArea[]>(
    `/api/facility-cases/board?${toQuery({ ...query })}`,
  );
}

export async function downloadProtectedFile(url: string, fallbackName: string): Promise<void> {
  const res = await fetch(url, { credentials: 'include' });
  if (!res.ok) {
    throw new Error(`下载失败 (${res.status})`);
  }
  const blob = await res.blob();
  const objectUrl = URL.createObjectURL(blob);
  try {
    const link = document.createElement('a');
    link.href = objectUrl;
    link.download = fallbackName;
    document.body.append(link);
    link.click();
    link.remove();
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}
