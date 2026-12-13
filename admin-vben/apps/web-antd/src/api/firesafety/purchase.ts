import { requestResult } from '@shared/src/http';
import type { PageResult } from '@shared/src/result';
import { toQuery } from '@shared/src/result';
import type {
  CreateRequestPayload,
  PurchaseOrder,
  PurchaseRequestView,
} from '@legacy-admin/api/purchase';

export * from '@legacy-admin/api/purchase';

export interface Supplier {
  id: number;
  name: string;
  supplierCode?: string;
}

export interface ScopedPurchaseQuery {
  building?: null | string;
  current: number;
  floor?: null | string;
  keyword?: string;
  regionId?: null | number;
  requestId?: number;
  size: number;
  status?: null | number;
}

export function fetchScopedRequests(
  query: ScopedPurchaseQuery,
): Promise<PageResult<PurchaseRequestView>> {
  return requestResult<PageResult<PurchaseRequestView>>(
    `/api/purchase-requests/page?${toQuery({ ...query })}`,
  );
}

export function fetchScopedOrders(
  query: Omit<ScopedPurchaseQuery, 'keyword'>,
): Promise<PageResult<PurchaseOrder>> {
  return requestResult<PageResult<PurchaseOrder>>(
    `/api/purchase-orders/page?${toQuery({ ...query })}`,
  );
}

export function fetchSuppliers(): Promise<PageResult<Supplier>> {
  return requestResult<PageResult<Supplier>>('/api/suppliers/page?current=1&size=100');
}

export function updatePurchaseRequest(
  id: number,
  payload: CreateRequestPayload,
): Promise<PurchaseRequestView> {
  return requestResult<PurchaseRequestView>(`/api/purchase-requests/${id}`, {
    body: JSON.stringify(payload),
    headers: { 'Content-Type': 'application/json' },
    method: 'PUT',
  });
}

export function withdrawPurchaseRequest(id: number): Promise<PurchaseRequestView> {
  return requestResult<PurchaseRequestView>(`/api/purchase-requests/${id}/withdraw`, {
    method: 'POST',
  });
}

export function deletePurchaseRequest(id: number): Promise<void> {
  return requestResult<void>(`/api/purchase-requests/${id}`, {
    method: 'DELETE',
  });
}

export function updateOrderSupplier(orderId: number, supplierId: number): Promise<PurchaseOrder> {
  return requestResult<PurchaseOrder>(
    `/api/purchase-orders/${orderId}/supplier?supplierId=${encodeURIComponent(supplierId)}`,
    { method: 'PUT' },
  );
}

export function cancelPurchaseOrder(orderId: number): Promise<PurchaseOrder> {
  return requestResult<PurchaseOrder>(`/api/purchase-orders/${orderId}/cancel`, {
    method: 'POST',
  });
}
