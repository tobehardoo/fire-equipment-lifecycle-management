<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import type { SceneBuilding } from "./api";
import { RISK_META, prefersReducedMotion, type BuildingOverlayState, type OverlayMode } from "./displayState";

const props = defineProps<{
  buildings: SceneBuilding[];
  selectedKey: string | null;
  overlayMode?: OverlayMode;
  buildingOverlays?: Record<string, BuildingOverlayState>;
  hasFacilityFilter?: boolean;
}>();
const emit = defineEmits<{ select: [key: string] }>();
const container = ref<HTMLElement | null>(null);
const unavailable = ref(false);
let renderer: THREE.WebGLRenderer | undefined;
let scene: THREE.Scene;
let camera: THREE.PerspectiveCamera;
let ground: THREE.Mesh;
let frame = 0;
let observer: ResizeObserver | undefined;
let meshes: THREE.Mesh[] = [];
let target = new THREE.Vector3();
let targetCamera = new THREE.Vector3(48, 46, 54);
let pointerDown: { x: number; y: number } | undefined;
const raycaster = new THREE.Raycaster();
const pointer = new THREE.Vector2();

function disposeMeshes() {
  for (const mesh of meshes) {
    scene.remove(mesh);
    mesh.traverse((object) => {
      if (
        object instanceof THREE.Mesh ||
        object instanceof THREE.LineSegments
      ) {
        object.geometry.dispose();
        (object.material as THREE.Material).dispose();
      } else if (object instanceof THREE.Sprite) {
        object.material.map?.dispose();
        object.material.dispose();
      }
    });
  }
  meshes = [];
}

function labelSprite(name: string) {
  const canvas = document.createElement("canvas");
  canvas.width = 512;
  canvas.height = 128;
  const context = canvas.getContext("2d");
  if (context) {
    context.fillStyle = "rgba(7, 28, 38, 0.88)";
    context.fillRect(0, 8, 512, 106);
    context.strokeStyle = "#e9a16d";
    context.strokeRect(2, 10, 508, 102);
    context.fillStyle = "#f5e2ce";
    context.font = "600 52px sans-serif";
    context.textAlign = "center";
    context.textBaseline = "middle";
    context.fillText(name, 256, 62, 470);
  }
  const texture = new THREE.CanvasTexture(canvas);
  texture.colorSpace = THREE.SRGBColorSpace;
  const sprite = new THREE.Sprite(
    new THREE.SpriteMaterial({
      map: texture,
      transparent: true,
      depthTest: false,
    }),
  );
  sprite.scale.set(16, 4, 1);
  return sprite;
}

function appearanceFor(key: string, selected: boolean) {
  const overlay = props.buildingOverlays?.[key];
  const dimmed = Boolean(props.hasFacilityFilter && overlay && !overlay.matchesFacility);
  let color = selected ? 0xffb87d : 0x91adbc;
  let emissive = selected ? 0x50301b : 0x122b3a;
  let edge = selected ? 0xffd6b2 : 0x57768a;
  let opacity = dimmed ? 0.24 : 1;

  if (props.overlayMode === "risk" && overlay) {
    color = RISK_META[overlay.riskLevel].hex;
    emissive = selected ? 0x4b2f16 : 0x102533;
    edge = selected ? 0xffd6b2 : color;
  } else if (props.overlayMode === "inspection" && overlay) {
    if (overlay.hasPendingInspection) {
      color = 0xf0a464;
      emissive = 0x573014;
      edge = 0xffd6b2;
    } else {
      color = 0x3b5866;
      emissive = 0x0b1d27;
      edge = 0x4f7182;
      if (!dimmed && !selected) opacity = 0.48;
    }
  }
  return { color, emissive, edge, opacity, transparent: opacity < 1 };
}

function build() {
  if (!scene) return;
  disposeMeshes();
  for (const item of props.buildings) {
    const selected = item.key === props.selectedKey;
    const style = appearanceFor(item.key, selected);
    const geometry = new THREE.BoxGeometry(item.width, item.height, item.depth);
    const material = new THREE.MeshStandardMaterial({
      color: style.color,
      metalness: 0.35,
      roughness: 0.5,
      emissive: style.emissive,
      transparent: style.transparent,
      opacity: style.opacity,
    });
    const mesh = new THREE.Mesh(geometry, material);
    mesh.position.set(item.x, item.height / 2, item.z);
    mesh.userData.key = item.key;
    mesh.castShadow = true;
    mesh.receiveShadow = true;
    scene.add(mesh);
    meshes.push(mesh);
    const roof = new THREE.LineSegments(
      new THREE.EdgesGeometry(geometry),
      new THREE.LineBasicMaterial({
        color: style.edge,
        transparent: true,
        opacity: style.transparent ? style.opacity : 0.65,
      }),
    );
    mesh.add(roof);
    const label = labelSprite(item.label);
    label.position.y = item.height / 2 + 2.5;
    if (style.transparent) label.material.opacity = Math.max(0.35, style.opacity);
    mesh.add(label);
  }
  const count = props.buildings.length;
  const extent = Math.max(1, Math.ceil(Math.sqrt(count))) * 18;
  ground.scale.set(Math.max(80, extent + 30), Math.max(80, extent + 30), 1);
  focus(props.selectedKey);
}

