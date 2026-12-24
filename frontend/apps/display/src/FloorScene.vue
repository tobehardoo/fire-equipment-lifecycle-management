<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { disposeModelResources } from "@fe/scene3d";
import type { MarkerRiskStatus, MarkerStatus, SceneFloor } from "./api";
import { RISK_META, prefersReducedMotion } from "./displayState";
import {
  bindWebGLContextRecovery,
  computeNormalizedBounds,
  createGltfLoader,
  createSpriteLabel,
  fetchBinaryWithProgress,
} from "./sceneUtils";

const props = defineProps<{
  floor: SceneFloor;
  statuses: MarkerStatus[];
  selectedLocationId: number | null;
  facilityFilter?: string[];
}>();

const emit = defineEmits<{
  selectMarker: [locationId: number];
}>();

const STATUS_COLORS: Record<MarkerRiskStatus, { hex: number; css: string; label: string; badge: string }> = {
  normal: { hex: 0x16a34a, css: "#16a34a", label: "正常", badge: RISK_META.normal.badge },
  dueSoon: { hex: 0xd97706, css: "#d97706", label: "临期", badge: RISK_META.dueSoon.badge },
  overdue: { hex: 0xdc2626, css: "#dc2626", label: "超期", badge: RISK_META.overdue.badge },
  abnormal: { hex: 0x7c3aed, css: "#7c3aed", label: "异常", badge: RISK_META.abnormal.badge },
};

const host = ref<HTMLElement | null>(null);
const loading = ref(false);
const loadProgress = ref<number | null>(null);
const modelError = ref("");
const contextLost = ref(false);
const hovering = ref(false);
const hoveredLocationId = ref<number | null>(null);

let renderer: THREE.WebGLRenderer | undefined;
let scene: THREE.Scene | undefined;
let camera: THREE.PerspectiveCamera | undefined;
let controls: OrbitControls | undefined;
let grid: THREE.GridHelper | undefined;
let observer: ResizeObserver | undefined;
let unbindContext: (() => void) | undefined;
let unbindPointer: (() => void) | undefined;
let loadAbort: AbortController | undefined;
let modelRoot: THREE.Group | undefined;
let markerGroup: THREE.Group | undefined;
let frame = 0;
let sequence = 0;
let span = 20;
let needsRender = true;
let lastHoverCheck = 0;
let sceneCenter = new THREE.Vector3();
let pointerDown: { x: number; y: number } | null = null;
let flyLookAt: THREE.Vector3 | null = null;
let flyCameraPos: THREE.Vector3 | null = null;
const raycaster = new THREE.Raycaster();
const pointer = new THREE.Vector2();

interface MarkerEntry {
  locationId: number;
  status: MarkerRiskStatus;
  mesh: THREE.Mesh;
  label: THREE.Sprite;
}
let markerEntries: MarkerEntry[] = [];

const statusByLocation = computed(() => new Map(props.statuses.map((item) => [item.locationId, item])));
const visibleMarkers = computed(() => {
  const active = props.facilityFilter ?? [];
  if (active.length === 0) return props.floor.markers;
  return props.floor.markers.filter((marker) => {
    const categories = statusByLocation.value.get(marker.locationId)?.facilityCategories ?? [];
    return categories.some((code) => active.includes(code));
  });
});
const svgMapper = computed(() => computeNormalizedBounds(visibleMarkers.value));
const showSchematic = computed(() => !props.floor.modelUrl || Boolean(modelError.value) || contextLost.value);

function markerColor(locationId: number) {
  const state = statusByLocation.value.get(locationId)?.status ?? "normal";
  return { ...STATUS_COLORS[state], state };
}

function clearModel() {
  if (modelRoot) {
    modelRoot.parent?.remove(modelRoot);
    disposeModelResources(modelRoot);
    modelRoot = undefined;
  }
}

function clearMarkers() {
  markerEntries = [];
  if (markerGroup) {
    markerGroup.traverse((obj) => {
      if (obj instanceof THREE.Sprite) {
        obj.material.map?.dispose();
        obj.material.dispose();
      }
    });
    markerGroup.parent?.remove(markerGroup);
    disposeModelResources(markerGroup);
    markerGroup = undefined;
  }
}

