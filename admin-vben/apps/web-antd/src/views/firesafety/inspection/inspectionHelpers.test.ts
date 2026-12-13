import { describe, expect, it } from 'vitest';

import {
  canExecuteRemediationWork,
  deriveRemediationStep,
  getIneligibleReason,
} from './inspectionHelpers';

describe('inspectionHelpers', () => {
  it('derives remediation step and enforces assignee check on work', () => {
    expect(deriveRemediationStep('REPORTED')).toBe(0);
    expect(deriveRemediationStep('ASSIGNED')).toBe(1);
    expect(deriveRemediationStep('REVIEW')).toBe(2);
    expect(deriveRemediationStep('RESOLVED')).toBe(3);

    expect(
      canExecuteRemediationWork(
        { assigneeId: 12, locationId: 5, status: 'ASSIGNED' },
        12,
        () => true,
      ),
    ).toBe(true);
    expect(
      canExecuteRemediationWork(
        { assigneeId: 12, locationId: 5, status: 'ASSIGNED' },
        99,
        () => true,
      ),
    ).toBe(false);
  });

  it('explains why an asset is ineligible for mobile inspection', () => {
    expect(getIneligibleReason({ locationId: 1, status: 30 }, false)).toContain('权限');
    expect(getIneligibleReason({ inspectionHold: true, locationId: 1, status: 30 }, true)).toContain('整改');
    expect(getIneligibleReason({ locationId: 1, status: 40 }, true)).toContain('在用');
    expect(getIneligibleReason({ locationId: 1, status: 30 }, true)).toBeNull();
  });
});
