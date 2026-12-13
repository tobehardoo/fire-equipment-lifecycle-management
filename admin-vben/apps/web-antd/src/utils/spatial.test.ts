import { describe, expect, it } from 'vitest';

import type { RegionNode } from '#/api/firesafety/spatial';

import {
  findRegionByLocationId,
  getBuildingOptions,
  getFloorOptions,
  getScopedLocationOptions,
  resolveDrilldownPath,
} from './spatial';

const sampleRegions: RegionNode[] = [
  {
    buildings: [
      {
        code: 'B1',
        enabled: true,
        floors: ['1F', '2F'],
        id: 11,
        locations: [
          {
            area: '东侧',
            building: '教学楼',
            buildingId: 11,
            floor: '1F',
            id: 101,
            locationCode: 'JXL-1F-E',
            name: '教学楼1F东',
            regionId: 1,
          },
          {
            area: '西侧',
            building: '教学楼',
            buildingId: 11,
            floor: '2F',
            id: 102,
            locationCode: 'JXL-2F-W',
            name: '教学楼2F西',
            regionId: 1,
          },
        ],
        name: '教学楼',
        regionId: 1,
        sortOrder: 10,
      },
    ],
    code: 'teaching',
    enabled: true,
    id: 1,
    name: '教学片区',
    sortOrder: 10,
  },
  {
    buildings: [
      {
        code: 'B2',
        enabled: true,
        floors: ['1F'],
        id: 21,
        locations: [
          {
            area: '大厅',
            building: '宿舍楼',
            buildingId: 21,
            floor: '1F',
            id: 201,
            locationCode: 'SSL-1F',
            name: '宿舍楼1F大厅',
            regionId: 2,
          },
        ],
        name: '宿舍楼',
        regionId: 2,
        sortOrder: 20,
      },
    ],
    code: 'dorm',
    enabled: true,
    id: 2,
    name: '宿舍片区',
    sortOrder: 20,
  },
];

describe('spatial helpers', () => {
  it('filters buildings, floors and locations by region', () => {
    const bOpts = getBuildingOptions(sampleRegions, 'teaching');
    expect(bOpts.map((b) => b.value)).toEqual(['教学楼']);
    expect(getFloorOptions(bOpts, '教学楼').map((f) => f.value)).toEqual(['1F', '2F']);
    expect(getScopedLocationOptions(sampleRegions, 'teaching', '教学楼', '2F').map((l) => l.id)).toEqual([102]);
  });

  it('resolves drilldown path accurately without falling back to regions[0]', () => {
    expect(findRegionByLocationId(sampleRegions, 201)?.code).toBe('dorm');
    expect(resolveDrilldownPath(sampleRegions, 'all', 201, 'equipment', '/equipment')).toBe(
      '/region/dorm/equipment',
    );
    expect(resolveDrilldownPath(sampleRegions, 'all', null, 'equipment', '/equipment')).toBe(
      '/equipment',
    );
    expect(resolveDrilldownPath(sampleRegions, 'teaching', null, 'coverage', '/coverage')).toBe(
      '/region/teaching/coverage',
    );
  });
});
