import type { LocationNode, RegionNode } from '#/api/firesafety/spatial';

export interface BuildingOption {
  floors: string[];
  label: string;
  locations: LocationNode[];
  value: string;
}

export function findRegionByCode(
  regions: RegionNode[],
  regionCode?: string,
): RegionNode | undefined {
  if (!regionCode) return undefined;
  return regions.find((r) => r.code === regionCode);
}

export function buildLocationToRegionMap(regions: RegionNode[]): Map<number, RegionNode> {
  const map = new Map<number, RegionNode>();
  for (const region of regions) {
    for (const building of region.buildings) {
      for (const location of building.locations) {
        map.set(location.id, region);
      }
    }
  }
  return map;
}

export function findRegionByLocationId(
  regions: RegionNode[],
  locationId?: null | number,
): RegionNode | undefined {
  if (locationId == null) return undefined;
  return buildLocationToRegionMap(regions).get(locationId);
}

export function getBuildingOptions(
  regions: RegionNode[],
  regionCode?: string,
): BuildingOption[] {
  const region = findRegionByCode(regions, regionCode);
  const buildings = region ? region.buildings : regions.flatMap((r) => r.buildings);
  return buildings.map((b) => ({
    floors: b.floors,
    label: b.name,
    locations: b.locations,
    value: b.name,
  }));
}

export function getFloorOptions(
  buildingOptions: BuildingOption[],
  buildingName?: string,
): Array<{ label: string; value: string }> {
  if (!buildingName) return [];
  const target = buildingOptions.find((b) => b.value === buildingName);
  return (target?.floors ?? []).map((f) => ({ label: f, value: f }));
}

export function getScopedLocationOptions(
  regions: RegionNode[],
  regionCode?: string,
  buildingName?: string,
  floor?: string,
): LocationNode[] {
  const region = findRegionByCode(regions, regionCode);
  const buildings = region ? region.buildings : regions.flatMap((r) => r.buildings);
  const result: LocationNode[] = [];
  for (const b of buildings) {
    if (buildingName && b.name !== buildingName) continue;
    for (const loc of b.locations) {
      if (floor && loc.floor !== floor) continue;
      result.push(loc);
    }
  }
  return result;
}

/**
 * 计算下钻路由：
 * - 若有明确 locationId 且能反查到所属片区，跳至该片区路由；
 * - 否则若当前已选定单片区，跳至当前片区路由；
 * - 否则（全机构总览且无点位）跳至全局路由。
 */
export function resolveDrilldownPath(
  regions: RegionNode[],
  selectedRegionCode: string,
  locationId: null | number | undefined,
  leaf: string,
  globalPath: string,
): string {
  const locRegion = findRegionByLocationId(regions, locationId);
  if (locRegion) {
    return `/region/${locRegion.code}/${leaf}`;
  }
  if (selectedRegionCode && selectedRegionCode !== 'all') {
    return `/region/${selectedRegionCode}/${leaf}`;
  }
  return globalPath;
}
