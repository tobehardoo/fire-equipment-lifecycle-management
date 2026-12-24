<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { RoomEnvironment } from "three/addons/environments/RoomEnvironment.js";
import {
  buildingFromObject,
  createModelComposition,
  disposeModelResources,
  markBoundNodes,
  type ModelComposition,
} from "@fe/scene3d";
import type { PublishedModel } from "./api";
import { RISK_META, prefersReducedMotion, type BuildingOverlayState, type OverlayMode } from "./displayState";
import { bindWebGLContextRecovery, createGltfLoader, fetchBinaryWithProgress } from "./sceneUtils";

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
const loadProgress = ref<number | null>(null);
const error = ref("");
const contextLost = ref(false);
const hovering = ref(false);

let renderer: THREE.WebGLRenderer | undefined;
let camera: THREE.PerspectiveCamera | undefined;
let controls: OrbitControls | undefined;
let scene: THREE.Scene | undefined;
let pmrem: THREE.PMREMGenerator | undefined;
let envTarget: THREE.WebGLRenderTarget | undefined;
let ground: THREE.Mesh | undefined;
let grid: THREE.GridHelper | undefined;
let content: ModelComposition | undefined;
let modelRoot: THREE.Group | undefined;
let observer: ResizeObserver | undefined;
let unbindContext: (() => void) | undefined;
let loadAbort: AbortController | undefined;
let frame = 0;
let sequence = 0;
let span = 50;
let needsRender = true;
let lastHoverCheck = 0;
let pointerDown: { x: number; y: number } | null = null;
let flyLookAt: THREE.Vector3 | null = null;
let flyCameraPos: THREE.Vector3 | null = null;
const pointer = new THREE.Vector2();
const raycaster = new THREE.Raycaster();
const scratchColor = new THREE.Color();

interface CachedMaterialState {
  material: THREE.Material;
  baseColor: THREE.Color | null;
  emissiveHex: number | null;
  opacity: number;
  transparent: boolean;
}
const boundMeshCache = new Map<string, CachedMaterialState[]>();
const disposableOriginals = new Set<THREE.Material>();
const unboundRings = new Map<string, THREE.Mesh>();
let raycastTargets: THREE.Object3D[] = [];

function clearContent() {
  boundMeshCache.clear();
  for (const mat of disposableOriginals) mat.dispose();
  disposableOriginals.clear();
  for (const ring of unboundRings.values()) {
    ring.parent?.remove(ring);
    ring.geometry.dispose();
    (ring.material as THREE.Material).dispose();
  }
  unboundRings.clear();
  raycastTargets = [];
  content?.dispose();
  content = undefined;
  if (modelRoot) disposeModelResources(modelRoot);
  modelRoot = undefined;
}

/**
 * Clones materials on bound building meshes so risk/inspection/facility overlays can tint
 * via color lerp without mutating shared GLTF materials, while tracking replaced originals for disposal.
 */
function indexBoundBuildingMeshes() {
  boundMeshCache.clear();
  for (const mat of disposableOriginals) mat.dispose();
  disposableOriginals.clear();
  raycastTargets = [];
  if (!content) return;

  const markerSet = new Set<THREE.Object3D>(content.markers.values());
  raycastTargets.push(...content.markers.values());

  content.group.traverse((object) => {
    if (!(object instanceof THREE.Mesh) || markerSet.has(object)) return;
    const key = buildingFromObject(object);
    if (!key) return;
    raycastTargets.push(object);
    const originals = Array.isArray(object.material) ? object.material : [object.material];
    const cloned = originals.map((mat) => {
      disposableOriginals.add(mat);
      return mat.clone();
    });
    object.material = Array.isArray(object.material) ? cloned : cloned[0];
    const list = boundMeshCache.get(key) ?? [];
    for (const mat of cloned) {
      const std = mat as THREE.MeshStandardMaterial;
      list.push({
        material: mat,
        baseColor: std.color ? std.color.clone() : null,
        emissiveHex: std.emissive ? std.emissive.getHex() : null,
        opacity: mat.opacity,
        transparent: mat.transparent,
      });
    }
    boundMeshCache.set(key, list);
  });

  // Ground indicator rings for buildings that only have coordinate anchors (nodeIndex === null)
  const ringRadius = Math.max(1.8, content.span * 0.042);
  for (const binding of props.model.bindings) {
    if (binding.nodeIndex !== null && boundMeshCache.has(binding.building)) continue;
    const ring = new THREE.Mesh(
      new THREE.RingGeometry(ringRadius * 0.72, ringRadius, 32),
      new THREE.MeshBasicMaterial({
        color: 0x47cbd0,
        side: THREE.DoubleSide,
        transparent: true,
        opacity: 0.55,
      }),
    );
    ring.rotation.x = -Math.PI / 2;
    ring.position.set(binding.x, binding.y + 0.08, binding.z);
    ring.userData.buildingKey = binding.building;
    content.group.add(ring);
    unboundRings.set(binding.building, ring);
    raycastTargets.push(ring);
  }
}

