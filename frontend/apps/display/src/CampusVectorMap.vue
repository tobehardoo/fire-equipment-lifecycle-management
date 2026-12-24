<script setup lang="ts">
import { computed } from "vue";
import type { BuildingMetrics, MarkerRiskStatus, SceneBuilding } from "./api";
import { summarizeBuildingRisk } from "./displayState";

export type MapLayer = "risk" | "gap" | "outage" | "inspection";

const props = defineProps<{
  buildings: SceneBuilding[];
  metricsByKey: Map<string, BuildingMetrics>;
  gapByBuilding: Map<string, number>;
  outageByBuilding: Map<string, number>;
  activeRegion: string;
  layer: MapLayer;
  selectedKey: string | null;
  syncWaveKey: string | null;
}>();

const emit = defineEmits<{
  (event: "select", key: string): void;
}>();

interface LayoutBuilding {
  key: string;
  label: string;
  region: string;
  x: number;
  y: number;
  w: number;
  h: number;
  cx: number;
  cy: number;
  tone: "ok" | "warn" | "danger" | "outage";
  badge: string;
  subline: string;
  pulse: boolean;
  dimmed: boolean;
}

interface LayoutRegion {
  name: string;
  x: number;
  y: number;
  w: number;
  h: number;
  dimmed: boolean;
}

const layout = computed(() => {
  const groups = new Map<string, SceneBuilding[]>();
  for (const item of props.buildings) {
    const region = item.region?.trim() || "园区建筑";
    const list = groups.get(region) ?? [];
    list.push(item);
    groups.set(region, list);
  }
  if (groups.size === 0) {
    return { regions: [] as LayoutRegion[], nodes: [] as LayoutBuilding[], hub: { x: 580, y: 550 } };
  }

  const regionNames = Array.from(groups.keys());
  const regionCount = regionNames.length;
  const totalW = 1040;
  const gapX = 28;
  const startX = 60;
  const regionW = (totalW - gapX * (regionCount - 1)) / regionCount;
  const regionY = 64;
  const regionH = 490;

  const regions: LayoutRegion[] = [];
  const nodes: LayoutBuilding[] = [];

  regionNames.forEach((regionName, rIdx) => {
    const rx = startX + rIdx * (regionW + gapX);
    const dimmed = props.activeRegion !== "all" && props.activeRegion !== regionName;
    regions.push({ name: regionName, x: rx, y: regionY, w: regionW, h: regionH, dimmed });

    const list = groups.get(regionName) ?? [];
    const cols = list.length <= 2 ? 1 : 2;
    const rows = Math.max(1, Math.ceil(list.length / cols));
    const padX = 26;
    const padTop = 50;
    const padBottom = 26;
    const cellGap = 20;
    const cellW = (regionW - padX * 2 - cellGap * (cols - 1)) / cols;
    const cellH = Math.min(156, (regionH - padTop - padBottom - cellGap * (rows - 1)) / rows);

    list.forEach((b, idx) => {
      const col = idx % cols;
      const row = Math.floor(idx / cols);
      const x = rx + padX + col * (cellW + cellGap);
      const y = regionY + padTop + row * (cellH + cellGap);
      const m = props.metricsByKey.get(b.key);
      const risk = summarizeBuildingRisk(m);
      const gap = props.gapByBuilding.get(b.key) ?? 0;
      const outage = props.outageByBuilding.get(b.key) ?? 0;
      const completed = m?.inspection.completed ?? 0;
      const pending = m?.inspection.pending ?? 0;
      const totalInsp = completed + pending;
      const inspRate = totalInsp > 0 ? Math.round((completed / totalInsp) * 100) : 100;

      let tone: LayoutBuilding["tone"] = "ok";
      let badge = "正常";
      let subline = `可用 ${risk.normal} 台`;
      let pulse = false;

      if (props.layer === "risk") {
        const level: MarkerRiskStatus =
          risk.abnormal > 0 ? "abnormal" : risk.overdue > 0 ? "overdue" : risk.dueSoon > 0 ? "dueSoon" : "normal";
        if (level === "overdue" || level === "abnormal") {
          tone = "danger";
          badge = `高风险 ${risk.overdue + risk.abnormal}`;
          pulse = true;
        } else if (level === "dueSoon") {
          tone = "warn";
          badge = `临期 ${risk.dueSoon}`;
        } else {
          tone = "ok";
          badge = "达标";
        }
        subline = `超期 ${risk.overdue} · 临期 ${risk.dueSoon} · 异常 ${risk.abnormal}`;
      } else if (props.layer === "gap") {
        if (gap >= 3) {
          tone = "danger";
          badge = `缺口 ${gap}`;
          pulse = true;
        } else if (gap > 0) {
          tone = "warn";
          badge = `缺口 ${gap}`;
        } else {
          tone = "ok";
          badge = "配齐";
        }
        subline = gap > 0 ? `配备缺口 ${gap} 台` : `配置满足要求`;
      } else if (props.layer === "outage") {
        if (outage > 0) {
          tone = "outage";
          badge = `停用 ${outage} 区`;
          pulse = true;
          subline = `${outage} 个保护区域受影响`;
        } else {
          tone = "ok";
          badge = "正常";
          subline = `${m?.facilitySystems ?? 0} 套设施系统在运`;
        }
      } else {
        if (inspRate < 70) {
          tone = "danger";
          badge = `${inspRate}%`;
          pulse = pending > 0;
        } else if (inspRate < 95) {
          tone = "warn";
          badge = `${inspRate}%`;
        } else {
          tone = "ok";
          badge = `${inspRate}%`;
        }
        subline = `已检 ${completed} / 待检 ${pending}`;
      }

      nodes.push({
        key: b.key,
        label: b.label,
        region: regionName,
        x,
        y,
        w: cellW,
        h: cellH,
        cx: x + cellW / 2,
        cy: y + cellH / 2,
        tone,
        badge,
        subline,
        pulse,
        dimmed,
      });
    });
  });

  return {
    regions,
    nodes,
    hub: { x: 580, y: 586 },
  };
});

