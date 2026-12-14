<script setup lang="ts">
import { computed } from "vue";

export interface RingSegment {
  label: string;
  value: number;
  color: string;
}

const props = defineProps<{
  title: string;
  centerValue: string;
  centerLabel: string;
  segments: RingSegment[];
}>();

const RADIUS = 36;
const CIRCUMFERENCE = 2 * Math.PI * RADIUS;

const total = computed(() => props.segments.reduce((sum, item) => sum + Math.max(0, item.value), 0));

const arcs = computed(() => {
  if (total.value <= 0) return [];
  let offset = 0;
  return props.segments
    .filter((item) => item.value > 0)
    .map((item) => {
      const length = (item.value / total.value) * CIRCUMFERENCE;
      const arc = {
        ...item,
        dashArray: `${length} ${Math.max(0, CIRCUMFERENCE - length)}`,
        dashOffset: -offset,
      };
      offset += length;
      return arc;
    });
});
</script>

<template>
  <div class="ring-chart" role="img" :aria-label="`${title}：${centerValue} ${centerLabel}`">
    <svg viewBox="0 0 100 100" class="ring-svg">
      <circle cx="50" cy="50" :r="RADIUS" fill="none" stroke="rgba(255,255,255,0.1)" stroke-width="10" />
      <circle
        v-for="arc in arcs"
        :key="arc.label"
        cx="50"
        cy="50"
        :r="RADIUS"
        fill="none"
        :stroke="arc.color"
        stroke-width="10"
        :stroke-dasharray="arc.dashArray"
        :stroke-dashoffset="arc.dashOffset"
        transform="rotate(-90 50 50)"
      />
    </svg>
    <div class="ring-center">
      <strong>{{ centerValue }}</strong>
      <span>{{ centerLabel }}</span>
    </div>
  </div>
</template>

<style scoped>
.ring-chart {
  position: relative;
  width: 112px;
  height: 112px;
  margin: 0 auto;
}
.ring-svg {
  width: 100%;
  height: 100%;
  display: block;
}
.ring-center {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  pointer-events: none;
}
.ring-center strong {
  font-size: 18px;
  line-height: 1.1;
  color: var(--display-ink-1);
  font-variant-numeric: tabular-nums;
}
.ring-center span {
  font-size: 10px;
  color: var(--display-ink-3);
  margin-top: 2px;
}
</style>
