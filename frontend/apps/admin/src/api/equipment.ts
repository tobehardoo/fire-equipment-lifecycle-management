import { postJson, requestResult } from "@shared/src/http";
import type { ApiResult, PageResult } from "@shared/src/result";
import { toQuery, unwrap } from "@shared/src/result";
import type { RiskLevel } from "@shared/src/risk";

/** 与 Java 侧 EquipmentItemView 对应；allowedActions 由状态机推导，前端据此渲染按钮。 */
export interface EquipmentItemView {
  id: number;
  equipmentNo: string;
  serialNo?: string | null;
  modelId: number;
  modelName?: string | null;
  locationId?: number | null;
  locationName?: string | null;
  status: number;
  inspectionHold?: boolean;
  producedAt?: string | null;
  enabledAt?: string | null;
  expireAt?: string | null;
  nextInspectionAt?: string | null;
  nextMaintenanceAt?: string | null;
  lastInspectionAt?: string | null;
  lastMaintenanceAt?: string | null;
  remark?: string | null;
  riskLevel: RiskLevel;
  daysToDue: number | null;
  allowedActions: EquipmentAction[];
}

export type EquipmentAction =
  | "enable"
  | "transfer"
  | "startMaintenance"
  | "finishMaintenance"
  | "pendingScrap"
  | "scrap";

export interface LifecycleEvent {
  id: number;
  eventType: string;
  fromStatus?: number | null;
  toStatus?: number | null;
  detail?: string | null;
  occurredAt?: string | null;
  operatorId?: number | null;
  relatedId?: number | null;
  relatedType?: string | null;
}

export interface EquipmentDetail {
  item: EquipmentItemView;
  model?: {
    id: number;
    name: string;
    modelCode?: string | null;
    specification?: string | null;
    inspectionCycleDays?: number | null;
    maintenanceCycleDays?: number | null;
    serviceLifeYears?: number | null;
  } | null;
  location?: { id: number; name: string; building?: string | null } | null;
  events: LifecycleEvent[];
}

export interface LedgerQuery {
  current: number;
  size: number;
  keyword?: string;
  modelId?: number | null;
  locationId?: number | null;
  status?: number | null;
  riskLevel?: RiskLevel | null;
}

export interface Option {
  id: number;
  name: string;
}

export interface EquipmentModelRecord extends Option {
  modelCode: string;
  category: string | null;
  specification: string | null;
  unit: string | null;
  purchasePrice: number | null;
  inspectionCycleDays: number;
  maintenanceCycleDays: number | null;
  serviceLifeYears: number;
  requiresPressureTest: number;
  description: string | null;
}

export type EquipmentModelDraft = Omit<EquipmentModelRecord, "id">;

export function fetchModelCatalog(current: number, keyword = "") {
  return requestResult<PageResult<EquipmentModelRecord>>(`/api/equipment-models/page?${toQuery({ current, size: 10, keyword })}`);
}

export function saveEquipmentModel(draft: EquipmentModelDraft, id?: number) {
  return requestResult<EquipmentModelRecord>(id ? `/api/equipment-models/update/${id}` : "/api/equipment-models/create", {
    method: id ? "PUT" : "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(draft),
  });
}

export function fetchModelCategories() {
  return requestResult<Array<{ key: string; label: string }>>("/api/system-management/dictionaries/model_category/enabled");
}

/**
 * 台账查询。风险筛选与排序都由后端完成，这里不做任何二次过滤，
 * 否则翻页会出现"当前页过滤后只剩两条"的怪现象。
 */
export function fetchLedger(query: LedgerQuery): Promise<PageResult<EquipmentItemView>> {
  const params = toQuery({
    current: query.current,
    size: query.size,
    keyword: query.keyword,
    modelId: query.modelId,
    locationId: query.locationId,
    status: query.status,
    riskLevel: query.riskLevel,
  });
  return requestResult<PageResult<EquipmentItemView>>(`/api/equipment-items/page?${params}`);
}

export function fetchDetail(id: number): Promise<EquipmentDetail> {
  return requestResult<EquipmentDetail>(`/api/equipment-items/get/${id}`);
}

/** 六个意图端点，每个动作一条路径——不存在"把状态改成 60"这种表达。 */
const ACTION_PATHS: Record<EquipmentAction, string> = {
  enable: "enable",
  transfer: "transfer",
  startMaintenance: "maintenance/start",
  finishMaintenance: "maintenance/finish",
  pendingScrap: "pending-scrap",
  scrap: "scrap",
};

export interface ActionPayload {
  locationId?: number | null;
  reason?: string;
  maintenanceType?: number | null;
  vendor?: string;
  cost?: number | null;
}

export async function runAction(
  id: number,
  action: EquipmentAction,
  payload: ActionPayload = {},
): Promise<EquipmentItemView> {
  const result = await postJson<ApiResult<EquipmentItemView>>(
    `/api/equipment-items/${id}/${ACTION_PATHS[action]}`,
    payload,
  );
  return unwrap(result);
}

export async function fetchModelOptions(): Promise<Option[]> {
  return requestResult<Option[]>("/api/equipment-models/list");
}

export async function fetchLocationOptions(): Promise<Option[]> {
  return requestResult<Option[]>("/api/locations/list");
}

/** 点位按当前账号的数据范围读取，不跨页面或会话缓存。 */
export async function loadOptions(_force?: boolean) {
  const [models, locations] = await Promise.all([fetchModelOptions(), fetchLocationOptions()]);
  return { models, locations };
}
