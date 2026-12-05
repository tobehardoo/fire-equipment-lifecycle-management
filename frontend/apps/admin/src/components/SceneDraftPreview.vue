<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import { GLTFLoader } from "three/addons/loaders/GLTFLoader.js";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { clone as cloneSkeleton } from "three/addons/utils/SkeletonUtils.js";
import { fetchSceneModelFile, type SceneModelDetail } from "../api/sceneModels";
import type { SceneBinding } from "../api/sceneComposition";

type Tool = "select" | "node" | "place";
const props = defineProps<{
  model: SceneModelDetail;
  bindings: SceneBinding[];
  selectedBuilding: string | null;
}>();
const emit = defineEmits<{
  select: [building: string];
  bindNode: [building: string, index: number, point: { x: number; y: number; z: number }];
  place: [building: string, point: { x: number; y: number; z: number }];
}>();
const host = ref<HTMLElement | null>(null);
const tool = ref<Tool>("select");
const loading = ref(true);
const error = ref("");
let renderer: THREE.WebGLRenderer | undefined;
let scene: THREE.Scene | undefined;
let camera: THREE.PerspectiveCamera | undefined;
let controls: OrbitControls | undefined;
let observer: ResizeObserver | undefined;
let modelRoot: THREE.Group | undefined;
let composition: THREE.Group | undefined;
let frame = 0;
let sequence = 0;
let span = 20;
let pointerDown: { x: number; y: number } | null = null;
const nodeIndices = new Map<THREE.Object3D, number>();
const markers = new Map<string, THREE.Mesh>();
const raycaster = new THREE.Raycaster();
const pointer = new THREE.Vector2();
const ground = new THREE.Plane(new THREE.Vector3(0, 1, 0), 0);

