import type { EquipmentAction, EquipmentItemView } from '#/api/firesafety/equipment';
import type { RiskLevel } from '@shared/src/risk';

export type EquipmentPermission = 'equipment.dispose' | 'equipment.scrap';

export const EQUIPMENT_STATUS_META: Record<number, { color: string; label: string }> = {
  10: { color: 'default', label: '待入库' },
  20: { color: 'blue', label: '在库' },
  30: { color: 'green', label: '在用' },
  40: { color: 'orange', label: '维保中' },
  50: { color: 'purple', label: '待报废' },
  60: { color: 'red', label: '已报废' },
};

export const RISK_TAG_META: Record<RiskLevel, { color: string; label: string }> = {
  ok: { color: 'green', label: '正常' },
  soon: { color: 'gold', label: '到期预警' },
  over: { color: 'red', label: '已超期' },
  aged: { color: 'magenta', label: '超龄未报废' },
  noloc: { color: 'volcano', label: '点位缺失' },
};

export const ACTION_META: Record<
  EquipmentAction,
  { danger?: boolean; label: string; permission: EquipmentPermission }
> = {
  enable: { label: '启用', permission: 'equipment.dispose' },
  transfer: { label: '调拨', permission: 'equipment.dispose' },
  startMaintenance: { label: '送维保', permission: 'equipment.dispose' },
  finishMaintenance: { label: '完成维保', permission: 'equipment.dispose' },
  pendingScrap: { danger: true, label: '报批报废', permission: 'equipment.scrap' },
  scrap: { danger: true, label: '确认报废', permission: 'equipment.scrap' },
};

export function formatDaysToDue(daysToDue: null | number | undefined): {
  danger: boolean;
  text: string;
} {
  if (daysToDue == null) {
    return { danger: false, text: '—' };
  }
  if (daysToDue === 0) {
    return { danger: true, text: '今日到期' };
  }
  if (daysToDue < 0) {
    return { danger: true, text: `已超 ${Math.abs(daysToDue)} 天` };
  }
  return { danger: daysToDue <= 7, text: `剩 ${daysToDue} 天` };
}

export function isHighRiskLevel(risk: string | undefined): boolean {
  return risk === 'over' || risk === 'aged' || risk === 'noloc';
}

export function getVisibleEquipmentActions(
  item: Pick<EquipmentItemView, 'allowedActions' | 'locationId'>,
  canAt: (permission: EquipmentPermission, locationId: null | number) => boolean,
): EquipmentAction[] {
  const actions = item.allowedActions ?? [];
  return actions.filter((action) => {
    const meta = ACTION_META[action];
    if (!meta) return false;
    return canAt(meta.permission, item.locationId ?? null);
  });
}