function updateMarkerSelection() {
  for (const entry of markerEntries) {
    const selected = entry.locationId === props.selectedLocationId;
    const hovered = entry.locationId === hoveredLocationId.value;
    const mat = entry.mesh.material as THREE.MeshStandardMaterial;
    mat.emissiveIntensity = selected ? 0.68 : hovered ? 0.45 : 0.2;
    entry.mesh.scale.setScalar(selected ? 1.4 : hovered ? 1.2 : 1);
    // Show labels only for selected, hovered, overdue, or abnormal markers to prevent overlap
    const highRisk = entry.status === "abnormal" || entry.status === "overdue";
    entry.label.visible = selected || hovered || highRisk;
  }
  needsRender = true;
}

function buildMarkers() {
  if (!scene) return;
  clearMarkers();
  if (visibleMarkers.value.length === 0) return;
  const group = new THREE.Group();
  const radius = Math.max(0.28, span * 0.028);
  const labelW = Math.max(2.6, span * 0.22);
  const labelH = labelW * 0.25;
  const geometry = new THREE.SphereGeometry(radius, 16, 12);
  for (const marker of visibleMarkers.value) {
    const info = markerColor(marker.locationId);
    const material = new THREE.MeshStandardMaterial({
      color: info.hex,
      emissive: info.hex,
      emissiveIntensity: 0.2,
    });
    const mesh = new THREE.Mesh(geometry, material);
    mesh.position.set(marker.x, marker.y + radius, marker.z);
    mesh.userData.locationId = marker.locationId;

    const label = createSpriteLabel(`${info.badge} ${marker.label}`, info.css, labelW, labelH);
    label.position.y = radius * 2.2 + labelH * 0.5;
    label.userData.locationId = marker.locationId;
    mesh.add(label);

    markerEntries.push({ locationId: marker.locationId, status: info.state, mesh, label });
    group.add(mesh);
  }
  markerGroup = group;
  scene.add(group);
  updateMarkerSelection();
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

function focusMarker(locationId: number | null) {
  if (!camera || !controls || !locationId) return;
  const marker = visibleMarkers.value.find((item) => item.locationId === locationId);
  if (!marker) return;
  const look = new THREE.Vector3(marker.x, marker.y, marker.z);
  const dist = Math.max(4, span * 0.35);
  moveCameraTo(look, look.clone().add(new THREE.Vector3(dist, dist * 0.95, dist)));
}

function frameScene() {
  if (!camera || !controls || !modelRoot) return;
  const box = new THREE.Box3().setFromObject(modelRoot);
  const center = new THREE.Vector3();
  const size = new THREE.Vector3();
  box.getCenter(center);
  box.getSize(size);
  sceneCenter = center.clone();
  span = Math.max(4, size.x, size.y, size.z);
  moveCameraTo(center, new THREE.Vector3(center.x + span * 0.85, center.y + span * 0.95, center.z + span * 0.85));
}

function zoomBy(factor: number) {
  if (!camera || !controls) return;
  flyLookAt = null;
  flyCameraPos = null;
  const offset = camera.position.clone().sub(controls.target).multiplyScalar(factor);
  const length = THREE.MathUtils.clamp(offset.length(), Math.max(1.5, span * 0.15), span * 8);
  offset.setLength(length);
  camera.position.copy(controls.target).add(offset);
  controls.update();
  needsRender = true;
}

function setTopView() {
  if (!controls) return;
  const center = controls.target.clone();
  moveCameraTo(center, new THREE.Vector3(center.x, center.y + span * 1.4, center.z + 0.3));
}

function resetView() {
  if (modelRoot) frameScene();
  else moveCameraTo(sceneCenter, new THREE.Vector3(span * 0.85, span * 0.95, span * 0.85));
}

defineExpose({
  zoomIn: () => zoomBy(0.78),
  zoomOut: () => zoomBy(1.28),
  setTopView,
  resetView,
});

async function loadModel() {
  const url = props.floor.modelUrl;
  if (!url) {
    clearModel();
    modelError.value = "";
    loading.value = false;
    return;
  }
  const currentSeq = ++sequence;
  loadAbort?.abort();
  const abort = new AbortController();
  loadAbort = abort;
  loading.value = true;
  loadProgress.value = 0;
  modelError.value = "";
  clearModel();
  const gltfHandle = createGltfLoader();
  try {
    const buffer = await fetchBinaryWithProgress(url, (percent) => {
      if (currentSeq === sequence) loadProgress.value = percent;
    }, abort.signal);
    if (currentSeq !== sequence) return;
    const gltf = await gltfHandle.loader.parseAsync(buffer, "");
    if (currentSeq !== sequence) {
      disposeModelResources(gltf.scene);
      return;
    }
    modelRoot = gltf.scene;
    scene?.add(modelRoot);
    frameScene();
    buildMarkers();
  } catch (cause) {
    if (currentSeq === sequence) {
      modelError.value = cause instanceof Error ? cause.message : "楼层三维模型加载失败，已切换平面视图";
    }
  } finally {
    gltfHandle.dispose();
    if (currentSeq === sequence) loading.value = false;
  }
}

function raycastMarker(dom: HTMLCanvasElement, e: PointerEvent): number | null {
  if (!camera || !markerGroup) return null;
  const rect = dom.getBoundingClientRect();
  if (rect.width < 1 || rect.height < 1) return null;
  pointer.x = ((e.clientX - rect.left) / rect.width) * 2 - 1;
  pointer.y = -((e.clientY - rect.top) / rect.height) * 2 + 1;
  raycaster.setFromCamera(pointer, camera);
  const hits = raycaster.intersectObjects(markerGroup.children, true);
  const hitId = hits[0]?.object?.userData?.locationId as number | undefined;
  return typeof hitId === "number" ? hitId : null;
}

function setupThree() {
  const container = host.value;
  if (!container || renderer) return;
  try {
    const instance = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    instance.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    instance.setSize(container.clientWidth || 640, container.clientHeight || 360);
    container.innerHTML = "";
    container.appendChild(instance.domElement);
    renderer = instance;
    unbindContext = bindWebGLContextRecovery(
      instance.domElement,
      () => { contextLost.value = true; },
      () => { contextLost.value = false; needsRender = true; },
    );
    scene = new THREE.Scene();
    scene.background = new THREE.Color(0x0b1d28);
    scene.add(new THREE.AmbientLight(0xffffff, 1.15));
    const keyLight = new THREE.DirectionalLight(0xffffff, 1.3);
    keyLight.position.set(16, 28, 18);
    scene.add(keyLight);
    grid = new THREE.GridHelper(40, 20, 0x334155, 0x1e293b);
    scene.add(grid);
    camera = new THREE.PerspectiveCamera(45, (container.clientWidth || 640) / (container.clientHeight || 360), 0.1, 2000);
    controls = new OrbitControls(camera, instance.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.08;
    controls.maxPolarAngle = Math.PI / 2 - 0.04;
    controls.addEventListener("change", () => { needsRender = true; });
    observer = new ResizeObserver(() => {
      if (!renderer || !camera || !host.value) return;
      const w = host.value.clientWidth || 640;
      const h = host.value.clientHeight || 360;
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
      needsRender = true;
    });
    observer.observe(container);

    const dom = instance.domElement;
    const onPointerDown = (e: PointerEvent) => {
      flyLookAt = null;
      flyCameraPos = null;
      pointerDown = { x: e.clientX, y: e.clientY };
    };
    const onPointerMove = (e: PointerEvent) => {
      if (e.buttons !== 0) {
        hovering.value = false;
        return;
      }
      const now = performance.now();
      if (now - lastHoverCheck < 70) return;
      lastHoverCheck = now;
      const hitId = raycastMarker(dom, e);
      hovering.value = hitId !== null;
      if (hoveredLocationId.value !== hitId) {
        hoveredLocationId.value = hitId;
        updateMarkerSelection();
      }
    };
    const onPointerUp = (e: PointerEvent) => {
      if (!pointerDown || Math.hypot(e.clientX - pointerDown.x, e.clientY - pointerDown.y) > 5) return;
      const hitId = raycastMarker(dom, e);
      if (hitId !== null) emit("selectMarker", hitId);
    };
    dom.addEventListener("pointerdown", onPointerDown);
    dom.addEventListener("pointermove", onPointerMove);
    dom.addEventListener("pointerup", onPointerUp);
    unbindPointer = () => {
      dom.removeEventListener("pointerdown", onPointerDown);
      dom.removeEventListener("pointermove", onPointerMove);
      dom.removeEventListener("pointerup", onPointerUp);
    };

    const tick = () => {
      frame = requestAnimationFrame(tick);
      if (flyLookAt && flyCameraPos && camera && controls) {
        controls.target.lerp(flyLookAt, 0.085);
        camera.position.lerp(flyCameraPos, 0.085);
        if (camera.position.distanceTo(flyCameraPos) < 0.08 && controls.target.distanceTo(flyLookAt) < 0.08) {
          controls.target.copy(flyLookAt);
          camera.position.copy(flyCameraPos);
          flyLookAt = null;
          flyCameraPos = null;
        }
        needsRender = true;
      }
      const dampingMoving = controls?.update() ?? false;
      if ((needsRender || dampingMoving) && renderer && scene && camera) {
        renderer.render(scene, camera);
        needsRender = false;
      }
    };
    tick();
  } catch {
    modelError.value = "三维渲染不可用，已切换平面点位视图";
  }
}

onMounted(() => {
  if (props.floor.modelUrl) setupThree();
  void loadModel();
});

watch(() => props.floor.modelUrl, (next) => {
  if (next && !renderer) setupThree();
  void loadModel();
});
watch(() => [props.floor.markers, props.statuses, props.facilityFilter], buildMarkers, { deep: true });
watch(() => props.selectedLocationId, (next) => {
  updateMarkerSelection();
  if (!showSchematic.value && next !== null) focusMarker(next);
});

onBeforeUnmount(() => {
  sequence++;
  loadAbort?.abort();
  cancelAnimationFrame(frame);
  observer?.disconnect();
  unbindPointer?.();
  unbindContext?.();
  clearModel();
  clearMarkers();
  grid?.geometry.dispose();
  (grid?.material as THREE.Material | undefined)?.dispose();
  controls?.dispose();
  renderer?.dispose();
  renderer?.domElement.remove();
});
</script>

<template>
  <div class="floor-stage" :class="{ hovering }">
    <div v-if="loading" class="floor-status-banner" role="status">
      正在加载楼层模型… {{ loadProgress !== null ? `${loadProgress}%` : "" }}
    </div>
    <div v-else-if="modelError || contextLost" class="floor-status-banner warn" role="status">
      <span>{{ contextLost ? "三维渲染上下文已断开，已切换平面点位视图。" : modelError }}</span>
      <button v-if="floor.modelUrl" type="button" class="retry-inline" @click="loadModel">重试加载</button>
    </div>

    <div v-show="!showSchematic" ref="host" class="floor-canvas" />
    <svg
      v-if="showSchematic"
      viewBox="0 0 100 100"
      class="floor-schematic"
      role="img"
      :aria-label="`${floor.building} ${floor.label || floor.floor} 平面点位图`"
    >
      <rect x="2" y="2" width="96" height="96" rx="4" fill="#0b1d28" stroke="#284957" stroke-width="0.8" />
      <line x1="2" y1="50" x2="98" y2="50" stroke="#183444" stroke-width="0.5" stroke-dasharray="2 2" />
      <line x1="50" y1="2" x2="50" y2="98" stroke="#183444" stroke-width="0.5" stroke-dasharray="2 2" />
      <g
        v-for="marker in visibleMarkers"
        :key="marker.locationId"
        style="cursor: pointer"
        @click="emit('selectMarker', marker.locationId)"
      >
        <circle
          :cx="svgMapper.toX(marker.x)"
          :cy="svgMapper.toY(marker.z)"
          :r="marker.locationId === selectedLocationId ? 4.2 : 3.1"
          :fill="markerColor(marker.locationId).css"
          stroke="#ffffff"
          stroke-width="0.7"
        />
        <text
          :x="svgMapper.toX(marker.x)"
          :y="svgMapper.toY(marker.z) - 5.2"
          text-anchor="middle"
          font-size="3.1"
          fill="#edf5f4"
        >
          {{ marker.label }}
        </text>
      </g>
    </svg>
  </div>
</template>

<style scoped>
.floor-stage { position: relative; width: 100%; height: 100%; min-height: 280px; }
.floor-stage.hovering { cursor: pointer; }
.floor-canvas { width: 100%; height: 100%; min-height: 280px; }
.floor-schematic { width: 100%; height: 100%; min-height: 280px; display: block; }
.floor-status-banner {
  position: absolute;
  top: 12px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 12;
  display: inline-flex;
  align-items: center;
  gap: 10px;
  padding: 6px 14px;
  border-radius: 8px;
  border: 1px solid #3e6879;
  background: rgba(12, 37, 50, 0.9);
  color: #edf5f4;
  font-size: 12px;
}
.floor-status-banner.warn {
  border-color: #b68050;
  color: #ffd5b5;
}
.retry-inline {
  padding: 2px 8px;
  border-radius: 4px;
  border: 1px solid #f0a464;
  background: rgba(240, 164, 100, 0.16);
  color: #edf5f4;
  font-size: 11px;
  cursor: pointer;
}
</style>
