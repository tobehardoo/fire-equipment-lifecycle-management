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
  /** 后端字段是 order_number（PurchaseOrder.orderNumber），不是 orderNo。 */
  orderNumber: string;
  requestId?: number | null;
  supplierId?: number | null;
  totalAmount?: number | null;
  status?: number | null;
  orderTime?: string | null;
  expectedDeliveryDate?: string | null;
}

export interface RequestQuery {
  current: number;
  size: number;
  status?: number | null;
  modelId?: number | null;
}

export interface CreateRequestPayload {
  modelId: number;
  quantity: number;
  reason: number;
  targetLocationId?: number | null;
  applicantId?: number | null;
  remark?: string;
}

export function fetchRequests(query: RequestQuery): Promise<PageResult<PurchaseRequestView>> {
  const params = toQuery({
    current: query.current,
    size: query.size,
    status: query.status,
    modelId: query.modelId,
  });
  return requestResult<PageResult<PurchaseRequestView>>(`/api/purchase-requests/page?${params}`);
}

export async function createRequest(payload: CreateRequestPayload): Promise<PurchaseRequestView> {
  const result = await postJson<ApiResult<PurchaseRequestView>>("/api/purchase-requests/create", payload);
  return unwrap(result);
}

/** 审批与转单的入参是 query 参数（后端 @RequestParam），不是请求体。 */
export async function approveRequest(id: number, approverId: number | null) {
  const result = await postJson<ApiResult<PurchaseRequestView>>(
    `/api/purchase-requests/${id}/approve?${toQuery({ approverId })}`,
  );
  return unwrap(result);
}

export async function rejectRequest(id: number, approverId: number | null, reason: string) {
  const result = await postJson<ApiResult<PurchaseRequestView>>(
    `/api/purchase-requests/${id}/reject?${toQuery({ approverId, reason })}`,
  );
  return unwrap(result);
}

export async function convertRequest(id: number, supplierId: number, createdBy: number | null) {
  const result = await postJson<ApiResult<PurchaseOrder>>(
    `/api/purchase-requests/${id}/convert?${toQuery({ supplierId, createdBy })}`,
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