function strokeFor(tone: LayoutBuilding["tone"]): string {
  if (tone === "danger") return "var(--c-danger)";
  if (tone === "warn") return "var(--c-warn)";
  if (tone === "outage") return "var(--c-outage)";
  return "var(--c-ok)";
}
</script>

<template>
  <div class="vector-stage">
    <svg class="campus-svg" viewBox="0 0 1160 620" role="img" aria-label="园区消防态势平面沙盘">
      <defs>
        <linearGradient id="axisRoad" x1="0" y1="0" x2="1" y2="0">
          <stop offset="0%" stop-color="var(--map-road)" stop-opacity="0.1" />
          <stop offset="50%" stop-color="var(--map-road)" stop-opacity="0.55" />
          <stop offset="100%" stop-color="var(--map-road)" stop-opacity="0.1" />
        </linearGradient>
      </defs>

      <!-- 园区主干道中轴线 -->
      <line x1="40" y1="312" x2="1120" y2="312" stroke="url(#axisRoad)" stroke-width="18" stroke-linecap="round" />
      <line x1="40" y1="312" x2="1120" y2="312" stroke="var(--map-dash)" stroke-width="1" stroke-dasharray="8 8" />

      <!-- 片区矢量边界 -->
      <g
        v-for="region in layout.regions"
        :key="region.name"
        :style="{ opacity: region.dimmed ? 0.22 : 1, transition: 'opacity 0.25s ease' }"
      >
        <rect
          :x="region.x"
          :y="region.y"
          :width="region.w"
          :height="region.h"
          rx="12"
          fill="var(--map-region-fill)"
          stroke="var(--map-region-stroke)"
          stroke-dasharray="5 5"
        />
        <text :x="region.x + 16" :y="region.y + 26" class="svg-region-label">{{ region.name }}</text>
      </g>

      <!-- 底部中枢到脉冲楼栋的柔和流动光链 -->
      <g>
        <path
          v-for="node in layout.nodes.filter((n) => n.pulse && !n.dimmed)"
          :key="`link-${node.key}`"
          :d="`M ${layout.hub.x} ${layout.hub.y} Q ${(layout.hub.x + node.cx) / 2} ${(layout.hub.y + node.cy) / 2 + 28} ${node.cx} ${node.cy}`"
          fill="none"
          :stroke="strokeFor(node.tone)"
          stroke-opacity="0.48"
          stroke-width="1.5"
          class="flow-line"
        />
      </g>

      <!-- 建筑平面轮廓 -->
      <g
        v-for="node in layout.nodes"
        :key="node.key"
        class="bldg-group"
        :class="{ active: selectedKey === node.key }"
        :style="{ opacity: node.dimmed ? 0.2 : 1 }"
        tabindex="0"
        role="button"
        :aria-label="`${node.label}，${node.badge}`"
        @click="emit('select', node.key)"
        @keydown.enter.prevent="emit('select', node.key)"
      >
        <circle v-if="node.pulse" :cx="node.cx" :cy="node.cy" class="pulse-ring" :style="{ stroke: strokeFor(node.tone) }" />
        <circle v-if="node.pulse" :cx="node.cx" :cy="node.cy" class="pulse-ring delay" :style="{ stroke: strokeFor(node.tone) }" />
        <circle v-if="syncWaveKey === node.key || syncWaveKey === '__all__'" :cx="node.cx" :cy="node.cy" class="sync-wave" />

        <rect
          class="bldg-outline"
          :x="node.x"
          :y="node.y"
          :width="node.w"
          :height="node.h"
          rx="8"
          :fill="strokeFor(node.tone)"
          fill-opacity="0.12"
          :stroke="strokeFor(node.tone)"
          stroke-width="1.6"
        />
        <!-- 建筑内部制图辅助线 -->
        <line
          :x1="node.x + 14"
          :y1="node.y + 28"
          :x2="node.x + node.w - 14"
          :y2="node.y + 28"
          stroke="var(--map-inner-line)"
          stroke-width="1"
        />

        <!-- 建筑名称与实时指标 -->
        <text :x="node.cx" :y="node.cy - 4" text-anchor="middle" class="svg-bldg-title">{{ node.label }}</text>
        <text :x="node.cx" :y="node.cy + 18" text-anchor="middle" class="svg-bldg-sub">{{ node.subline }}</text>

        <!-- 右上角语义状态标 -->
        <rect
          :x="node.x + node.w - 78"
          :y="node.y - 10"
          width="70"
          height="20"
          rx="5"
          :fill="strokeFor(node.tone)"
        />
        <text :x="node.x + node.w - 43" :y="node.y + 4" text-anchor="middle" class="svg-badge">{{ node.badge }}</text>
      </g>

      <!-- 底部态势中枢锚点 -->
      <g>
        <rect :x="layout.hub.x - 54" :y="layout.hub.y - 13" width="108" height="26" rx="13" fill="var(--surface-solid)" stroke="var(--border-strong)" />
        <text :x="layout.hub.x" :y="layout.hub.y + 4" text-anchor="middle" class="svg-hub">态势汇聚中枢</text>
      </g>
    </svg>
  </div>
