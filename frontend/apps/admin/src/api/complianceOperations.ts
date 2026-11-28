import { requestResult } from "@shared/src/http";
import { toQuery } from "@shared/src/result";

export interface CoverageCategory {
  code: string;
  label: string;
}

export interface CoverageRequirement {
  category: string;
  requiredCount: number;
}

export interface CoverageLine extends CoverageRequirement {
  availableCount: number;
  gapCount: number;
}

export interface LocationCoverage {
  locationId: number;
  locationCode: string;
  locationName: string;
  building?: string | null;
  floor?: string | null;
  area?: string | null;
  responsibleName?: string | null;
  legacyCategories?: string | null;
  requiredCount: number;
  availableCount: number;
  gapCount: number;
  gapDays: number;
  requirements: CoverageLine[];
}

export interface CoverageReport {
  asOf: string;
  categories: CoverageCategory[];
  locations: LocationCoverage[];
}

export interface TrendDay {
  date: string;
  capturedLocations: number;
  inspectionsDue: number;
  inspectionsOnTime: number;
  overdueRemediations: number;
  gapCount: number;
}

export interface TrendReport {
  from: string;
  through: string;
  days: TrendDay[];
}

export function fetchCoverage(locationId?: number, signal?: AbortSignal): Promise<CoverageReport> {
  const query = toQuery({ locationId });
  return requestResult<CoverageReport>(`/api/compliance/coverage${query ? `?${query}` : ""}`, { signal });
}

export function saveCoverage(locationId: number, requirements: CoverageRequirement[]): Promise<void> {
  return requestResult<void>(`/api/compliance/coverage/${locationId}`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(requirements),
  });
}

export function fetchTrends(days: number, locationId: number | null, signal?: AbortSignal): Promise<TrendReport> {
  return requestResult<TrendReport>(`/api/compliance/trends?${toQuery({ days, locationId })}`, { signal });
}