function applyOverlays() {
  if (!content) return;
  content.select(props.selectedKey);

  // 1. Update top marker spheres & labels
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
    mat.opacity = dimmed ? 0.24 : mat.transparent ? 0.52 : 1;
    marker.scale.setScalar(active ? 1.32 : dimmed ? 0.78 : 1);
    const label = marker.children[0];
    if (label instanceof THREE.Sprite) {
      label.material.opacity = dimmed ? 0.3 : 1;
    }
  }

  // 2. Sync actual building GLB mesh materials using lerp to preserve PBR textures & shadows
  for (const [building, states] of boundMeshCache) {
    const active = building === props.selectedKey;
    const overlay = props.buildingOverlays?.[building];
    const dimmed = Boolean(props.hasFacilityFilter && overlay && !overlay.matchesFacility);
    for (const item of states) {
      const mat = item.material as THREE.MeshStandardMaterial;
      if (props.overlayMode === "risk" && overlay) {
        scratchColor.setHex(RISK_META[overlay.riskLevel].hex);
        if (mat.color && item.baseColor) mat.color.copy(item.baseColor).lerp(scratchColor, 0.52);
        if (mat.emissive) mat.emissive.setHex(active ? 0x4b2f16 : 0x122634);
      } else if (props.overlayMode === "inspection" && overlay) {
        scratchColor.setHex(overlay.hasPendingInspection ? 0xf0a464 : 0x3b5866);
        if (mat.color && item.baseColor) mat.color.copy(item.baseColor).lerp(scratchColor, 0.5);
        if (mat.emissive) mat.emissive.setHex(overlay.hasPendingInspection ? 0x45250e : 0x0a1c26);
      } else {
        if (mat.color && item.baseColor) mat.color.copy(item.baseColor);
        if (mat.emissive && item.emissiveHex !== null) {
          mat.emissive.setHex(active ? 0x402715 : item.emissiveHex);
        }
      }
      const inspectionDim = props.overlayMode === "inspection" && !overlay?.hasPendingInspection && !active;
      if (dimmed) {
        mat.transparent = true;
        mat.opacity = 0.22;
      } else if (inspectionDim) {
        mat.transparent = true;
        mat.opacity = 0.48;
      } else {
        mat.transparent = item.transparent;
        mat.opacity = item.opacity;
      }
      mat.needsUpdate = true;
    }
  }

  // 3. Sync unbound anchor ground rings
  for (const [building, ring] of unboundRings) {
    const active = building === props.selectedKey;
    const overlay = props.buildingOverlays?.[building];
    const dimmed = Boolean(props.hasFacilityFilter && overlay && !overlay.matchesFacility);
    const mat = ring.material as THREE.MeshBasicMaterial;
    let color = active ? 0xffac63 : 0x47cbd0;
    if (props.overlayMode === "risk" && overlay) color = RISK_META[overlay.riskLevel].hex;
    else if (props.overlayMode === "inspection" && overlay) {
      color = overlay.hasPendingInspection ? 0xf0a464 : 0x3b5866;
    }
    mat.color.setHex(color);
    mat.opacity = dimmed ? 0.16 : active ? 0.85 : 0.55;
    ring.scale.setScalar(active ? 1.25 : 1);
  }
  needsRender = true;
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
  if (!camera || !controls) return;
  const binding = props.model.bindings.find((item) => item.building === key);
  if (binding) {
    const look = new THREE.Vector3(binding.x, binding.y, binding.z);
    moveCameraTo(look, look.clone().add(new THREE.Vector3(span * 0.45, span * 0.35, span * 0.5)));
  } else if (content) {
    const center = content.bounds.getCenter(new THREE.Vector3());
    moveCameraTo(center, center.clone().add(new THREE.Vector3(span * 0.58, span * 0.46, span * 0.68)));
  }
  applyOverlays();
}

function zoomBy(factor: number) {
  if (!camera || !controls) return;
  flyLookAt = null;
  flyCameraPos = null;
  const offset = camera.position.clone().sub(controls.target).multiplyScalar(factor);
  const length = THREE.MathUtils.clamp(offset.length(), Math.max(1, span * 0.1), span * 8);
  offset.setLength(length);
  camera.position.copy(controls.target).add(offset);
  controls.update();
  needsRender = true;
}

