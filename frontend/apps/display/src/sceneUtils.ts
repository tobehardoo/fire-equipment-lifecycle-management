import * as THREE from "three";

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
