import { postJson, requestResult } from "@shared/src/http";
import type { ApiResult, PageResult } from "@shared/src/result";
import { toQuery, unwrap } from "@shared/src/result";

/** 与 Java 侧 PurchaseRequestView 对应。 */
export interface PurchaseRequestView {
  id: number;
  requestNo: string;
  modelId: number;
  modelName?: string | null;
  quantity: number;
  reason: number;
  targetLocationId?: number | null;
  locationName?: string | null;
  status: number;
  applicantId?: number | null;
  applicantName?: string | null;
  approverId?: number | null;
  approvedAt?: string | null;
  rejectReason?: string | null;
  source?: string | null;
  remark?: string | null;
  createTime?: string | null;
}

/** 状态与原因的中文标签；值域来自 PurchaseRequestStatusEnum 与 schema.sql 注释。 */
export const REQUEST_STATUS_LABELS: Record<number, string> = {
  10: "待审批",
  20: "已批准",
  30: "已驳回",
  40: "已转单",
};

export const REQUEST_REASON_LABELS: Record<number, string> = {
  1: "补库",
  2: "新增点位",
  3: "报废替换",
};

export interface PurchaseOrder {
  id: number;
  orderNumber: string;
  requestId?: number | null;
  targetLocationId?: number | null;
  supplierId?: number | null;
  totalAmount?: number | null;
  status?: number | null;
  orderTime?: string | null;
  expectedDeliveryDate?: string | null;
}

export const ORDER_STATUS_LABELS: Record<number, string> = {
  30: "采购中",
  40: "已入库",
};

export interface OrderLine {
  id: number;
  modelId: number;
  quantity: number;
  inboundQuantity?: number | null;
  unitPrice?: number | null;
}

export interface OrderReceipt {
  orderNumber: string;
  status: number;
  generated: number;
  equipmentNumbers: string[];
  rejected: number;
  receiptId: number;
}

export interface ReceiptBatch {
  lineId: number;
  producedAt?: string;
  acceptedQuantity: number;
  rejectedQuantity: number;
  rejectionReason?: string;
}

export interface OrderReceiptRecord {
  id: number;
  receivedAt: string;
  receivedBy: number | null;
  orderStatus: number;
  batches: (ReceiptBatch & { equipmentNumbers: string[] })[];
}

export function fetchOrders(query: {
  current: number;
  size: number;
  status: number | null;
  requestId?: number;
}): Promise<PageResult<PurchaseOrder>> {
  return requestResult<PageResult<PurchaseOrder>>(`/api/purchase-orders/page?${toQuery(query)}`);
}

export function fetchOrderLines(id: number): Promise<OrderLine[]> {
  return requestResult<OrderLine[]>(`/api/purchase-orders/${id}/lines`);
}

export function fetchOrderReceipts(id: number, current: number): Promise<PageResult<OrderReceiptRecord>> {
  return requestResult<PageResult<OrderReceiptRecord>>(`/api/purchase-orders/${id}/receipts?${toQuery({ current, size: 10 })}`);
}

export async function receiveOrder(id: number, receiptKey: string, batches: ReceiptBatch[]) {
  const result = await postJson<ApiResult<OrderReceipt>>(`/api/purchase-orders/${id}/receive`, { receiptKey, batches });
  return unwrap(result);
}

export interface RequestQuery {
  current: number;
  size: number;
  status?: number | null;
  modelId?: number | null;
  requestId?: number;
}

export interface CreateRequestPayload {
  modelId: number;
  quantity: number;
  reason: number;
  targetLocationId?: number | null;
  remark?: string;
}

export function fetchRequests(query: RequestQuery): Promise<PageResult<PurchaseRequestView>> {
  const params = toQuery({
    current: query.current,
    size: query.size,
    status: query.status,
    modelId: query.modelId,
    requestId: query.requestId,
  });
  return requestResult<PageResult<PurchaseRequestView>>(`/api/purchase-requests/page?${params}`);
}

export async function createRequest(payload: CreateRequestPayload): Promise<PurchaseRequestView> {
  const result = await postJson<ApiResult<PurchaseRequestView>>("/api/purchase-requests/create", payload);
  return unwrap(result);
}

export async function approveRequest(id: number) {
  const result = await postJson<ApiResult<PurchaseRequestView>>(
    `/api/purchase-requests/${id}/approve`,
  );
  return unwrap(result);
}

export async function rejectRequest(id: number, reason: string) {
  const result = await postJson<ApiResult<PurchaseRequestView>>(
    `/api/purchase-requests/${id}/reject?${toQuery({ reason })}`,
  );
  return unwrap(result);
}

export async function convertRequest(id: number, supplierId: number) {
  const result = await postJson<ApiResult<PurchaseOrder>>(
    `/api/purchase-requests/${id}/convert?${toQuery({ supplierId })}`,
  );
  return unwrap(result);
}

export interface SupplierOption {
  id: number;
  name: string;
  supplierCode?: string | null;
}

export async function fetchSuppliers(): Promise<SupplierOption[]> {
  const page = await requestResult<PageResult<SupplierOption>>("/api/suppliers/page?current=1&size=100");
  return page.records ?? [];
}