function focus(key: string | null) {
  const item = props.buildings.find((building) => building.key === key);
  if (item) {
    target.set(item.x, item.height / 2, item.z);
    targetCamera.set(item.x + 24, Math.max(25, item.height + 17), item.z + 27);
  } else {
    target.set(0, 0, 0);
    const distance = Math.max(
      50,
      Math.ceil(Math.sqrt(props.buildings.length)) * 23,
    );
    targetCamera.set(distance, distance * 0.9, distance * 1.12);
  }
  if (camera && prefersReducedMotion()) {
    camera.position.copy(targetCamera);
    camera.lookAt(target);
  }
}

function resize() {
  if (!renderer || !camera || !container.value) return;
  const { width, height } = container.value.getBoundingClientRect();
  if (width < 1 || height < 1) return;
  renderer.setSize(width, height, false);
  camera.aspect = width / height;
  camera.updateProjectionMatrix();
}

function animate() {
  frame = requestAnimationFrame(animate);
  camera.position.lerp(targetCamera, 0.065);
  camera.lookAt(target);
  renderer?.render(scene, camera);
}

function onPointerDown(event: PointerEvent) {
  pointerDown = { x: event.clientX, y: event.clientY };
}

function onPointerUp(event: PointerEvent) {
  if (!renderer || !camera || !pointerDown || !container.value) return;
  if (
    Math.hypot(event.clientX - pointerDown.x, event.clientY - pointerDown.y) > 8
  )
    return;
  const rect = container.value.getBoundingClientRect();
  pointer.set(
    ((event.clientX - rect.left) / rect.width) * 2 - 1,
    -((event.clientY - rect.top) / rect.height) * 2 + 1,
  );
  raycaster.setFromCamera(pointer, camera);
  const hit = raycaster.intersectObjects(meshes, false)[0];
  if (hit?.object.userData.key)
    emit("select", hit.object.userData.key as string);
}

onMounted(() => {
  if (!container.value) return;
  try {
    renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
    renderer.shadowMap.enabled = true;
    renderer.shadowMap.type = THREE.PCFShadowMap;
    container.value.append(renderer.domElement);
    scene = new THREE.Scene();
    scene.fog = new THREE.FogExp2(0x081b29, 0.006);
    camera = new THREE.PerspectiveCamera(42, 1, 0.1, 800);
    camera.position.copy(targetCamera);
    scene.add(new THREE.HemisphereLight(0xd3e6eb, 0x1b3942, 2.4));
    const sun = new THREE.DirectionalLight(0xffdfb7, 3.2);
    sun.position.set(-32, 68, 35);
    sun.castShadow = true;
    sun.shadow.mapSize.set(2048, 2048);
    sun.shadow.camera.left = -120;
    sun.shadow.camera.right = 120;
    sun.shadow.camera.top = 120;
    sun.shadow.camera.bottom = -120;
    scene.add(sun);
    ground = new THREE.Mesh(
      new THREE.PlaneGeometry(1, 1),
      new THREE.MeshStandardMaterial({
        color: 0x153847,
        roughness: 0.92,
        metalness: 0.08,
      }),
    );
    ground.rotation.x = -Math.PI / 2;
    ground.receiveShadow = true;
    scene.add(ground);
    const grid = new THREE.GridHelper(180, 18, 0x315e6a, 0x244350);
    grid.position.y = 0.05;
    scene.add(grid);
    observer = new ResizeObserver(resize);
    observer.observe(container.value);
    resize();
    build();
    animate();
  } catch {
    unavailable.value = true;
  }
});

watch(
  () => [props.buildings, props.selectedKey, props.overlayMode, props.buildingOverlays, props.hasFacilityFilter],
  build,
  { deep: true },
);
onBeforeUnmount(() => {
  cancelAnimationFrame(frame);
  observer?.disconnect();
  if (scene) disposeMeshes();
  ground?.geometry.dispose();
  (ground?.material as THREE.Material | undefined)?.dispose();
  renderer?.dispose();
  renderer?.domElement.remove();
});
</script>

<template>
  <div
    ref="container"
    class="campus-canvas"
    aria-label="可点选的园区三维示意场景"
    @pointerdown="onPointerDown"
    @pointerup="onPointerUp"
  >
    <div v-if="unavailable" class="canvas-fallback">
      当前浏览器无法显示三维场景，可使用楼栋列表查看数据。
    </div>
  </div>
</template>
