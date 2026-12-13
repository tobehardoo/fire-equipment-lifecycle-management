import { requestResult } from '@shared/src/http';
import { toQuery } from '@shared/src/result';
import type { RiskReport } from '@legacy-admin/api/compliance';
import type { CoverageReport, TrendReport } from '@legacy-admin/api/complianceOperations';

export * from '@legacy-admin/api/compliance';
export * from '@legacy-admin/api/complianceOperations';

export function fetchScopedRiskReport(
  params: {
    current: number;
    dueWindow?: null | number;
    locationId?: null | number;
    modelId?: null | number;
    regionId?: null | number;
    riskLevel?: null | string;
    size: number;
  },
  signal?: AbortSignal,
): Promise<RiskReport> {
  return requestResult<RiskReport>(`/api/compliance/risk-report?${toQuery(params)}`, { signal });
}

export function fetchScopedCoverage(
  params: {
    building?: null | string;
    floor?: null | string;
    locationId?: null | number;
    regionId?: null | number;
  },
  signal?: AbortSignal,
): Promise<CoverageReport> {
  return requestResult<CoverageReport>(`/api/compliance/coverage?${toQuery(params)}`, { signal });
}

export function fetchScopedTrends(
  params: {
    days: number;
    locationId?: null | number;
    regionId?: null | number;
  },
  signal?: AbortSignal,
): Promise<TrendReport> {
  return requestResult<TrendReport>(`/api/compliance/trends?${toQuery(params)}`, { signal });
}
