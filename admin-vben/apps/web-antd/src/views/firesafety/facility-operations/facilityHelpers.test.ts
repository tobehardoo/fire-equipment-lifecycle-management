import { describe, expect, it } from 'vitest';

import { getImpactChoicesForAction, getVisibleFacilityActions } from './facilityHelpers';

describe('facilityHelpers', () => {
  it('filters allowed actions by permission in canonical order', () => {
    const actions = getVisibleFacilityActions(
      ['CLOSE', 'RESTORE', 'WORK'],
      (perm) => perm === 'facility.work' || perm === 'facility.close',
    );
    expect(actions).toEqual(['WORK', 'CLOSE']);
  });

  it('enforces separation of duties for RESTORE impact choices', () => {
    const impacts = [
      {
        activatedAt: '2026-12-01',
        areaCode: 'A1',
        areaId: 1,
        areaName: '1F大厅',
        circuitCode: 'C1',
        circuitId: 1,
        circuitName: '1回路',
        coverageVersion: 1,
        id: 10,
        status: 'REINSPECTION_PASSED' as const,
        testedBy: 7,
      },
      {
        activatedAt: '2026-12-01',
        areaCode: 'A2',
        areaId: 2,
        areaName: '2F大厅',
        circuitCode: 'C1',
        circuitId: 1,
        circuitName: '1回路',
        coverageVersion: 1,
        id: 11,
        status: 'REINSPECTION_PASSED' as const,
        testedBy: 8,
      },
    ];
    expect(getImpactChoicesForAction(impacts, 'RESTORE', 7).map((i) => i.id)).toEqual([11]);
    expect(getImpactChoicesForAction(impacts, 'WORK', 7).map((i) => i.id)).toEqual([10, 11]);
  });
});
