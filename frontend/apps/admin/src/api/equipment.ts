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
}

export interface EquipmentDetail {
  item: EquipmentItemView;
  model?: { id: number; name: string; modelCode?: string | null } | null;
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
  /** 维保记录要写操作人，取业务库 app_user.id，不是认证 user_id。 */
  operatorId?: number | null;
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

/** 下拉数据一次取齐后缓存，台账页反复操作时不必每次重取。 */
let optionsCache: Promise<{ models: Option[]; locations: Option[] }> | null = null;

export function loadOptions(force = false) {
  if (force || !optionsCache) {
    optionsCache = Promise.all([fetchModelOptions(), fetchLocationOptions()]).then(
      ([models, locations]) => ({ models, locations }),
    );
    optionsCache.catch(() => {
      optionsCache = null;
    });
  }
  return optionsCache;
}
