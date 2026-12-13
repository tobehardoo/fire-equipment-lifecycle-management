import type { RemediationStatus, RemediationSummary } from '#/api/firesafety/inspection';

export type InspectionStageKey = 'todo' | 'records' | 'remediation' | 'review';

export const REMEDIATION_STATUS_META: Record<
  RemediationStatus,
  { color: string; label: string }
> = {
  ASSIGNED: { color: 'blue', label: '待整改' },
  REFERRED_SCRAP: { color: 'purple', label: '已转报批报废' },
  REPORTED: { color: 'gold', label: '待分派' },
  RESOLVED: { color: 'green', label: '已闭合' },
  REVIEW: { color: 'cyan', label: '待复验' },
};

export const PRIORITY_TAG_META: Record<number, { color: string; label: string }> = {
  1: { color: 'red', label: 'P1 已超期' },
  2: { color: 'orange', label: 'P2 ≤7 天' },
  3: { color: 'gold', label: 'P3 ≤15 天' },
  4: { color: 'blue', label: 'P4 ≤30 天' },
  5: { color: 'default', label: 'P5 观察' },
};

export function deriveRemediationStep(status?: RemediationStatus): number {
  switch (status) {
    case 'ASSIGNED': {
      return 1;
    }
    case 'REVIEW': {
      return 2;
    }
    case 'RESOLVED':
    case 'REFERRED_SCRAP': {
      return 3;
    }
    default: {
      return 0;
    }
  }
}

export function canExecuteRemediationWork(
  remediation: Pick<RemediationSummary, 'assigneeId' | 'locationId' | 'status'>,
  currentBusinessUserId: null | number | undefined,
  canAt: (permission: 'remediation.work', locationId: null | number) => boolean,
): boolean {
  if (remediation.status !== 'ASSIGNED') return false;
  if (!canAt('remediation.work', remediation.locationId ?? null)) return false;
  if (remediation.assigneeId != null && currentBusinessUserId != null) {
    return remediation.assigneeId === currentBusinessUserId;
  }
  return false;
}

export function getIneligibleReason(
  asset: { inspectionHold?: boolean; locationId?: null | number; status: number },
  canSubmitAtLocation: boolean,
): string | null {
  if (!canSubmitAtLocation) {
    return '当前账号没有该点位的巡检提交权限（inspection.submit）';
  }
  if (asset.inspectionHold) {
    return '该器材存在未闭环的巡检异常整改，暂不可重复提交巡检';
  }
  if (asset.status !== 30) {
    return '仅「在用」状态的器材可执行现场扫码巡检';
  }
  return null;
}
