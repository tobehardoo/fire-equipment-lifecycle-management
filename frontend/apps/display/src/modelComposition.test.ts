import { beforeEach, expect, it, vi } from "vitest";
import * as THREE from "three";
import { buildingFromObject, createModelComposition, disposeModelResources, markBoundNodes } from "@fe/scene3d";

beforeEach(() => {
  vi.spyOn(HTMLCanvasElement.prototype, "getContext").mockReturnValue(null);
});

function model() {
  const root = new THREE.Group();
  root.add(new THREE.Mesh(new THREE.BoxGeometry(2, 4, 2), new THREE.MeshStandardMaterial()));
  return root;
}

const bindings = [
  { building: "甲楼", nodeIndex: null, x: 0, y: 0, z: 0, rotationY: 0, scale: 1 },
  { building: "乙楼", nodeIndex: null, x: 20, y: 2, z: 5, rotationY: 90, scale: 1.5 },
];

it("places and identifies each building template instance, then releases the composition", () => {
  const source = model();
  const composition = createModelComposition(source, "building", bindings, "乙楼");
  const instances = composition.group.children.filter((child) => child instanceof THREE.Group);
  expect(instances).toHaveLength(2);
  expect(instances[1].position.toArray()).toEqual([20, 2, 5]);
  expect(instances[1].rotation.y).toBeCloseTo(Math.PI / 2);
  expect(instances[1].scale.x).toBe(1.5);
  expect(buildingFromObject(instances[1].children[0])).toBe("乙楼");
  expect(buildingFromObject(composition.markers.get("乙楼")?.children[0] ?? null)).toBe("乙楼");
  composition.dispose();
  expect(composition.group.children).toHaveLength(0);
  disposeModelResources(source);
  vi.restoreAllMocks();
});

it("keeps a campus model once and updates node selection without changing placements", () => {
  const source = model();
  const node = source.children[0];
  const nodes = new Map([[0, node]]);
  markBoundNodes(nodes, [{ ...bindings[0], nodeIndex: 0 }]);
  const composition = createModelComposition(source, "campus", bindings, null);
  expect(composition.group.children.filter((child) => child === source)).toHaveLength(1);
  expect(buildingFromObject(node)).toBe("甲楼");
  expect(composition.markers.get("乙楼")?.position.x).toBe(20);
  composition.select("乙楼");
  expect((composition.markers.get("乙楼")?.material as THREE.MeshStandardMaterial).color.getHex()).toBe(0xffac63);
  composition.dispose();
  expect(source.parent).toBeNull();
  disposeModelResources(source);
  vi.restoreAllMocks();
});