function setTopView() {
  if (!controls || !content) return;
  const center = controls.target.clone();
  moveCameraTo(center, new THREE.Vector3(center.x, center.y + span * 1.35, center.z + 0.5));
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

async function load() {
  if (!scene || !camera || !controls) return;
  const turn = ++sequence;
  loadAbort?.abort();
  const abort = new AbortController();
  loadAbort = abort;
  loading.value = true;
  loadProgress.value = 0;
  error.value = "";
  const gltfHandle = createGltfLoader();
  try {
    const buffer = await fetchBinaryWithProgress(props.model.modelUrl, (percent) => {
      if (turn === sequence) loadProgress.value = percent;
    }, abort.signal);
    if (turn !== sequence) return;
    const gltf = await gltfHandle.loader.parseAsync(buffer, "");
    if (turn !== sequence) { disposeModelResources(gltf.scene); return; }
    clearContent();
    modelRoot = gltf.scene;
    if (props.model.sceneType === "campus") {
      const nodes = new Map<number, THREE.Object3D>();
      for (const binding of props.model.bindings) {
        if (binding.nodeIndex === null) continue;
        const node = (await gltf.parser.getDependency("node", binding.nodeIndex)) as THREE.Object3D | null;
        if (turn !== sequence) return;
        if (node) nodes.set(binding.nodeIndex, node);
      }
      markBoundNodes(nodes, props.model.bindings);
    }
    content = createModelComposition(modelRoot, props.model.sceneType, props.model.bindings, props.selectedKey);
    content.group.traverse((obj) => {
      if (obj instanceof THREE.Mesh) {
        obj.castShadow = true;
        obj.receiveShadow = true;
      }
    });
    scene.add(content.group);
    indexBoundBuildingMeshes();
    span = content.span;
    const center = content.bounds.getCenter(new THREE.Vector3());
    const baseY = content.bounds.min.y - 0.08;
    const groundSize = Math.max(120, span * 4);
    if (ground) {
      ground.position.set(center.x, baseY, center.z);
      ground.scale.set(groundSize, groundSize, 1);
    }
    if (grid) {
      grid.position.set(center.x, baseY + 0.04, center.z);
      const gridScale = Math.max(1, groundSize / 200);
      grid.scale.set(gridScale, 1, gridScale);
    }
    camera.near = Math.max(0.01, span / 10_000);
    camera.far = Math.max(1000, span * 100);
    camera.updateProjectionMatrix();
    controls.maxDistance = span * 10;
    focus(props.selectedKey);
  } catch (cause) {
    if (turn === sequence) error.value = cause instanceof Error ? cause.message : "模型加载失败";
  } finally {
    gltfHandle.dispose();
    if (turn === sequence) loading.value = false;
  }
}

function resize() {
  if (!host.value || !renderer || !camera) return;
  const width = host.value.clientWidth;
  const height = host.value.clientHeight;
  if (width < 1 || height < 1) return;
  renderer.setSize(width, height, false);
  camera.aspect = width / height;
  camera.updateProjectionMatrix();
  needsRender = true;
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
    needsRender = true;
  }
  const dampingMoving = controls?.update() ?? false;
  if ((needsRender || dampingMoving) && scene && camera) {
    renderer?.render(scene, camera);
    needsRender = false;
  }
}

function raycastBuilding(event: PointerEvent): string | null {
  if (!renderer || !camera || raycastTargets.length === 0) return null;
  const rect = renderer.domElement.getBoundingClientRect();
  if (rect.width < 1 || rect.height < 1) return null;
  pointer.set(
    ((event.clientX - rect.left) / rect.width) * 2 - 1,
    -((event.clientY - rect.top) / rect.height) * 2 + 1,
  );
  raycaster.setFromCamera(pointer, camera);
  for (const hit of raycaster.intersectObjects(raycastTargets, true)) {
    const building = buildingFromObject(hit.object);
    if (building) return building;
  }
  return null;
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
  pointerDown = null;
  if (!start) return;
  if (Math.hypot(event.clientX - start.x, event.clientY - start.y) > 8) return;
  const building = raycastBuilding(event);
  if (building) emit("select", building);
}

