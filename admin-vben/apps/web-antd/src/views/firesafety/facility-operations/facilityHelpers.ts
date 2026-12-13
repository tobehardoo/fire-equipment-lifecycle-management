import type {
  FacilityApproval,
  FacilityCaseAction,
  FacilityCaseStatus,
  FacilityImpact,
  FacilityImpactStatus,
} from '#/api/firesafety/facility';

export type FacilityPermission =
  | 'facility.approve'
  | 'facility.close'
  | 'facility.execute'
  | 'facility.plan'
  | 'facility.restore'
  | 'facility.verify'
  | 'facility.work';

export const FACILITY_ACTION_LABELS: Record<FacilityCaseAction, string> = {
  APPROVE: '审批停用方案',
  CANCEL: '取消停用',
  CLOSE: '结案归档',
  EXECUTE: '确认实际停用',
  PLAN: '提交处置方案',
  RESTORE: '确认恢复',
  VERIFY: '核实影响范围',
  WORK: '提交复验记录',
};

export const FACILITY_ACTION_PERMISSIONS: Record<FacilityCaseAction, FacilityPermission> = {
  APPROVE: 'facility.approve',
  CANCEL: 'facility.execute',
  CLOSE: 'facility.close',
  EXECUTE: 'facility.execute',
  PLAN: 'facility.plan',
  RESTORE: 'facility.restore',
  VERIFY: 'facility.verify',
  WORK: 'facility.work',
};

export const FACILITY_CASE_STATUS_TAG: Record<
  FacilityCaseStatus,
  { color: string; label: string }
> = {
  ACTIVE: { color: 'orange', label: '影响处置中' },
  CANCELLED: { color: 'default', label: '已取消' },
  CLOSED: { color: 'green', label: '已结案' },
  OPEN: { color: 'blue', label: '处理中' },
  REPORTED: { color: 'gold', label: '待核实' },
};

export const FACILITY_APPROVAL_TAG: Record<FacilityApproval, { color: string; label: string }> = {
  APPROVED: { color: 'green', label: '已批准' },
  CANCELLED: { color: 'default', label: '已取消' },
  PENDING: { color: 'gold', label: '待审批' },
  REJECTED: { color: 'red', label: '已驳回' },
  UNSUBMITTED: { color: 'default', label: '待提交' },
};

export const FACILITY_IMPACT_TAG: Record<
  FacilityImpactStatus,
  { color: string; label: string }
> = {
  ACTIVE: { color: 'red', label: '受影响' },
  REINSPECTION_FAILED: { color: 'volcano', label: '复验未通过' },
  REINSPECTION_PASSED: { color: 'cyan', label: '复验通过 · 待确认' },
  RESTORED: { color: 'green', label: '已恢复' },
};

const CANONICAL_ACTION_ORDER: FacilityCaseAction[] = [
  'VERIFY',
  'PLAN',
  'APPROVE',
  'EXECUTE',
  'WORK',
  'RESTORE',
  'CLOSE',
  'CANCEL',
];

export function getVisibleFacilityActions(
  allowedActions: FacilityCaseAction[],
  allow: (permission: FacilityPermission) => boolean,
): FacilityCaseAction[] {
  return CANONICAL_ACTION_ORDER.filter(
    (action) => allowedActions.includes(action) && allow(FACILITY_ACTION_PERMISSIONS[action]),
  );
}

/**
 * 职责分离（SoD）：仅复验通过且非当前登录人本人提交复验的影响来源允许确认恢复。
 */
export function getImpactChoicesForAction(
  impacts: FacilityImpact[],
  action: FacilityCaseAction,
  currentBusinessUserId: null | number | undefined,
): FacilityImpact[] {
  if (action === 'RESTORE') {
    return impacts.filter(
      (i) => i.status === 'REINSPECTION_PASSED' && i.testedBy !== currentBusinessUserId,
    );
  }
  return impacts.filter((i) => i.status !== 'RESTORED');
}
