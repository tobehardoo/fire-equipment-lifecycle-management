import { describe, expect, it } from "vitest";
import {
  aggregateCampusRisk,
  collectFacilityOptions,
  highestRiskLevel,
  summarizeBuildingOverlay,
  summarizeBuildingRisk,
} from "./displayState";
import { computeNormalizedBounds } from "./sceneUtils";
import type { BuildingMetrics } from "./api";

const buildingA: BuildingMetrics = {
  key: "A栋",
  facilitySystems: 3,
  categories: [
    { code: "hydrant", label: "室内消火栓", count: 2 },
    { code: "fire_alarm", label: "火灾自动报警", count: 1 },
  ],
  inspection: { completed: 2, pending: 1 },
  floors: [
    { floor: "1F", total: 3, normal: 2, dueSoon: 1, overdue: 0, abnormal: 0, markers: [] },
    { floor: "2F", total: 2, normal: 1, dueSoon: 0, overdue: 1, abnormal: 0, markers: [] },
  ],
};

const buildingB: BuildingMetrics = {
  key: "B栋",
  facilitySystems: 1,
  categories: [{ code: "fire_alarm", label: "火灾自动报警", count: 1 }],
  inspection: { completed: 1, pending: 0 },
  floors: [
    { floor: "1F", total: 1, normal: 0, dueSoon: 0, overdue: 0, abnormal: 1, markers: [] },
  ],
};

describe("displayState", () => {
  it("prioritizes abnormal > overdue > dueSoon > normal", () => {
    expect(highestRiskLevel({ normal: 5, dueSoon: 0, overdue: 0, abnormal: 0 })).toBe("normal");
    expect(highestRiskLevel({ normal: 5, dueSoon: 1, overdue: 0, abnormal: 0 })).toBe("dueSoon");
    expect(highestRiskLevel({ normal: 5, dueSoon: 1, overdue: 1, abnormal: 0 })).toBe("overdue");
    expect(highestRiskLevel({ normal: 5, dueSoon: 1, overdue: 1, abnormal: 1 })).toBe("abnormal");
  });

  it("summarizes building risk, pending inspection, and facility matching", () => {
    expect(summarizeBuildingRisk(buildingA)).toEqual({
      normal: 3,
      dueSoon: 1,
      overdue: 1,
      abnormal: 0,
      total: 5,
    });
    const overlayMatch = summarizeBuildingOverlay("A栋", buildingA, ["hydrant"]);
    expect(overlayMatch.riskLevel).toBe("overdue");
    expect(overlayMatch.hasPendingInspection).toBe(true);
    expect(overlayMatch.matchesFacility).toBe(true);

    const overlayMiss = summarizeBuildingOverlay("B栋", buildingB, ["hydrant"]);
    expect(overlayMiss.riskLevel).toBe("abnormal");
    expect(overlayMiss.hasPendingInspection).toBe(false);
    expect(overlayMiss.matchesFacility).toBe(false);
  });

  it("aggregates campus risk and merges facility counts", () => {
    expect(aggregateCampusRisk([buildingA, buildingB])).toEqual({
      normal: 3,
      dueSoon: 1,
      overdue: 1,
      abnormal: 1,
      total: 6,
    });
    expect(collectFacilityOptions([buildingA, buildingB])).toEqual([
      { code: "hydrant", label: "室内消火栓", count: 2 },
      { code: "fire_alarm", label: "火灾自动报警", count: 2 },
    ]);
  });
});

describe("computeNormalizedBounds", () => {
  it("centers empty and single-point coordinates safely", () => {
    const empty = computeNormalizedBounds([]);
    expect(empty.toX(100)).toBe(50);
    expect(empty.toY(-50)).toBe(50);

    const single = computeNormalizedBounds([{ x: 999, z: -420 }]);
    expect(single.toX(999)).toBe(50);
    expect(single.toY(-420)).toBe(50);
  });

  it("normalizes arbitrarily large coordinates within [14, 86] without clipping", () => {
    const mapper = computeNormalizedBounds([
      { x: -500, z: 100 },
      { x: 500, z: 300 },
    ]);
    expect(mapper.toX(-500)).toBeCloseTo(14, 5);
    expect(mapper.toX(500)).toBeCloseTo(86, 5);
    expect(mapper.toY(100)).toBeGreaterThanOrEqual(14);
    expect(mapper.toY(300)).toBeLessThanOrEqual(86);
  });
});
