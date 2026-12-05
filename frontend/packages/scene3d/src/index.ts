import * as THREE from "three";
import { clone as cloneSkeleton } from "three/addons/utils/SkeletonUtils.js";

export interface ScenePlacement {
  building: string;
  nodeIndex: number | null;
  x: number;
  y: number;
  z: number;
  rotationY: number;
  scale: number;
}

export type SceneType = "campus" | "building";

function makeLabel(name: string, height: number) {
  const canvas = document.createElement("canvas");
  canvas.width = 512;
  canvas.height = 128;
  const context = canvas.getContext("2d");
  if (context) {
    context.fillStyle = "rgba(8, 31, 45, 0.92)";
    context.fillRect(0, 6, 512, 116);
    context.strokeStyle = "#80cfd2";
    context.lineWidth = 4;
    context.strokeRect(3, 9, 506, 110);
    context.fillStyle = "#f5f9fa";
    context.font = "600 52px sans-serif";
    context.textAlign = "center";
    context.textBaseline = "middle";
    context.fillText(name, 256, 64, 470);
  }
  const texture = new THREE.CanvasTexture(canvas);
  texture.colorSpace = THREE.SRGBColorSpace;
  const sprite = new THREE.Sprite(new THREE.SpriteMaterial({
    map: texture, transparent: true, depthTest: false,
  }));
  sprite.scale.set(height * 4, height, 1);
  sprite.userData.buildingKey = name;
  return sprite;
}

function disposeMarker(marker: THREE.Mesh) {
  marker.geometry.dispose();
  (marker.material as THREE.Material).dispose();
  for (const child of marker.children) {
    if (child instanceof THREE.Sprite) {
      child.material.map?.dispose();
      child.material.dispose();
    }
  }
}

export function disposeModelResources(root: THREE.Object3D) {
  const geometries = new Set<THREE.BufferGeometry>();
  const materials = new Set<THREE.Material>();
  root.traverse((object) => {
    if (object instanceof THREE.Mesh || object instanceof THREE.LineSegments) {
      geometries.add(object.geometry);
      (Array.isArray(object.material) ? object.material : [object.material])
        .forEach((material) => materials.add(material));
    }
  });
  geometries.forEach((geometry) => geometry.dispose());
  const textures = new Set<THREE.Texture>();
  materials.forEach((material) => {
    Object.values(material).forEach((value) => {
      if (value instanceof THREE.Texture) textures.add(value);
    });
    material.dispose();
  });
  textures.forEach((texture) => texture.dispose());
}

export function buildingFromObject(object: THREE.Object3D | null): string | null {
  let current = object;
  while (current) {
    if (typeof current.userData.buildingKey === "string") return current.userData.buildingKey;
    current = current.parent;
  }
  return null;
}

export function markBoundNodes(nodes: Map<number, THREE.Object3D>, bindings: ScenePlacement[]) {
  for (const node of nodes.values()) delete node.userData.buildingKey;
  for (const binding of bindings) {
    if (binding.nodeIndex !== null) {
      const node = nodes.get(binding.nodeIndex);
      if (node) node.userData.buildingKey = binding.building;
    }
  }
}

export interface ModelComposition {
  group: THREE.Group;
  markers: Map<string, THREE.Mesh>;
  bounds: THREE.Box3;
  span: number;
  select(key: string | null): void;
  dispose(): void;
}

export function createModelComposition(
  modelRoot: THREE.Group, sceneType: SceneType, bindings: ScenePlacement[],
  selectedKey: string | null,
): ModelComposition {
  const group = new THREE.Group();
  if (sceneType === "campus") group.add(modelRoot);
  else for (const binding of bindings) {
    const instance = cloneSkeleton(modelRoot);
    instance.userData.buildingKey = binding.building;
    instance.position.set(binding.x, binding.y, binding.z);
    instance.rotation.y = THREE.MathUtils.degToRad(binding.rotationY);
    instance.scale.setScalar(binding.scale);
    group.add(instance);
  }
  if (sceneType === "building" && bindings.length === 0) group.add(cloneSkeleton(modelRoot));
  const modelBounds = new THREE.Box3().setFromObject(group);
  if (modelBounds.isEmpty()) throw new Error("模型没有可显示的几何体");
  const modelSpan = Math.max(10, modelBounds.getSize(new THREE.Vector3()).length());
  const radius = Math.max(0.35, Math.min(5, modelSpan / 65));
  const labelHeight = Math.max(1.8, Math.min(10, modelSpan / 18));
  const markers = new Map<string, THREE.Mesh>();
  for (const binding of bindings) {
    const marker = new THREE.Mesh(
      new THREE.SphereGeometry(radius, 16, 12),
      new THREE.MeshStandardMaterial({ color: 0x47cbd0, emissive: 0x174a4a }),
    );
    marker.position.set(binding.x, binding.y + radius * 1.6, binding.z);
    marker.userData.buildingKey = binding.building;
    const label = makeLabel(binding.building, labelHeight);
    label.position.y = radius * 2 + labelHeight * 0.6;
    marker.add(label);
    group.add(marker);
    markers.set(binding.building, marker);
  }
  const bounds = new THREE.Box3().setFromObject(group);
  const span = Math.max(10, bounds.getSize(new THREE.Vector3()).length());
  const select = (key: string | null) => {
    for (const [building, marker] of markers) {
      const active = building === key;
      (marker.material as THREE.MeshStandardMaterial).color.setHex(active ? 0xffac63 : 0x47cbd0);
      marker.scale.setScalar(active ? 1.25 : 1);
      const label = marker.children[0];
      if (label instanceof THREE.Sprite) label.material.color.setHex(active ? 0xffdfbe : 0xffffff);
    }
  };
  select(selectedKey);
  return {
    group, markers, bounds, span, select,
    dispose: () => {
      group.parent?.remove(group);
      if (sceneType === "campus") group.remove(modelRoot);
      for (const marker of markers.values()) disposeMarker(marker);
      markers.clear();
      group.clear();
    },
  };
}
