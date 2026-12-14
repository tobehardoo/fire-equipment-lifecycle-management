<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import type { SceneBuilding } from "./api";
import { RISK_META, prefersReducedMotion, type BuildingOverlayState, type OverlayMode } from "./displayState";
import { bindWebGLContextRecovery, createSpriteLabel } from "./sceneUtils";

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
const contextLost = ref(false);
const hovering = ref(false);

let renderer: THREE.WebGLRenderer | undefined;
let scene: THREE.Scene | undefined;
let camera: THREE.PerspectiveCamera | undefined;
let controls: OrbitControls | undefined;
let ground: THREE.Mesh | undefined;
let grid: THREE.GridHelper | undefined;
let frame = 0;
let needsRender = true;
let lastHoverCheck = 0;
let observer: ResizeObserver | undefined;
let unbindContext: (() => void) | undefined;

interface BuildingEntry {
  key: string;
  mesh: THREE.Mesh;
  edge: THREE.LineSegments;
  label: THREE.Sprite;
}
let entries: BuildingEntry[] = [];
let meshes: THREE.Mesh[] = [];

let flyLookAt: THREE.Vector3 | null = null;
let flyCameraPos: THREE.Vector3 | null = null;
let pointerDown: { x: number; y: number } | undefined;
const raycaster = new THREE.Raycaster();
const pointer = new THREE.Vector2();

