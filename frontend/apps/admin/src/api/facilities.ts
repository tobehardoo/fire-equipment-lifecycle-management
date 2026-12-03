import { requestResult } from "@shared/src/http";

export interface FacilityLocation {
  id: number;
  code: string;
  name: string;
  building: string;
}

export interface FacilitySystem {
  id: number;
  locationId: number;
  building: string;
  code: string;
  name: string;
  category: string;
}

export interface FacilityCategoryOption { code: string; label: string }

export interface FacilityCircuit {
  id: number;
  code: string;
  name: string;
  coverageVersion: number;
}

export interface FacilityArea {
  id: number;
  code: string;
  name: string;
  floor?: string | null;
}

export interface FacilityCoverage {
  circuitId: number;
  circuitCode: string;
  circuitName: string;
  areaId: number;
  areaCode: string;
  areaName: string;
  floor?: string | null;
  coverageVersion: number;
}

export interface FacilityCatalog {
  locations: FacilityLocation[];
  systems: FacilitySystem[];
}

export interface FacilityDetails {
  system: FacilitySystem;
  circuits: FacilityCircuit[];
  areas: FacilityArea[];
  coverage: FacilityCoverage[];
}

const root = "/api/facilities";

interface FacilityLabel {
  code: string;
  name: string;
}

export function listFacilities() {
  return requestResult<FacilityCatalog>(root);
}

export function listFacilityCategories() {
  return requestResult<FacilityCategoryOption[]>(`${root}/categories`);
}

export function getFacility(id: number) {
  return requestResult<FacilityDetails>(`${root}/${id}`);
}

export function facilityRequest<T>(path: string, method: "POST" | "PUT", payload: unknown) {
  return requestResult<T>(path, {
    method,
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
}

export function createFacilityLocation(payload: { locationCode: string; name: string; building: string }) {
  return facilityRequest<{ id: number; building: string }>("/api/locations/create", "POST", payload);
}

export function createFacility(payload: FacilityLabel & { locationId: number; category: string }) {
  return facilityRequest<FacilitySystem>(root, "POST", payload);
}

export function updateFacility(id: number, payload: FacilityLabel & { category: string }) {
  return facilityRequest<FacilitySystem>(`${root}/${id}`, "PUT", payload);
}

export function saveFacilityCircuit(systemId: number, id: number | null, payload: FacilityLabel) {
  const base = `${root}/${systemId}/circuits`;
  return facilityRequest<FacilityCircuit>(id === null ? base : `${base}/${id}`, id === null ? "POST" : "PUT", payload);
}

export function saveFacilityArea(systemId: number, id: number | null, payload: FacilityLabel & { floor?: string | null }) {
  const base = `${root}/${systemId}/areas`;
  return facilityRequest<FacilityArea>(id === null ? base : `${base}/${id}`, id === null ? "POST" : "PUT", payload);
}

export function replaceFacilityCoverage(systemId: number, circuitId: number, areaIds: number[], expectedVersion: number) {
  return facilityRequest<FacilityCircuit>(`${root}/${systemId}/circuits/${circuitId}/coverage`, "PUT", { areaIds, expectedVersion });
}
