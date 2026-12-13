<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import { GLTFLoader } from "three/addons/loaders/GLTFLoader.js";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { buildingFromObject, createModelComposition, disposeModelResources, markBoundNodes,
  type ModelComposition } from "@fe/scene3d";
import type { PublishedModel } from "./api";
import { RISK_META, prefersReducedMotion, type BuildingOverlayState, type OverlayMode } from "./displayState";

const props = defineProps<{
  model: PublishedModel;
  selectedKey: string | null;
  overlayMode?: OverlayMode;
  buildingOverlays?: Record<string, BuildingOverlayState>;
  hasFacilityFilter?: boolean;
}>();
const emit = defineEmits<{ select: [key: string] }>();
const host = ref<HTMLElement | null>(null);
const loading = ref(true);
const error = ref("");
let renderer: THREE.WebGLRenderer | undefined;
let camera: THREE.PerspectiveCamera | undefined;
let controls: OrbitControls | undefined;
let scene: THREE.Scene | undefined;
let content: ModelComposition | undefined;
let modelRoot: THREE.Group | undefined;
let observer: ResizeObserver | undefined;
let frame = 0;
let sequence = 0;
let span = 50;
let pointerDown: { x: number; y: number } | null = null;
let flyLookAt: THREE.Vector3 | null = null;
let flyCameraPos: THREE.Vector3 | null = null;
const pointer = new THREE.Vector2();
const raycaster = new THREE.Raycaster();
function clearContent() {
  content?.dispose();
  content = undefined;
  if (modelRoot) disposeModelResources(modelRoot);
  modelRoot = undefined;
}

function applyOverlays() {
  if (!content) return;
  content.select(props.selectedKey);
  for (const [building, marker] of content.markers) {
    const active = building === props.selectedKey;
    const overlay = props.buildingOverlays?.[building];
    const dimmed = Boolean(props.hasFacilityFilter && overlay && !overlay.matchesFacility);
    const mat = marker.material as THREE.MeshStandardMaterial;
    let color = active ? 0xffac63 : 0x47cbd0;
    if (props.overlayMode === "risk" && overlay) {
      color = RISK_META[overlay.riskLevel].hex;
    } else if (props.overlayMode === "inspection" && overlay) {
      color = overlay.hasPendingInspection ? 0xf0a464 : 0x3b5866;
    }
    mat.color.setHex(color);
    mat.emissive.setHex(active ? 0x573014 : 0x174a4a);
    mat.transparent = dimmed || (props.overlayMode === "inspection" && !overlay?.hasPendingInspection && !active);
    mat.opacity = dimmed ? 0.24 : (mat.transparent ? 0.52 : 1);
    marker.scale.setScalar(active ? 1.32 : (dimmed ? 0.78 : 1));
    const label = marker.children[0];
    if (label instanceof THREE.Sprite) {
      label.material.opacity = dimmed ? 0.3 : 1;
    }
  }
}

function focus(key: string | null) {
  if (!camera || !controls) return;
  const binding = props.model.bindings.find((item) => item.building === key);
  let nextLookAt: THREE.Vector3 | null = null;
  let nextCamPos: THREE.Vector3 | null = null;
  if (binding) {
    nextLookAt = new THREE.Vector3(binding.x, binding.y, binding.z);
    nextCamPos = nextLookAt.clone().add(new THREE.Vector3(span * 0.45, span * 0.35, span * 0.5));
  } else if (content) {
    nextLookAt = content.bounds.getCenter(new THREE.Vector3());
    nextCamPos = nextLookAt.clone().add(new THREE.Vector3(span * 0.9, span * 0.75, span));
  }
  if (nextLookAt && nextCamPos) {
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
  }
  applyOverlays();
}

async function load() {
  if (!scene || !camera || !controls) return;
  const turn = ++sequence;
  loading.value = true;
  error.value = "";
  try {
    const response = await fetch(props.model.modelUrl, { cache: "no-store" });
    if (!response.ok) throw new Error(`模型读取失败 (${response.status})`);
    const gltf = await new GLTFLoader().parseAsync(await response.arrayBuffer(), "");
    if (turn !== sequence) { disposeModelResources(gltf.scene); return; }
    clearContent();
    modelRoot = gltf.scene;
    if (props.model.sceneType === "campus") {
      const nodes = new Map<number, THREE.Object3D>();
      for (const binding of props.model.bindings) {
        if (binding.nodeIndex === null) continue;
        const node = await gltf.parser.getDependency("node", binding.nodeIndex) as THREE.Object3D | null;
        if (turn !== sequence) return;
        if (node) nodes.set(binding.nodeIndex, node);
      }
      markBoundNodes(nodes, props.model.bindings);
    }
    content = createModelComposition(modelRoot, props.model.sceneType, props.model.bindings, props.selectedKey);
    scene.add(content.group);
    span = content.span;
    camera.near = Math.max(0.01, span / 10_000);
    camera.far = Math.max(1000, span * 100);
    camera.updateProjectionMatrix();
    controls.maxDistance = span * 10;
    focus(props.selectedKey);
  } catch (cause) {
    if (turn === sequence) error.value = cause instanceof Error ? cause.message : "模型加载失败";
  } finally { if (turn === sequence) loading.value = false; }
}

