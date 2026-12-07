<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import { GLTFLoader } from "three/addons/loaders/GLTFLoader.js";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { disposeModelResources } from "@fe/scene3d";
import { fetchSceneModelFile } from "../api/sceneModels";
import type { FloorMarker, LocationOption } from "../api/sceneComposition";

const props = defineProps<{
  building: string;
  floor: string;
  assetId: number | null;
  markers: FloorMarker[];
  locations: LocationOption[];
  selectedLocationId: number | null;
}>();

const emit = defineEmits<{
  selectMarker: [locationId: number];
  placeMarker: [locationId: number, point: { x: number; y: number; z: number }];
}>();

const host = ref<HTMLElement | null>(null);
const loading = ref(false);
const webglError = ref("");
const placeMode = ref(false);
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
const ground = new THREE.Plane(new THREE.Vector3(0, 1, 0), 0);

const locationMap = computed(() => new Map(props.locations.map((loc) => [loc.id, loc])));
const showSchematic = computed(() => props.assetId === null || Boolean(webglError.value));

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
  const radius = Math.max(0.25, span * 0.025);
  const geometry = new THREE.SphereGeometry(radius, 16, 12);
  for (const marker of props.markers) {
    const selected = marker.locationId === props.selectedLocationId;
    const material = new THREE.MeshStandardMaterial({
      color: selected ? 0xc2410c : 0x0f766e,
      emissive: selected ? 0x431407 : 0x042f2e,
    });
    const mesh = new THREE.Mesh(geometry, material);
    mesh.position.set(marker.x, marker.y + radius, marker.z);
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

async function loadFloorModel() {
  if (props.assetId === null) {
    clearModel();
    webglError.value = "";
    loading.value = false;
    return;
  }
  const currentSeq = ++sequence;
  loading.value = true;
  webglError.value = "";
  clearModel();
  try {
    const blob = await fetchSceneModelFile(props.assetId);
    const buffer = await blob.arrayBuffer();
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
      webglError.value = cause instanceof Error ? cause.message : "楼层模型加载失败，已切换平面视图";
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
    instance.setSize(container.clientWidth || 480, container.clientHeight || 280);
    container.innerHTML = "";
    container.appendChild(instance.domElement);
    renderer = instance;
    scene = new THREE.Scene();
    scene.background = new THREE.Color(0xf8fafc);
    scene.add(new THREE.AmbientLight(0xffffff, 1.1));
    const keyLight = new THREE.DirectionalLight(0xffffff, 1.2);
    keyLight.position.set(16, 28, 18);
    scene.add(keyLight);
    scene.add(new THREE.GridHelper(40, 20, 0xcbd5e1, 0xe2e8f0));
    camera = new THREE.PerspectiveCamera(45, (container.clientWidth || 480) / (container.clientHeight || 280), 0.1, 2000);
    controls = new OrbitControls(camera, instance.domElement);
    controls.enableDamping = true;
    observer = new ResizeObserver(() => {
      if (!renderer || !camera || !host.value) return;
      const w = host.value.clientWidth || 480;
      const h = host.value.clientHeight || 280;
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
    });
    observer.observe(container);

    const dom = instance.domElement;
    dom.addEventListener("pointerdown", (e) => { pointerDown = { x: e.clientX, y: e.clientY }; });
    dom.addEventListener("pointerup", (e) => {
      if (!pointerDown || Math.hypot(e.clientX - pointerDown.x, e.clientY - pointerDown.y) > 5) return;
      if (!camera || !renderer) return;
      const rect = dom.getBoundingClientRect();
      pointer.x = ((e.clientX - rect.left) / rect.width) * 2 - 1;
      pointer.y = -((e.clientY - rect.top) / rect.height) * 2 + 1;
      raycaster.setFromCamera(pointer, camera);
      if (markerGroup) {
        const hits = raycaster.intersectObjects(markerGroup.children, false);
        const hitId = hits[0]?.object?.userData?.locationId as number | undefined;
        if (typeof hitId === "number") {
          emit("selectMarker", hitId);
          return;
        }
      }
      if (placeMode.value && props.selectedLocationId !== null) {
        const hits = modelRoot ? raycaster.intersectObject(modelRoot, true) : [];
        const point = hits[0]?.point ?? raycaster.ray.intersectPlane(ground, new THREE.Vector3());
        if (point) {
          emit("placeMarker", props.selectedLocationId, {
            x: Number(point.x.toFixed(2)),
            y: Number(point.y.toFixed(2)),
            z: Number(point.z.toFixed(2)),
          });
        }
      }
    });

    const tick = () => {
      frame = requestAnimationFrame(tick);
      controls?.update();
      if (renderer && scene && camera) renderer.render(scene, camera);
    };
    tick();
  } catch {
    webglError.value = "当前环境不支持 WebGL，已切换 2.5D 平面视图";
  }
}

function handleSchematicClick(event: MouseEvent) {
  if (!placeMode.value || props.selectedLocationId === null) return;
  const svg = event.currentTarget as SVGSVGElement;
  const rect = svg.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  const nx = (event.clientX - rect.left) / rect.width;
  const nz = (event.clientY - rect.top) / rect.height;
  const x = Number(((nx - 0.5) * 40).toFixed(2));
  const z = Number(((nz - 0.5) * 40).toFixed(2));
  emit("placeMarker", props.selectedLocationId, { x, y: 0, z });
}

function toSvgCoord(value: number) {
  return Math.max(6, Math.min(94, 50 + (value / 40) * 100));
}

onMounted(() => {
  if (props.assetId !== null) setupThree();
  void loadFloorModel();
});

watch(() => props.assetId, (next) => {
  if (next !== null && !renderer) setupThree();
  void loadFloorModel();
});
watch(() => [props.markers, props.selectedLocationId], rebuildMarkers, { deep: true });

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
  <div class="floor-preview">
    <div class="toolbar">
      <span>{{ building }} · {{ floor }}（{{ assetId ? "3D 楼层模型" : "2.5D 平面底图" }}）</span>
      <button type="button" :class="{ active: placeMode }" :disabled="selectedLocationId === null"
        @click="placeMode = !placeMode">
        {{ placeMode ? "点击画布放置中（点击关闭）" : "在画布上放置选中点位" }}
      </button>
    </div>
    <p v-if="loading" role="status" class="hint">正在加载楼层模型…</p>
    <p v-if="webglError" class="hint">{{ webglError }}</p>
    <div v-show="!showSchematic" ref="host" class="canvas-box" />
    <svg v-if="showSchematic" viewBox="0 0 100 100" class="schematic" role="img"
      :aria-label="`${building} ${floor} 平面点位图`" @click="handleSchematicClick">
      <rect x="2" y="2" width="96" height="96" rx="4" fill="#f8fafc" stroke="#cbd5e1" stroke-width="0.8" />
      <line x1="2" y1="50" x2="98" y2="50" stroke="#e2e8f0" stroke-width="0.5" stroke-dasharray="2 2" />
      <line x1="50" y1="2" x2="50" y2="98" stroke="#e2e8f0" stroke-width="0.5" stroke-dasharray="2 2" />
      <g v-for="marker in markers" :key="marker.locationId" style="cursor: pointer"
        @click.stop="emit('selectMarker', marker.locationId)">
        <circle :cx="toSvgCoord(marker.x)" :cy="toSvgCoord(marker.z)" r="3.2"
          :fill="marker.locationId === selectedLocationId ? '#c2410c' : '#0f766e'" />
        <text :x="toSvgCoord(marker.x)" :y="toSvgCoord(marker.z) - 4.5" text-anchor="middle"
          font-size="3.4" fill="#0f172a">
          {{ locationMap.get(marker.locationId)?.name ?? `#${marker.locationId}` }}
        </text>
      </g>
    </svg>
  </div>
</template>

<style scoped>
.floor-preview { display: grid; gap: 8px; padding: 10px; border: 1px solid var(--color-line); border-radius: var(--radius-sm); background: var(--color-surface); }
.toolbar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; font-size: var(--text-sm); }
.toolbar button.active { border-color: var(--color-brand); background: var(--color-brand); color: white; }
.canvas-box { width: 100%; height: 260px; border-radius: var(--radius-sm); overflow: hidden; }
.schematic { width: 100%; max-height: 260px; border-radius: var(--radius-sm); }
.hint { margin: 0; font-size: var(--text-sm); color: var(--color-ink-3); }
</style>
