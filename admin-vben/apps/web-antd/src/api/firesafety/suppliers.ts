import { requestResult } from '@shared/src/http';
import type { PageResult } from '@shared/src/result';
import { toQuery } from '@shared/src/result';

export interface SupplierRecord {
  address?: null | string;
  contactPerson?: null | string;
  creditRating?: null | string;
  email?: null | string;
  id: number;
  name: string;
  phone?: null | string;
  status?: null | number;
  supplierCode: string;
}

export interface SupplierDraft {
  address?: string;
  contactPerson?: string;
  creditRating?: string;
  email?: string;
  name: string;
  phone?: string;
  status?: number;
  supplierCode: string;
}

export function fetchSuppliersPage(query: {
  creditRating?: string;
  current: number;
  name?: string;
  size: number;
  status?: number;
}): Promise<PageResult<SupplierRecord>> {
  return requestResult<PageResult<SupplierRecord>>(
    `/api/suppliers/page?${toQuery({ ...query })}`,
  );
}

export function createSupplier(draft: SupplierDraft): Promise<SupplierRecord> {
  return requestResult<SupplierRecord>('/api/suppliers/create', {
    body: JSON.stringify(draft),
    headers: { 'Content-Type': 'application/json' },
    method: 'POST',
  });
}

export function updateSupplier(id: number, draft: SupplierDraft): Promise<SupplierRecord> {
  return requestResult<SupplierRecord>(`/api/suppliers/update/${id}`, {
    body: JSON.stringify(draft),
    headers: { 'Content-Type': 'application/json' },
    method: 'PUT',
  });
}

export function deleteSupplier(id: number): Promise<void> {
  return requestResult<void>(`/api/suppliers/delete/${id}`, {
    method: 'DELETE',
  });
}
