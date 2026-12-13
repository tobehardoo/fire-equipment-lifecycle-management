import { requestResult } from '@shared/src/http';
import type { PageResult } from '@shared/src/result';
import { toQuery } from '@shared/src/result';
import type { RiskLevel } from '@shared/src/risk';
import type { EquipmentItemView } from '@legacy-admin/api/equipment';

export * from '@legacy-admin/api/equipment';

export interface ScopedLedgerQuery {
  current: number;
  size: number;
  keyword?: string;
  modelId?: number | null;
  locationId?: number | null;
  status?: number | null;
  riskLevel?: RiskLevel | null;
  dueWindow?: number | null;
  includeUnassigned?: boolean | null;
  regionId?: number | null;
  building?: string | null;
  floor?: string | null;
}

export function fetchScopedLedger(query: ScopedLedgerQuery): Promise<PageResult<EquipmentItemView>> {
  const params = toQuery({
    current: query.current,
    size: query.size,
    keyword: query.keyword,
    modelId: query.modelId,
    locationId: query.locationId,
    status: query.status,
    riskLevel: query.riskLevel,
    dueWindow: query.dueWindow,
    includeUnassigned: query.includeUnassigned,
    regionId: query.regionId,
    building: query.building,
    floor: query.floor,
  });
  return requestResult<PageResult<EquipmentItemView>>(`/api/equipment-items/page?${params}`);
}