onMounted(() => {
  if (!host.value) return;
  try {
    renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = 1.08;
    renderer.shadowMap.enabled = true;
    renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    host.value.append(renderer.domElement);
    unbindContext = bindWebGLContextRecovery(
      renderer.domElement,
      () => { contextLost.value = true; },
      () => { contextLost.value = false; resize(); },
    );
    scene = new THREE.Scene();
    scene.background = new THREE.Color(0x071923);
    scene.fog = new THREE.FogExp2(0x071923, 0.0028);
    pmrem = new THREE.PMREMGenerator(renderer);
    const envScene = new RoomEnvironment();
    envTarget = pmrem.fromScene(envScene, 0.04);
    envScene.dispose();
    scene.environment = envTarget.texture;
    scene.add(new THREE.HemisphereLight(0xdbeaf0, 0x223844, 1.35));
    const sun = new THREE.DirectionalLight(0xffe7c7, 2.2);
    sun.position.set(-30, 60, 40);
    sun.castShadow = true;
    sun.shadow.mapSize.set(2048, 2048);
    sun.shadow.camera.left = -80;
    sun.shadow.camera.right = 80;
    sun.shadow.camera.top = 80;
    sun.shadow.camera.bottom = -80;
    scene.add(sun);
    ground = new THREE.Mesh(
      new THREE.PlaneGeometry(1, 1),
      new THREE.MeshStandardMaterial({ color: 0x0b222e, roughness: 0.94, metalness: 0.06 }),
    );
    ground.rotation.x = -Math.PI / 2;
    ground.receiveShadow = true;
    scene.add(ground);
    grid = new THREE.GridHelper(200, 40, 0x264e5c, 0x17323f);
    grid.position.y = 0.04;
    scene.add(grid);
    camera = new THREE.PerspectiveCamera(45, 1, 0.1, 5000);
    camera.position.set(50, 40, 60);
    controls = new OrbitControls(camera, renderer.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.08;
    controls.maxPolarAngle = Math.PI / 2 - 0.04;
    controls.addEventListener("change", () => { needsRender = true; });
    observer = new ResizeObserver(resize);
    observer.observe(host.value);
    resize();
    animate();
    void load();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "当前浏览器无法显示三维模型";
    loading.value = false;
  }
});

watch(() => props.model.modelUrl, () => { void load(); });
watch(() => props.selectedKey, focus);
watch(() => [props.overlayMode, props.buildingOverlays, props.hasFacilityFilter], applyOverlays, { deep: true });

onBeforeUnmount(() => {
  sequence++;
  loadAbort?.abort();
  cancelAnimationFrame(frame);
  observer?.disconnect();
  unbindContext?.();
  controls?.dispose();
  clearContent();
  grid?.geometry.dispose();
  (grid?.material as THREE.Material | undefined)?.dispose();
  ground?.geometry.dispose();
  (ground?.material as THREE.Material | undefined)?.dispose();
  envTarget?.dispose();
  pmrem?.dispose();
  renderer?.dispose();
  renderer?.domElement.remove();
});
</script>

<template>
  <div
    ref="host"
    class="published-canvas"
    :class="{ hovering }"
    aria-label="可点选的已发布园区三维模型"
    @pointerdown="onPointerDown"
    @pointermove="onPointerMove"
    @pointerup="onPointerUp"
  >
    <div v-if="loading" class="overlay" role="status">
      <div class="progress-wrap">
        <p>正在加载已发布的三维模型… {{ loadProgress !== null ? `${loadProgress}%` : "" }}</p>
        <div v-if="loadProgress !== null" class="load-bar"><span :style="{ width: `${loadProgress}%` }" /></div>
      </div>
    </div>
    <div v-else-if="contextLost" class="overlay error" role="alert">
      <div>
        <p>三维渲染上下文已断开，正在等待恢复。</p>
        <button type="button" class="retry-btn" @click="load">重新加载模型</button>
      </div>
    </div>
    <div v-else-if="error" class="overlay error" role="alert">
      <div>
        <p>{{ error }}。仍可使用两侧功能面板查看公开数据。</p>
        <button type="button" class="retry-btn" @click="load">重试加载模型</button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.published-canvas { position: relative; width: 100%; height: 100%; min-height: 360px; }
.published-canvas.hovering { cursor: pointer; }
.overlay { position: absolute; inset: 0; display: grid; place-items: center; padding: 20px; color: #f5e2ce; background: #081b29e6; text-align: center; }
.overlay.error { color: #ffcabd; }
.progress-wrap { min-width: 240px; }
.load-bar { height: 5px; margin-top: 8px; border-radius: 999px; background: rgba(255, 255, 255, 0.14); overflow: hidden; }
.load-bar span { display: block; height: 100%; background: #f0a464; transition: width 120ms ease; }
.retry-btn { margin-top: 10px; padding: 6px 14px; border-radius: 6px; border: 1px solid #f0a464; background: rgba(240, 164, 100, 0.16); color: #edf5f4; font-size: 12px; cursor: pointer; }
</style>