</template>

<style scoped>
.vector-stage {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
}
.campus-svg {
  width: 100%;
  height: 100%;
  max-height: 100%;
  overflow: visible;
}
.svg-region-label {
  fill: var(--text-2);
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 0.04em;
}
.svg-bldg-title {
  fill: var(--text-1);
  font-size: 14px;
  font-weight: 600;
}
.svg-bldg-sub {
  fill: var(--text-2);
  font-size: 11px;
  font-variant-numeric: tabular-nums;
}
.svg-badge {
  fill: #ffffff;
  font-size: 10.5px;
  font-weight: 600;
}
.svg-hub {
  fill: var(--text-2);
  font-size: 11px;
  font-weight: 500;
}
.bldg-group {
  cursor: pointer;
  transition: opacity 0.22s ease;
  outline: none;
}
.bldg-outline {
  transition: fill-opacity 0.18s ease, stroke-width 0.18s ease;
}
.bldg-group:hover .bldg-outline,
.bldg-group:focus-visible .bldg-outline {
  fill-opacity: 0.24;
  stroke-width: 2.2;
}
.bldg-group.active .bldg-outline {
  fill-opacity: 0.3;
  stroke-width: 2.6;
}

@keyframes flowDash {
  to { stroke-dashoffset: -28; }
}
.flow-line {
  stroke-dasharray: 5 5;
  animation: flowDash 1.8s linear infinite;
  pointer-events: none;
}

@keyframes pulseRing {
  0% { r: 8; opacity: 0.65; stroke-width: 1.8; }
  100% { r: 46; opacity: 0; stroke-width: 0.4; }
}
.pulse-ring {
  fill: none;
  animation: pulseRing 2.8s ease-out infinite;
  pointer-events: none;
}
.pulse-ring.delay {
  animation-delay: 1.4s;
}

@keyframes syncWave {
  0% { r: 10; opacity: 0.9; stroke: var(--c-ok); stroke-width: 2.4; }
  100% { r: 76; opacity: 0; stroke: var(--c-ok); stroke-width: 0.4; }
}
.sync-wave {
  fill: none;
  animation: syncWave 1.05s ease-out forwards;
  pointer-events: none;
}
</style>