function disposeMeshes() {
  if (!scene) return;
  for (const entry of entries) {
    scene.remove(entry.mesh);
    entry.mesh.traverse((object) => {
      if (object instanceof THREE.Mesh || object instanceof THREE.LineSegments) {
        object.geometry.dispose();
        (object.material as THREE.Material).dispose();
      } else if (object instanceof THREE.Sprite) {
        object.material.map?.dispose();
        object.material.dispose();
      }
    });
  }
  entries = [];
  meshes = [];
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

function updateAppearances() {
  for (const entry of entries) {
    const selected = entry.key === props.selectedKey;
    const style = appearanceFor(entry.key, selected);
    const mat = entry.mesh.material as THREE.MeshStandardMaterial;
    mat.color.setHex(style.color);
    mat.emissive.setHex(style.emissive);
    mat.transparent = style.transparent;
    mat.opacity = style.opacity;
    mat.needsUpdate = true;

    const edgeMat = entry.edge.material as THREE.LineBasicMaterial;
    edgeMat.color.setHex(style.edge);
    edgeMat.opacity = style.transparent ? style.opacity : 0.65;
    entry.label.material.opacity = style.transparent ? Math.max(0.35, style.opacity) : 1;
  }
  needsRender = true;
}

function build() {
  if (!scene || !ground) return;
  disposeMeshes();
  for (const item of props.buildings) {
    const geometry = new THREE.BoxGeometry(item.width, item.height, item.depth);
    const material = new THREE.MeshStandardMaterial({
      color: 0x91adbc,
      metalness: 0.35,
      roughness: 0.5,
      emissive: 0x122b3a,
    });
    const mesh = new THREE.Mesh(geometry, material);
    mesh.position.set(item.x, item.height / 2, item.z);
    mesh.userData.key = item.key;
    mesh.castShadow = true;
    mesh.receiveShadow = true;
    scene.add(mesh);

    const edge = new THREE.LineSegments(
      new THREE.EdgesGeometry(geometry),
      new THREE.LineBasicMaterial({ color: 0x57768a, transparent: true, opacity: 0.65 }),
    );
    mesh.add(edge);

    const label = createSpriteLabel(item.label, "#e9a16d", 16, 4);
    label.position.y = item.height / 2 + 2.5;
    mesh.add(label);

    entries.push({ key: item.key, mesh, edge, label });
    meshes.push(mesh);
  }
  const count = props.buildings.length;
  const extent = Math.max(1, Math.ceil(Math.sqrt(count))) * 18;
  ground.scale.set(Math.max(80, extent + 30), Math.max(80, extent + 30), 1);
  updateAppearances();
  focus(props.selectedKey);
}

function moveCameraTo(nextLookAt: THREE.Vector3, nextCamPos: THREE.Vector3) {
  if (!camera || !controls) return;
  if (prefersReducedMotion()) {
    flyLookAt = null;
    flyCameraPos = null;
    controls.target.copy(nextLookAt);
    camera.position.copy(nextCamPos);
    controls.update();
  } else {
    flyLookAt = nextLookAt;
    flyCameraPos = nextCamPos;
  }
  needsRender = true;
}

function focus(key: string | null) {
  const item = props.buildings.find((building) => building.key === key);
  if (item) {
    moveCameraTo(
      new THREE.Vector3(item.x, item.height / 2, item.z),
      new THREE.Vector3(item.x + 24, Math.max(25, item.height + 17), item.z + 27),
    );
  } else {
    const distance = Math.max(50, Math.ceil(Math.sqrt(Math.max(1, props.buildings.length))) * 23);
    moveCameraTo(
      new THREE.Vector3(0, 0, 0),
      new THREE.Vector3(distance, distance * 0.9, distance * 1.12),
    );
  }
}

function zoomBy(factor: number) {
  if (!camera || !controls) return;
  flyLookAt = null;
  flyCameraPos = null;
  const offset = camera.position.clone().sub(controls.target).multiplyScalar(factor);
  const length = THREE.MathUtils.clamp(offset.length(), 14, 280);
  offset.setLength(length);
  camera.position.copy(controls.target).add(offset);
  controls.update();
  needsRender = true;
}

function setTopView() {
  if (!controls) return;
  const distance = Math.max(60, Math.ceil(Math.sqrt(Math.max(1, props.buildings.length))) * 26);
  const center = controls.target.clone();
  moveCameraTo(center, new THREE.Vector3(center.x, distance * 1.4, center.z + 0.5));
}

function resetView() {
  focus(props.selectedKey);
}

defineExpose({
  zoomIn: () => zoomBy(0.78),
  zoomOut: () => zoomBy(1.28),
  setTopView,
  resetView,
});

function resize() {
  if (!renderer || !camera || !container.value) return;
  const { width, height } = container.value.getBoundingClientRect();
  if (width < 1 || height < 1) return;
  renderer.setSize(width, height, false);
  camera.aspect = width / height;
  camera.updateProjectionMatrix();
  needsRender = true;
}

function animate() {
  frame = requestAnimationFrame(animate);
  if (flyLookAt && flyCameraPos && camera && controls) {
    controls.target.lerp(flyLookAt, 0.08);
    camera.position.lerp(flyCameraPos, 0.08);
    if (camera.position.distanceTo(flyCameraPos) < 0.08 && controls.target.distanceTo(flyLookAt) < 0.08) {
      controls.target.copy(flyLookAt);
      camera.position.copy(flyCameraPos);
      flyLookAt = null;
      flyCameraPos = null;
    }
    needsRender = true;
  }
  const dampingMoving = controls?.update() ?? false;
  if ((needsRender || dampingMoving) && scene && camera) {
    renderer?.render(scene, camera);
    needsRender = false;
  }
}

function raycastBuilding(event: PointerEvent): string | null {
  if (!renderer || !camera || !container.value || meshes.length === 0) return null;
  const rect = container.value.getBoundingClientRect();
  if (rect.width < 1 || rect.height < 1) return null;
  pointer.set(
    ((event.clientX - rect.left) / rect.width) * 2 - 1,
    -((event.clientY - rect.top) / rect.height) * 2 + 1,
  );
  raycaster.setFromCamera(pointer, camera);
  const hit = raycaster.intersectObjects(meshes, false)[0];
  return typeof hit?.object.userData.key === "string" ? hit.object.userData.key : null;
}

function onPointerDown(event: PointerEvent) {
  flyLookAt = null;
  flyCameraPos = null;
  pointerDown = { x: event.clientX, y: event.clientY };
}

function onPointerMove(event: PointerEvent) {
  if (event.buttons !== 0) {
    hovering.value = false;
    return;
  }
  const now = performance.now();
  if (now - lastHoverCheck < 70) return;
  lastHoverCheck = now;
  hovering.value = Boolean(raycastBuilding(event));
}

function onPointerUp(event: PointerEvent) {
  const start = pointerDown;
  pointerDown = undefined;
  if (!start) return;
  if (Math.hypot(event.clientX - start.x, event.clientY - start.y) > 8) return;
  const key = raycastBuilding(event);
  if (key) emit("select", key);
}

function initRenderer() {
  if (!container.value) return;
  unavailable.value = false;
  contextLost.value = false;
  try {
    renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    renderer.shadowMap.enabled = true;
    renderer.shadowMap.type = THREE.PCFShadowMap;
    container.value.append(renderer.domElement);
    unbindContext = bindWebGLContextRecovery(
      renderer.domElement,
      () => { contextLost.value = true; },
      () => { contextLost.value = false; resize(); },
    );
    scene = new THREE.Scene();
    scene.fog = new THREE.FogExp2(0x081b29, 0.005);
    camera = new THREE.PerspectiveCamera(42, 1, 0.1, 900);
    camera.position.set(48, 46, 54);
    controls = new OrbitControls(camera, renderer.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.08;
    controls.maxPolarAngle = Math.PI / 2 - 0.06;
    controls.minDistance = 14;
    controls.maxDistance = 320;
    controls.addEventListener("change", () => { needsRender = true; });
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
      new THREE.MeshStandardMaterial({ color: 0x153847, roughness: 0.92, metalness: 0.08 }),
    );
    ground.rotation.x = -Math.PI / 2;
    ground.receiveShadow = true;
    scene.add(ground);
    grid = new THREE.GridHelper(180, 18, 0x315e6a, 0x244350);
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
}

onMounted(initRenderer);

watch(() => props.buildings, build, { deep: true });
watch(() => props.selectedKey, (next) => {
  updateAppearances();
  focus(next);
});
watch(
  () => [props.overlayMode, props.buildingOverlays, props.hasFacilityFilter],
  updateAppearances,
  { deep: true },
);

onBeforeUnmount(() => {
  cancelAnimationFrame(frame);
  observer?.disconnect();
  unbindContext?.();
  disposeMeshes();
  grid?.geometry.dispose();
  (grid?.material as THREE.Material | undefined)?.dispose();
  ground?.geometry.dispose();
  (ground?.material as THREE.Material | undefined)?.dispose();
  controls?.dispose();
  renderer?.dispose();
  renderer?.domElement.remove();
});
</script>

<template>
  <div
    ref="container"
    class="campus-canvas"
    :class="{ hovering }"
    aria-label="可点选的园区三维示意场景"
    @pointerdown="onPointerDown"
    @pointermove="onPointerMove"
    @pointerup="onPointerUp"
  >
    <div v-if="unavailable || contextLost" class="canvas-fallback" role="alert">
      <div>
        <p>{{ contextLost ? "三维渲染上下文已断开，等待浏览器恢复或刷新重试。" : "当前浏览器无法显示三维场景，可使用两侧功能面板查看数据。" }}</p>
      </div>
    </div>
  </div>
</template>

<style scoped>
.campus-canvas.hovering {
  cursor: pointer;
}
</style>
