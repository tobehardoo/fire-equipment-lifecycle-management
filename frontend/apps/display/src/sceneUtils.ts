import * as THREE from "three";
import { GLTFLoader } from "three/addons/loaders/GLTFLoader.js";
import { DRACOLoader } from "three/addons/loaders/DRACOLoader.js";
import { MeshoptDecoder } from "three/addons/libs/meshopt_decoder.module.js";

export interface NormalizedMapper {
  toX: (x: number) => number;
  toY: (z: number) => number;
}

/**
 * Computes a dynamic SVG 0..100 coordinate mapper with safe padding [14, 86],
 * handling empty, single-point, or large arbitrary coordinate ranges without clipping.
 */
export function computeNormalizedBounds(
  points: ReadonlyArray<{ x: number; z: number }>,
): NormalizedMapper {
  if (points.length === 0) {
    return { toX: () => 50, toY: () => 50 };
  }
  let minX = Infinity;
  let maxX = -Infinity;
  let minZ = Infinity;
  let maxZ = -Infinity;
  for (const p of points) {
    if (p.x < minX) minX = p.x;
    if (p.x > maxX) maxX = p.x;
    if (p.z < minZ) minZ = p.z;
    if (p.z > maxZ) maxZ = p.z;
  }
  const spanX = maxX - minX;
  const spanZ = maxZ - minZ;
  const maxSpan = Math.max(spanX, spanZ);
  if (maxSpan < 1e-4) {
    return { toX: () => 50, toY: () => 50 };
  }
  const midX = (minX + maxX) / 2;
  const midZ = (minZ + maxZ) / 2;
  const range = 72; // maps into [14, 86]
  return {
    toX: (x: number) => Math.max(10, Math.min(90, 50 + ((x - midX) / maxSpan) * range)),
    toY: (z: number) => Math.max(10, Math.min(90, 50 + ((z - midZ) / maxSpan) * range)),
  };
}

/**
 * Listens for WebGL context loss/restoration so unattended 7x24 screens can recover cleanly.
 */
export function bindWebGLContextRecovery(
  canvas: HTMLCanvasElement,
  onLost: () => void,
  onRestored: () => void,
): () => void {
  const handleLost = (event: Event) => {
    event.preventDefault();
    onLost();
  };
  const handleRestored = () => {
    onRestored();
  };
  canvas.addEventListener("webglcontextlost", handleLost, false);
  canvas.addEventListener("webglcontextrestored", handleRestored, false);
  return () => {
    canvas.removeEventListener("webglcontextlost", handleLost, false);
    canvas.removeEventListener("webglcontextrestored", handleRestored, false);
  };
}

export function createSpriteLabel(
  text: string,
  borderColor = "#e9a16d",
  scaleX = 16,
  scaleY = 4,
): THREE.Sprite {
  const canvas = document.createElement("canvas");
  canvas.width = 512;
  canvas.height = 128;
  const context = canvas.getContext("2d");
  if (context) {
    context.fillStyle = "rgba(7, 28, 38, 0.9)";
    context.fillRect(2, 8, 508, 112);
    context.strokeStyle = borderColor;
    context.lineWidth = 4;
    context.strokeRect(4, 10, 504, 108);
    context.fillStyle = "#edf5f4";
    context.font = "600 46px sans-serif";
    context.textAlign = "center";
    context.textBaseline = "middle";
    context.fillText(text, 256, 64, 470);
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
  sprite.scale.set(scaleX, scaleY, 1);
  return sprite;
}

export interface GltfLoaderHandle {
  loader: GLTFLoader;
  dispose: () => void;
}

/**
 * Creates a GLTFLoader configured with local offline Draco & Meshopt decoders
 * so compressed BIM/campus GLB assets work in air-gapped intranets.
 */
export function createGltfLoader(): GltfLoaderHandle {
  const draco = new DRACOLoader();
  const baseUrl = import.meta.env.BASE_URL || "/display/";
  draco.setDecoderPath(`${baseUrl.endsWith("/") ? baseUrl : `${baseUrl}/`}draco/`);
  const loader = new GLTFLoader();
  loader.setDRACOLoader(draco);
  loader.setMeshoptDecoder(MeshoptDecoder);
  return {
    loader,
    dispose: () => {
      draco.dispose();
    },
  };
}

/**
 * Fetches binary GLB data while reporting 0..100 progress (or null when Content-Length is absent).
 */
export async function fetchBinaryWithProgress(
  url: string,
  onProgress: (percent: number | null) => void,
  signal?: AbortSignal,
): Promise<ArrayBuffer> {
  const response = await fetch(url, { cache: "default", signal });
  if (!response.ok) throw new Error(`模型读取失败 (${response.status})`);
  const totalHeader = response.headers.get("Content-Length");
  const total = totalHeader ? Number(totalHeader) : 0;
  if (!response.body || !Number.isFinite(total) || total <= 0) {
    onProgress(null);
    return response.arrayBuffer();
  }
  const reader = response.body.getReader();
  const chunks: Uint8Array[] = [];
  let received = 0;
  while (true) {
    const { done, value } = await reader.read();
    if (done) break;
    if (value) {
      chunks.push(value);
      received += value.byteLength;
      onProgress(Math.min(100, Math.round((received / total) * 100)));
    }
  }
  const merged = new Uint8Array(received);
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.byteLength;
  }
  onProgress(100);
  return merged.buffer;
}