function disposeTree(root: THREE.Object3D) {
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

function clearComposition() {
  if (!composition) return;
  composition.parent?.remove(composition);
  for (const marker of markers.values()) disposeTree(marker);
  markers.clear();
  composition = undefined;
}

function clearModel() {
  clearComposition();
  if (modelRoot) {
    modelRoot.parent?.remove(modelRoot);
    disposeTree(modelRoot);
    modelRoot = undefined;
  }
  nodeIndices.clear();
}

function updateSelection() {
  for (const [building, marker] of markers) {
    const selected = building === props.selectedBuilding;
    (marker.material as THREE.MeshStandardMaterial).color.setHex(selected ? 0xffa34d : 0x2fbdc1);
    marker.scale.setScalar(selected ? 1.5 : 1);
  }
}

function rebuild() {
  if (!scene || !modelRoot) return;
  clearComposition();
  composition = new THREE.Group();
  if (props.model.sceneType === "building") {
    for (const binding of props.bindings) {
      const instance = cloneSkeleton(modelRoot);
      instance.userData.building = binding.building;
      instance.position.set(binding.x, binding.y, binding.z);
      instance.rotation.y = THREE.MathUtils.degToRad(binding.rotationY);
      instance.scale.setScalar(binding.scale);
      composition.add(instance);
    }
  }
  const bounds = new THREE.Box3().setFromObject(props.model.sceneType === "campus" ? modelRoot : composition);
  const modelSpan = bounds.isEmpty() ? 10 : bounds.getSize(new THREE.Vector3()).length();
  span = Math.max(10, modelSpan);
  const radius = Math.max(0.3, Math.min(4, span / 70));
  for (const binding of props.bindings) {
    const marker = new THREE.Mesh(
      new THREE.SphereGeometry(radius, 14, 10),
      new THREE.MeshStandardMaterial({ color: 0x2fbdc1, emissive: 0x164a4b }),
    );
    marker.position.set(binding.x, binding.y + radius * 1.5, binding.z);
    marker.userData.building = binding.building;
    composition.add(marker);
    markers.set(binding.building, marker);
  }
  scene.add(composition);
  const allBounds = new THREE.Box3().setFromObject(composition);
  if (props.model.sceneType === "campus") allBounds.union(new THREE.Box3().setFromObject(modelRoot));
  span = Math.max(10, allBounds.getSize(new THREE.Vector3()).length());
  if (camera && controls) {
    camera.near = Math.max(0.01, span / 10_000);
    camera.far = Math.max(1000, span * 100);
    camera.updateProjectionMatrix();
    controls.maxDistance = span * 10;
  }
  updateSelection();
}

function frameScene() {
  if (!camera || !controls || !modelRoot || !composition) return;
  const bounds = new THREE.Box3().setFromObject(composition);
  if (props.model.sceneType === "campus") bounds.union(new THREE.Box3().setFromObject(modelRoot));
  const center = bounds.getCenter(new THREE.Vector3());
  controls.target.copy(center);
  camera.position.copy(center).add(new THREE.Vector3(span * 0.8, span * 0.7, span));
  controls.update();
}

async function load() {
  const turn = ++sequence;
  clearModel();
  loading.value = true;
  error.value = "";
  try {
    const blob = await fetchSceneModelFile(props.model.id);
    const gltf = await new GLTFLoader().parseAsync(await blob.arrayBuffer(), "");
    if (turn !== sequence || !scene) { disposeTree(gltf.scene); return; }
    modelRoot = gltf.scene;
    if (props.model.sceneType === "campus") scene.add(modelRoot);
    for (const node of props.model.nodes) {
      const object = await gltf.parser.getDependency("node", node.index) as THREE.Object3D | null;
      if (turn !== sequence) return;
      if (object) nodeIndices.set(object, node.index);
    }
    rebuild();
    frameScene();
  } catch (cause) {
    if (turn === sequence) error.value = cause instanceof Error ? cause.message : "草稿预览失败";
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
  controls?.update();
  if (scene && camera) renderer?.render(scene, camera);
}

function onPointerDown(event: PointerEvent) {
  pointerDown = { x: event.clientX, y: event.clientY };
}

function onPointerUp(event: PointerEvent) {
  const start = pointerDown;
  pointerDown = null;
  if (!start || !renderer || !camera || !modelRoot || !composition || loading.value) return;
  if (Math.hypot(event.clientX - start.x, event.clientY - start.y) > 8) return;
  const rect = renderer.domElement.getBoundingClientRect();
  if (!rect.width || !rect.height) return;
  pointer.set((event.clientX - rect.left) / rect.width * 2 - 1,
    -(event.clientY - rect.top) / rect.height * 2 + 1);
  raycaster.setFromCamera(pointer, camera);
  const hits = raycaster.intersectObjects([composition, ...(props.model.sceneType === "campus" ? [modelRoot] : [])], true);
  if (tool.value === "select") {
    for (const hit of hits) {
      let object: THREE.Object3D | null = hit.object;
      while (object) {
        if (typeof object.userData.building === "string") {
          emit("select", object.userData.building);
          return;
        }
        object = object.parent;
      }
    }
    return;
  }
  if (!props.selectedBuilding) return;
  if (tool.value === "node") {
    for (const hit of hits) {
      let object: THREE.Object3D | null = hit.object;
      while (object) {
        const index = nodeIndices.get(object);
        if (index !== undefined) {
          const center = new THREE.Box3().setFromObject(object).getCenter(new THREE.Vector3());
          emit("bindNode", props.selectedBuilding, index,
            { x: center.x, y: center.y, z: center.z });
          return;
        }
        object = object.parent;
      }
    }
  } else {
    const surface = hits.find((hit) => {
      if (props.model.sceneType !== "campus") return false;
      let object: THREE.Object3D | null = hit.object;
      while (object) { if (object === modelRoot) return true; object = object.parent; }
      return false;
    });
    const point = surface?.point ?? raycaster.ray.intersectPlane(ground, new THREE.Vector3());
    if (point) emit("place", props.selectedBuilding, { x: point.x, y: point.y, z: point.z });
  }
}

onMounted(() => {
  if (!host.value) return;
  try {
    renderer = new THREE.WebGLRenderer({ antialias: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    host.value.append(renderer.domElement);
    scene = new THREE.Scene();
    scene.background = new THREE.Color(0x0b2030);
    scene.add(new THREE.HemisphereLight(0xffffff, 0x40586b, 2.5));
    const light = new THREE.DirectionalLight(0xffe6c8, 3);
    light.position.set(-30, 60, 40);
    scene.add(light);
    const grid = new THREE.GridHelper(100, 20, 0x5e8494, 0x31505e);
    scene.add(grid);
    camera = new THREE.PerspectiveCamera(45, 1, 0.1, 5000);
    controls = new OrbitControls(camera, renderer.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.08;
    observer = new ResizeObserver(resize);
    observer.observe(host.value);
    resize(); animate(); void load();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "当前浏览器无法显示三维场景";
    loading.value = false;
  }
});
watch(() => props.model.id, () => { void load(); });
watch(() => props.bindings, () => rebuild(), { deep: true });
watch(() => props.selectedBuilding, updateSelection);
onBeforeUnmount(() => {
  sequence++;
  cancelAnimationFrame(frame);
  observer?.disconnect();
  controls?.dispose();
  clearModel();
  renderer?.dispose();
  renderer?.domElement.remove();
});
</script>

<template>
  <section class="draft-preview" aria-label="场景草稿三维预览">
    <div class="preview-toolbar">
      <strong>草稿三维预览</strong>
      <div class="tools" role="group" aria-label="三维编辑工具">
        <button type="button" :aria-pressed="tool === 'select'" @click="tool = 'select'">选择楼栋</button>
        <button v-if="model.sceneType === 'campus'" type="button" :aria-pressed="tool === 'node'"
          :disabled="!selectedBuilding" @click="tool = 'node'">绑定模型节点</button>
        <button type="button" :aria-pressed="tool === 'place'" :disabled="!selectedBuilding"
          @click="tool = 'place'">放置标记</button>
        <button type="button" @click="frameScene">适合视图</button>
      </div>
    </div>
    <div ref="host" class="canvas" aria-label="可点选楼栋、节点和标记位置的三维场景"
      @pointerdown="onPointerDown" @pointerup="onPointerUp">
      <div v-if="loading" class="overlay" role="status">正在加载场景草稿…</div>
      <div v-else-if="error" class="overlay error" role="alert">{{ error }}</div>
    </div>
    <p class="help">当前楼栋：<strong>{{ selectedBuilding ?? '请先从表格选择楼栋' }}</strong>。
      {{ tool === 'node' ? '点击模型网格，将其节点绑定到当前楼栋。' : tool === 'place' ? '点击模型表面或地面，放置当前楼栋标记。' : '点击三维标记或楼栋选择，拖动旋转、滚轮缩放。' }}
      操作只修改草稿，保存后才可发布。</p>
  </section>
</template>

<style scoped>
.draft-preview { margin: var(--space-4) 0; overflow: hidden; border: 1px solid var(--color-line-strong); border-radius: var(--radius-md); background: #0b2030; }
.preview-toolbar { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 8px; padding: 10px 12px; color: #f2f7fa; }
.tools { display: flex; flex-wrap: wrap; gap: 6px; }
.tools button { min-height: 32px; padding: 5px 9px; border: 1px solid #547286; border-radius: 5px; background: #20394a; color: #f2f7fa; cursor: pointer; }
.tools button[aria-pressed='true'] { border-color: #73d7dc; background: #17656c; }
.tools button:disabled { opacity: .45; cursor: not-allowed; }
.canvas { position: relative; height: min(52vw, 450px); min-height: 320px; }
.canvas :deep(canvas) { display: block; }
.overlay { position: absolute; inset: 0; display: grid; place-items: center; padding: 20px; background: #0b2030e8; color: #f2f7fa; text-align: center; }
.overlay.error { color: #ffd1c6; }
.help { margin: 0; padding: 10px 12px; color: #d6e8ec; font-size: var(--text-sm); }
</style>
