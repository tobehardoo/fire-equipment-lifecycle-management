<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import { GLTFLoader } from "three/addons/loaders/GLTFLoader.js";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { disposeModelResources } from "@fe/scene3d";
import type { MarkerRiskStatus, MarkerStatus, SceneFloor } from "./api";

const props = defineProps<{
  floor: SceneFloor;
  statuses: MarkerStatus[];
  selectedLocationId: number | null;
  facilityFilter?: string[];
}>();

const emit = defineEmits<{
  selectMarker: [locationId: number];
}>();

const STATUS_COLORS: Record<MarkerRiskStatus, { hex: number; css: string; label: string }> = {
  normal: { hex: 0x16a34a, css: "#16a34a", label: "正常" },
  dueSoon: { hex: 0xd97706, css: "#d97706", label: "临期" },
  overdue: { hex: 0xdc2626, css: "#dc2626", label: "超期" },
  abnormal: { hex: 0x7c3aed, css: "#7c3aed", label: "异常" },
};

const host = ref<HTMLElement | null>(null);
const loading = ref(false);
const modelError = ref("");
let renderer: THREE.WebGLRenderer | undefined;
let scene: THREE.Scene | undefined;
let camera: THREE.PerspectiveCamera | undefined;
let controls: OrbitControls | undefined;
let observer: ResizeObserver | undefined;
let modelRoot: THREE.Group | undefined;
let markerGroup: THREE.Group | undefined;
let frame = 0;
let sequence = 0;
let span = 20;
let pointerDown: { x: number; y: number } | null = null;
const raycaster = new THREE.Raycaster();
const pointer = new THREE.Vector2();

const statusByLocation = computed(() => new Map(props.statuses.map((item) => [item.locationId, item])));
const visibleMarkers = computed(() => {
  const active = props.facilityFilter ?? [];
  if (active.length === 0) return props.floor.markers;
  return props.floor.markers.filter((marker) => {
    const categories = statusByLocation.value.get(marker.locationId)?.facilityCategories ?? [];
    return categories.some((code) => active.includes(code));
  });
});
const showSchematic = computed(() => !props.floor.modelUrl || Boolean(modelError.value));

function markerColor(locationId: number) {
  const state = statusByLocation.value.get(locationId)?.status ?? "normal";
  return STATUS_COLORS[state];
}

function clearModel() {
  if (modelRoot) {
    modelRoot.parent?.remove(modelRoot);
    disposeModelResources(modelRoot);
    modelRoot = undefined;
  }
}

function clearMarkers() {
  if (markerGroup) {
    markerGroup.parent?.remove(markerGroup);
    disposeModelResources(markerGroup);
    markerGroup = undefined;
  }
}

function rebuildMarkers() {
  if (!scene) return;
  clearMarkers();
  const group = new THREE.Group();
  const radius = Math.max(0.28, span * 0.028);
  const geometry = new THREE.SphereGeometry(radius, 16, 12);
  for (const marker of visibleMarkers.value) {
    const color = markerColor(marker.locationId).hex;
    const selected = marker.locationId === props.selectedLocationId;
    const material = new THREE.MeshStandardMaterial({
      color,
      emissive: color,
      emissiveIntensity: selected ? 0.55 : 0.2,
    });
    const mesh = new THREE.Mesh(geometry, material);
    mesh.position.set(marker.x, marker.y + radius, marker.z);
    if (selected) mesh.scale.setScalar(1.35);
    mesh.userData.locationId = marker.locationId;
    group.add(mesh);
  }
  markerGroup = group;
  scene.add(group);
}

function frameScene() {
  if (!camera || !controls || !modelRoot) return;
  const box = new THREE.Box3().setFromObject(modelRoot);
  const center = new THREE.Vector3();
  const size = new THREE.Vector3();
  box.getCenter(center);
  box.getSize(size);
  span = Math.max(4, size.x, size.y, size.z);
  camera.position.set(center.x + span * 0.85, center.y + span * 0.95, center.z + span * 0.85);
  controls.target.copy(center);
  controls.update();
}

