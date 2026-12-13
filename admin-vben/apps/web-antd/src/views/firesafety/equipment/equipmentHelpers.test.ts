import { describe, expect, it } from 'vitest';

import { formatDaysToDue, getVisibleEquipmentActions, isHighRiskLevel } from './equipmentHelpers';

describe('equipmentHelpers', () => {
  it('formats daysToDue boundaries accurately including 0', () => {
    expect(formatDaysToDue(null)).toEqual({ danger: false, text: '—' });
    expect(formatDaysToDue(0)).toEqual({ danger: true, text: '今日到期' });
    expect(formatDaysToDue(-3)).toEqual({ danger: true, text: '已超 3 天' });
    expect(formatDaysToDue(5)).toEqual({ danger: true, text: '剩 5 天' });
    expect(formatDaysToDue(20)).toEqual({ danger: false, text: '剩 20 天' });
  });

  it('identifies high risk levels and filters allowed actions by location permission', () => {
    expect(isHighRiskLevel('over')).toBe(true);
    expect(isHighRiskLevel('aged')).toBe(true);
    expect(isHighRiskLevel('noloc')).toBe(true);
    expect(isHighRiskLevel('soon')).toBe(false);
    expect(isHighRiskLevel('ok')).toBe(false);

    const visible = getVisibleEquipmentActions(
      {
        allowedActions: ['transfer', 'startMaintenance', 'pendingScrap'],
        locationId: 12,
      },
      (perm, locId) => perm === 'equipment.dispose' && locId === 12,
    );
    expect(visible).toEqual(['transfer', 'startMaintenance']);
  });
});
