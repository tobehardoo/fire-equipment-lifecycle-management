<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as THREE from "three";
import { GLTFLoader } from "three/addons/loaders/GLTFLoader.js";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { clone as cloneSkeleton } from "three/addons/utils/SkeletonUtils.js";
import type { PublishedModel } from "./api";

const props = defineProps<{ model: PublishedModel; selectedKey: string | null }>();
const emit = defineEmits<{ select: [key: string] }>();
const host = ref<HTMLElement | null>(null);
const loading = ref(true);
const error = ref("");
let renderer: THREE.WebGLRenderer | undefined;
let camera: THREE.PerspectiveCamera | undefined;
let controls: OrbitControls | undefined;
let scene: THREE.Scene | undefined;
let content: THREE.Group | undefined;
let observer: ResizeObserver | undefined;
let frame = 0;
let sequence = 0;
let span = 50;
let pointerDown: { x: number; y: number } | null = null;
const pointer = new THREE.Vector2();
const raycaster = new THREE.Raycaster();
const markers = new Map<string, THREE.Mesh>();

function clearContent() {
  if (!content || !scene) return;
  scene.remove(content);
  const geometries = new Set<THREE.BufferGeometry>();
  const materials = new Set<THREE.Material>();
  content.traverse((object) => {
    if (object instanceof THREE.Mesh || object instanceof THREE.LineSegments) {
      geometries.add(object.geometry);
      const values = Array.isArray(object.material) ? object.material : [object.material];
      values.forEach((material) => materials.add(material));
    }
  });
  geometries.forEach((item) => item.dispose());
  const textures = new Set<THREE.Texture>();
  materials.forEach((material) => {
    Object.values(material).forEach((value) => { if (value instanceof THREE.Texture) textures.add(value); });
    material.dispose();
  });
  textures.forEach((item) => item.dispose());
  markers.clear();
  content = undefined;
}

function focus(key: string | null) {
  if (!camera || !controls) return;
  const binding = props.model.bindings.find((item) => item.building === key);
  if (binding) {
    const at = new THREE.Vector3(binding.x, binding.y, binding.z);
    controls.target.copy(at);
    camera.position.copy(at).add(new THREE.Vector3(span * 0.45, span * 0.35, span * 0.5));
  } else if (content) {
    const bounds = new THREE.Box3().setFromObject(content);
    const center = bounds.getCenter(new THREE.Vector3());
    controls.target.copy(center);
    camera.position.copy(center).add(new THREE.Vector3(span * 0.9, span * 0.75, span));
  }
  controls.update();
  for (const [name, marker] of markers) {
    (marker.material as THREE.MeshStandardMaterial).color.setHex(name === key ? 0xffaa58 : 0x50d0d1);
  }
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
    if (turn !== sequence) return;
    clearContent();
    content = new THREE.Group();
    if (props.model.sceneType === "campus") {
      content.add(gltf.scene);
      for (const binding of props.model.bindings) {
        if (binding.nodeIndex === null) continue;
        const node = await gltf.parser.getDependency("node", binding.nodeIndex) as THREE.Object3D | null;
        if (turn !== sequence) return;
        if (node) node.userData.buildingKey = binding.building;
      }
    } else {
      for (const binding of props.model.bindings) {
        const instance = cloneSkeleton(gltf.scene);
        instance.userData.buildingKey = binding.building;
        instance.position.set(binding.x, binding.y, binding.z);
        instance.rotation.y = THREE.MathUtils.degToRad(binding.rotationY);
        instance.scale.setScalar(binding.scale);
        content.add(instance);
      }
    }
    const bounds = new THREE.Box3().setFromObject(content);
    if (bounds.isEmpty()) throw new Error("已发布模型没有可显示的几何体");
    span = Math.max(10, bounds.getSize(new THREE.Vector3()).length());
    const markerSize = Math.max(0.4, Math.min(5, span / 60));
    for (const binding of props.model.bindings) {
      const marker = new THREE.Mesh(new THREE.SphereGeometry(markerSize, 16, 12),
        new THREE.MeshStandardMaterial({ color: 0x50d0d1, emissive: 0x174a4a }));
      marker.position.set(binding.x, binding.y + markerSize * 1.6, binding.z);
      marker.userData.buildingKey = binding.building;
      content.add(marker);
      markers.set(binding.building, marker);
    }
    scene.add(content);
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
  controls?.update();
  if (scene && camera) renderer?.render(scene, camera);
}

function onPointerDown(event: PointerEvent) { pointerDown = { x: event.clientX, y: event.clientY }; }
function onPointerUp(event: PointerEvent) {
  if (!pointerDown || !renderer || !camera || !content) return;
  if (Math.hypot(event.clientX - pointerDown.x, event.clientY - pointerDown.y) > 8) return;
  const rect = renderer.domElement.getBoundingClientRect();
  pointer.set((event.clientX - rect.left) / rect.width * 2 - 1,
    -(event.clientY - rect.top) / rect.height * 2 + 1);
  raycaster.setFromCamera(pointer, camera);
  for (const hit of raycaster.intersectObject(content, true)) {
    let object: THREE.Object3D | null = hit.object;
    while (object && object !== content) {
      if (typeof object.userData.buildingKey === "string") {
        emit("select", object.userData.buildingKey);
        return;
      }
      object = object.parent;
    }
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