async function loadModel() {
  const url = props.floor.modelUrl;
  if (!url) {
    clearModel();
    modelError.value = "";
    loading.value = false;
    return;
  }
  const currentSeq = ++sequence;
  loading.value = true;
  modelError.value = "";
  clearModel();
  try {
    const response = await fetch(url, { cache: "no-store" });
    if (!response.ok) throw new Error(`楼层模型不可用 (${response.status})`);
    const buffer = await response.arrayBuffer();
    if (currentSeq !== sequence) return;
    const loader = new GLTFLoader();
    const gltf = await loader.parseAsync(buffer, "");
    if (currentSeq !== sequence) {
      disposeModelResources(gltf.scene);
      return;
    }
    modelRoot = gltf.scene;
    scene?.add(modelRoot);
    frameScene();
    rebuildMarkers();
  } catch (cause) {
    if (currentSeq === sequence) {
      modelError.value = cause instanceof Error ? cause.message : "楼层三维模型加载失败，已切换平面视图";
    }
  } finally {
    if (currentSeq === sequence) loading.value = false;
  }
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
    scene = new THREE.Scene();
    scene.background = new THREE.Color(0x0f172a);
    scene.add(new THREE.AmbientLight(0xffffff, 1.1));
    const keyLight = new THREE.DirectionalLight(0xffffff, 1.25);
    keyLight.position.set(16, 28, 18);
    scene.add(keyLight);
    scene.add(new THREE.GridHelper(40, 20, 0x334155, 0x1e293b));
    camera = new THREE.PerspectiveCamera(45, (container.clientWidth || 640) / (container.clientHeight || 360), 0.1, 2000);
    controls = new OrbitControls(camera, instance.domElement);
    controls.enableDamping = true;
    observer = new ResizeObserver(() => {
      if (!renderer || !camera || !host.value) return;
      const w = host.value.clientWidth || 640;
      const h = host.value.clientHeight || 360;
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
    });
    observer.observe(container);

    const dom = instance.domElement;
    dom.addEventListener("pointerdown", (e) => { pointerDown = { x: e.clientX, y: e.clientY }; });
    dom.addEventListener("pointerup", (e) => {
      if (!pointerDown || Math.hypot(e.clientX - pointerDown.x, e.clientY - pointerDown.y) > 5) return;
      if (!camera || !markerGroup) return;
      const rect = dom.getBoundingClientRect();
      pointer.x = ((e.clientX - rect.left) / rect.width) * 2 - 1;
      pointer.y = -((e.clientY - rect.top) / rect.height) * 2 + 1;
      raycaster.setFromCamera(pointer, camera);
      const hits = raycaster.intersectObjects(markerGroup.children, false);
      const hitId = hits[0]?.object?.userData?.locationId as number | undefined;
      if (typeof hitId === "number") emit("selectMarker", hitId);
    });

    const tick = () => {
      frame = requestAnimationFrame(tick);
      controls?.update();
      if (renderer && scene && camera) renderer.render(scene, camera);
    };
    tick();
  } catch {
    modelError.value = "三维渲染不可用，已切换平面点位视图";
  }
}

function toSvgCoord(value: number) {
  return Math.max(8, Math.min(92, 50 + (value / 40) * 100));
}

onMounted(() => {
  if (props.floor.modelUrl) setupThree();
  void loadModel();
});

watch(() => props.floor.modelUrl, (next) => {
  if (next && !renderer) setupThree();
  void loadModel();
});
watch(() => [props.floor.markers, props.statuses, props.selectedLocationId, props.facilityFilter], rebuildMarkers, { deep: true });

onBeforeUnmount(() => {
  cancelAnimationFrame(frame);
  observer?.disconnect();
  clearModel();
  clearMarkers();
  controls?.dispose();
  renderer?.dispose();
});
</script>

<template>
  <div class="floor-stage">
    <p v-if="loading" class="floor-status" role="status">正在加载楼层模型…</p>
    <p v-if="modelError" class="floor-status" role="status">{{ modelError }}</p>
    <div v-show="!showSchematic" ref="host" class="floor-canvas" />
    <svg v-if="showSchematic" viewBox="0 0 100 100" class="floor-schematic" role="img"
      :aria-label="`${floor.building} ${floor.label || floor.floor} 平面点位图`">
      <rect x="2" y="2" width="96" height="96" rx="4" fill="#0f172a" stroke="#334155" stroke-width="0.8" />
      <line x1="2" y1="50" x2="98" y2="50" stroke="#1e293b" stroke-width="0.5" stroke-dasharray="2 2" />
      <line x1="50" y1="2" x2="50" y2="98" stroke="#1e293b" stroke-width="0.5" stroke-dasharray="2 2" />
      <g v-for="marker in visibleMarkers" :key="marker.locationId" style="cursor: pointer"
        @click="emit('selectMarker', marker.locationId)">
        <circle :cx="toSvgCoord(marker.x)" :cy="toSvgCoord(marker.z)"
          :r="marker.locationId === selectedLocationId ? 4 : 3"
          :fill="markerColor(marker.locationId).css"
          stroke="#ffffff" stroke-width="0.7" />
        <text :x="toSvgCoord(marker.x)" :y="toSvgCoord(marker.z) - 5" text-anchor="middle"
          font-size="3.2" fill="#e2e8f0">
          {{ marker.label }}
        </text>
      </g>
    </svg>
  </div>
</template>

<style scoped>
.floor-stage { position: relative; width: 100%; height: 100%; min-height: 280px; }
.floor-canvas { width: 100%; height: 100%; min-height: 280px; }
.floor-schematic { width: 100%; height: 100%; min-height: 280px; display: block; }
.floor-status { margin: 8px 12px; font-size: 13px; color: #cbd5e1; }
</style>
