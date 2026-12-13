import { requestResult } from '@shared/src/http';
import { toQuery, type PageResult } from '@shared/src/result';
import type { InspectionRecord } from '@legacy-admin/api/inspection';
import type { RemediationStatus, RemediationSummary } from '@legacy-admin/api/remediation';
import type { TodoView } from '@legacy-admin/api/todo';

export * from '@legacy-admin/api/inspection';
export * from '@legacy-admin/api/remediation';
export * from '@legacy-admin/api/todo';

export interface SpatialFilterParams {
  building?: null | string;
  floor?: null | string;
  regionId?: null | number;
}

export function fetchScopedTodos(
  query: SpatialFilterParams & {
    current: number;
    overdue?: boolean;
    priority?: null | number;
    size: number;
    status?: null | number;
    todoType?: null | string;
  },
): Promise<PageResult<TodoView>> {
  return requestResult<PageResult<TodoView>>(`/api/todos/page?${toQuery({ ...query })}`);
}

export async function fetchScopedTodoCount(
  params: SpatialFilterParams & { todoType?: string },
): Promise<number> {
  const data = await requestResult<{ pending?: number }>(`/api/todos/count?${toQuery({ ...params })}`);
  return data.pending ?? 0;
}

export function fetchScopedInspections(
  query: SpatialFilterParams & {
    current: number;
    itemId?: null | number;
    result?: null | number;
    size: number;
    todoId?: number;
  },
): Promise<PageResult<InspectionRecord>> {
  return requestResult<PageResult<InspectionRecord>>(
    `/api/inspections/page?${toQuery({ ...query })}`,
  );
}

export function fetchScopedRemediations(
  query: SpatialFilterParams & {
    current: number;
    inspectionId?: number;
    itemId?: null | number;
    open?: boolean;
    overdue?: boolean;
    size: number;
    status?: RemediationStatus | `${RemediationStatus},${RemediationStatus}`;
  },
): Promise<PageResult<RemediationSummary>> {
  return requestResult<PageResult<RemediationSummary>>(
    `/api/remediations/page?${toQuery({ ...query })}`,
  );
}

export async function fetchEvidenceObjectUrl(url: string): Promise<string> {
  const res = await fetch(url, { credentials: 'include' });
  if (!res.ok) {
    throw new Error(`无法加载证据图片 (${res.status})`);
  }
  const blob = await res.blob();
  return URL.createObjectURL(blob);
}
