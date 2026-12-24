<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as echarts from "echarts/core";
import { LineChart, type LineSeriesOption } from "echarts/charts";
import {
  GridComponent,
  TooltipComponent,
  type GridComponentOption,
  type TooltipComponentOption,
} from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";
import type { ComplianceTrendDay } from "./api";

echarts.use([LineChart, GridComponent, TooltipComponent, CanvasRenderer]);

type TrendOption = echarts.ComposeOption<
  LineSeriesOption | GridComponentOption | TooltipComponentOption
>;

const props = defineProps<{
  days: ComplianceTrendDay[];
  mode: "rate" | "gap";
}>();

const hostRef = ref<HTMLElement | null>(null);
let chart: echarts.ECharts | null = null;
let resizeObserver: ResizeObserver | null = null;
let themeObserver: MutationObserver | null = null;

function cssVar(name: string, fallback: string): string {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim() || fallback;
}

function render() {
  if (!chart) return;
  const text1 = cssVar("--text-1", "#0f172a");
  const text2 = cssVar("--text-2", "#475569");
  const border = cssVar("--border", "rgba(148,163,184,0.28)");
  const surface = cssVar("--surface-solid", "#0f172a");
  const accent = props.mode === "rate" ? cssVar("--accent", "#2563eb") : "#f59e0b";

  const labels = props.days.map((d) => d.date.slice(5));
  const values =
    props.mode === "rate"
      ? props.days.map((d) =>
          d.inspectionsDue > 0 ? Math.round((d.inspectionsOnTime / d.inspectionsDue) * 1000) / 10 : 100,
        )
      : props.days.map((d) => d.gapCount);

  const option: TrendOption = {
    backgroundColor: "transparent",
    grid: { left: 6, right: 6, top: 8, bottom: 20, containLabel: true },
    tooltip: {
      trigger: "axis",
      backgroundColor: surface,
      borderColor: border,
      textStyle: { color: text1, fontSize: 11 },
      formatter: (params: unknown) => {
        const list = Array.isArray(params) ? params : [params];
        const first = list[0] as { dataIndex?: number } | undefined;
        const day = first?.dataIndex != null ? props.days[first.dataIndex] : undefined;
        if (!day) return "";
        const rate =
          day.inspectionsDue > 0
            ? Math.round((day.inspectionsOnTime / day.inspectionsDue) * 1000) / 10
            : 100;
        return [
          `<b>${day.date}</b>`,
          `按期率：${rate}%`,
          `配备缺口：${day.gapCount} 台`,
          `超期整改：${day.overdueRemediations} 项`,
        ].join("<br/>");
      },
    },
    xAxis: {
      type: "category",
      data: labels,
      boundaryGap: false,
      axisLine: { lineStyle: { color: border } },
      axisTick: { show: false },
      axisLabel: { color: text2, fontSize: 9.5, interval: Math.max(0, Math.floor(labels.length / 4) - 1) },
    },
    yAxis: {
      type: "value",
      min: props.mode === "rate" ? 0 : undefined,
      max: props.mode === "rate" ? 100 : undefined,
      minInterval: props.mode === "gap" ? 1 : undefined,
      splitNumber: 2,
      axisLabel: { color: text2, fontSize: 9.5, formatter: props.mode === "rate" ? "{value}%" : "{value}" },
      splitLine: { lineStyle: { color: border, type: "dashed" } },
    },
    series: [
      {
        type: "line",
        data: values,
        smooth: true,
        showSymbol: false,
        lineStyle: { color: accent, width: 1.8 },
        itemStyle: { color: accent },
        areaStyle: { color: accent, opacity: 0.14 },
      },
    ],
  };
  chart.setOption(option, true);
}

onMounted(() => {
  if (!hostRef.value) return;
  chart = echarts.init(hostRef.value);
  render();
  resizeObserver = new ResizeObserver(() => chart?.resize());
  resizeObserver.observe(hostRef.value);
  themeObserver = new MutationObserver(() => render());
  themeObserver.observe(document.documentElement, {
    attributes: true,
    attributeFilter: ["data-theme", "class"],
  });
});

watch(() => [props.days, props.mode], render, { deep: true });

onBeforeUnmount(() => {
  themeObserver?.disconnect();
  resizeObserver?.disconnect();
  chart?.dispose();
  chart = null;
});
</script>

<template>
  <div ref="hostRef" class="trend-chart-host" role="img" :aria-label="mode === 'rate' ? '30天按期率趋势图' : '30天配备缺口趋势图'" />
</template>

<style scoped>
.trend-chart-host {
  width: 100%;
  height: 92px;
}
</style>