function resize() {
  if (!host.value || !renderer || !camera) return;
  const width = host.value.clientWidth, height = host.value.clientHeight;
  if (width < 1 || height < 1) return;
  renderer.setSize(width, height, false);
  camera.aspect = width / height;
  camera.updateProjectionMatrix();
}

function animate() {
  frame = requestAnimationFrame(animate);
  if (flyLookAt && flyCameraPos && camera && controls) {
    controls.target.lerp(flyLookAt, 0.085);
    camera.position.lerp(flyCameraPos, 0.085);
    if (camera.position.distanceTo(flyCameraPos) < 0.08 && controls.target.distanceTo(flyLookAt) < 0.08) {
      controls.target.copy(flyLookAt);
      camera.position.copy(flyCameraPos);
      flyLookAt = null;
      flyCameraPos = null;
    }
  }
  controls?.update();
  if (scene && camera) renderer?.render(scene, camera);
}

function onPointerDown(event: PointerEvent) {
  flyLookAt = null;
  flyCameraPos = null;
  pointerDown = { x: event.clientX, y: event.clientY };
}
function onPointerUp(event: PointerEvent) {
  const start = pointerDown;
  pointerDown = null;
  if (!start || !renderer || !camera || !content) return;
  if (Math.hypot(event.clientX - start.x, event.clientY - start.y) > 8) return;
  const rect = renderer.domElement.getBoundingClientRect();
  pointer.set((event.clientX - rect.left) / rect.width * 2 - 1,
    -(event.clientY - rect.top) / rect.height * 2 + 1);
  raycaster.setFromCamera(pointer, camera);
  for (const hit of raycaster.intersectObject(content.group, true)) {
    const building = buildingFromObject(hit.object);
    if (building) { emit("select", building); return; }
  }
}

onMounted(() => {
  if (!host.value) return;
  try {
    renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    host.value.append(renderer.domElement);
    scene = new THREE.Scene();
    scene.background = new THREE.Color(0x081b29);
    scene.add(new THREE.HemisphereLight(0xffffff, 0x355266, 2.5));
    const sun = new THREE.DirectionalLight(0xffe1ba, 3);
    sun.position.set(-30, 60, 40);
    scene.add(sun);
    camera = new THREE.PerspectiveCamera(45, 1, 0.1, 5000);
    camera.position.set(50, 40, 60);
    controls = new OrbitControls(camera, renderer.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.08;
    observer = new ResizeObserver(resize);
    observer.observe(host.value);
    resize(); animate(); void load();
  } catch (cause) { error.value = cause instanceof Error ? cause.message : "当前浏览器无法显示三维模型"; loading.value = false; }
});
watch(() => props.model.modelUrl, () => { void load(); });
watch(() => props.selectedKey, focus);
watch(() => [props.overlayMode, props.buildingOverlays, props.hasFacilityFilter], applyOverlays, { deep: true });
onBeforeUnmount(() => {
  sequence++;
  cancelAnimationFrame(frame);
  observer?.disconnect();
  controls?.dispose();
  clearContent();
  renderer?.dispose();
  renderer?.domElement.remove();
});
</script>

<template>
  <div ref="host" class="published-canvas" aria-label="可点选的已发布园区三维模型"
    @pointerdown="onPointerDown" @pointerup="onPointerUp">
    <div v-if="loading" class="overlay" role="status">正在加载已发布的三维模型…</div>
    <div v-else-if="error" class="overlay error" role="alert">{{ error }}。仍可使用楼栋列表查看公开数据。</div>
  </div>
</template>

<style scoped>
.published-canvas { position: relative; width: 100%; height: 100%; min-height: 360px; }
.overlay { position: absolute; inset: 0; display: grid; place-items: center; padding: 20px; color: #f5e2ce; background: #081b29e6; text-align: center; }
.overlay.error { color: #ffcabd; }
</style>
