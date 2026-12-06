<script setup lang="ts">
import { onUnmounted, ref, watch } from "vue";
import * as THREE from "three";
import { GLTFLoader } from "three/addons/loaders/GLTFLoader.js";
import { OrbitControls } from "three/addons/controls/OrbitControls.js";
import { fetchSceneModelFile } from "../api/sceneModels";

const props = defineProps<{ assetId: number | null }>();
const host = ref<HTMLElement | null>(null);
const loading = ref(false);
const error = ref("");
let sequence = 0;
let cleanup: (() => void) | null = null;

watch(() => props.assetId, async (id) => {
  const thisLoad = ++sequence;
  cleanup?.();
  cleanup = null;
  error.value = "";
  if (id === null) return;
  loading.value = true;
  try {
    const blob = await fetchSceneModelFile(id);
    const gltf = await new GLTFLoader().parseAsync(await blob.arrayBuffer(), "");
    if (thisLoad !== sequence || !host.value) return;
    const container = host.value;
    const scene = new THREE.Scene();
    scene.background = new THREE.Color("#eef2f5");
    scene.add(new THREE.HemisphereLight(0xffffff, 0x6b7280, 2));
    const key = new THREE.DirectionalLight(0xffffff, 2);
    key.position.set(4, 8, 5);
    scene.add(key);
    scene.add(gltf.scene);
    const bounds = new THREE.Box3().setFromObject(gltf.scene);
    if (bounds.isEmpty()) throw new Error("模型没有可显示的几何体");
    const center = bounds.getCenter(new THREE.Vector3());
    const span = Math.max(bounds.getSize(new THREE.Vector3()).length(), 1);
    const camera = new THREE.PerspectiveCamera(45, 1, span / 10_000, span * 100);
    camera.position.copy(center).add(new THREE.Vector3(span * 0.8, span * 0.6, span * 0.8));
    camera.lookAt(center);
    const renderer = new THREE.WebGLRenderer({ antialias: true });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    renderer.outputColorSpace = THREE.SRGBColorSpace;
    container.appendChild(renderer.domElement);
    const controls = new OrbitControls(camera, renderer.domElement);
    controls.target.copy(center);
    controls.update();
    const render = () => renderer.render(scene, camera);
    const resize = () => {
      const width = Math.max(container.clientWidth, 320);
      const height = Math.max(container.clientHeight, 300);
      camera.aspect = width / height;
      camera.updateProjectionMatrix();
      renderer.setSize(width, height);
      render();
    };
    const observer = new ResizeObserver(resize);
    observer.observe(container);
    controls.addEventListener("change", render);
    resize();
    cleanup = () => {
      observer.disconnect();
      controls.removeEventListener("change", render);
      controls.dispose();
      const geometries = new Set<THREE.BufferGeometry>();
      const materials = new Set<THREE.Material>();
      gltf.scene.traverse((node) => {
        if (node instanceof THREE.Mesh) {
          geometries.add(node.geometry);
          const values = Array.isArray(node.material) ? node.material : [node.material];
          values.forEach((material) => materials.add(material));
        }
      });
      geometries.forEach((geometry) => geometry.dispose());
      const textures = new Set<THREE.Texture>();
      materials.forEach((material) => {
        Object.values(material).forEach((value) => { if (value instanceof THREE.Texture) textures.add(value); });
        material.dispose();
      });
      textures.forEach((texture) => texture.dispose());
      renderer.dispose();
      renderer.domElement.remove();
    };
  } catch (cause) {
    if (thisLoad === sequence) error.value = cause instanceof Error ? cause.message : "模型预览失败";
  } finally {
    if (thisLoad === sequence) loading.value = false;
  }
}, { immediate: true, flush: "post" });

onUnmounted(() => { sequence++; cleanup?.(); cleanup = null; });
</script>

<template>
  <div class="model-preview">
    <div ref="host" class="model-canvas" aria-label="可旋转的三维模型预览" />
    <p v-if="!assetId" class="model-message">选择模型以预览</p>
    <p v-else-if="loading" class="model-message" role="status">正在加载模型…</p>
    <p v-else-if="error" class="model-message error" role="alert">{{ error }}</p>
    <p v-else class="model-hint">拖动旋转，滚轮缩放</p>
  </div>
</template>

<style scoped>
.model-preview { position: relative; min-height: 320px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-md); overflow: hidden; }
.model-canvas { height: 320px; }
.model-message { position: absolute; inset: 0; display: grid; place-items: center; margin: 0; padding: 20px; background: var(--color-bg-sunken); text-align: center; }
.model-message.error { color: var(--risk-over); }
.model-hint { position: absolute; right: 12px; bottom: 8px; margin: 0; padding: 4px 7px; color: var(--color-ink-2); background: var(--color-surface); border-radius: var(--radius-sm); font-size: var(--text-sm); }
</style>
