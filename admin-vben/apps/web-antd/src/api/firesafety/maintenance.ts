import { requestResult } from '@shared/src/http';
import type { PageResult } from '@shared/src/result';
import { toQuery } from '@shared/src/result';

import type { SpatialFilterParams } from './inspection';

export interface MaintenanceRecordView {
  cost?: null | number;
  equipmentNo: string;
  id: number;
  itemId: number;
  locationId?: null | number;
  locationName?: null | string;
  maintenanceType: number;
  modelName?: null | string;
  nextDueAt?: null | string;
  operatorId?: null | number;
  operatorName?: null | string;
  performedAt?: null | string;
  vendor?: null | string;
}

export interface MaintenanceSummary {
  recordCount: number;
  totalCost: number;
}

export const MAINTENANCE_TYPE_LABELS: Record<number, string> = {
  1: '充装',
  2: '换件',
  3: '试压',
  4: '其他',
};

export function fetchMaintenanceRecordsPage(
  query: SpatialFilterParams & {
    current: number;
    keyword?: string;
    maintenanceType?: null | number;
    size: number;
  },
): Promise<PageResult<MaintenanceRecordView>> {
  return requestResult<PageResult<MaintenanceRecordView>>(
    `/api/maintenance-records/page?${toQuery({ ...query })}`,
  );
}

export function fetchMaintenanceSummary(
  query: SpatialFilterParams & {
    keyword?: string;
    maintenanceType?: null | number;
  },
): Promise<MaintenanceSummary> {
  return requestResult<MaintenanceSummary>(
    `/api/maintenance-records/summary?${toQuery({ ...query })}`,
  );
}
