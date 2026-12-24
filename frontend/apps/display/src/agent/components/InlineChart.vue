<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from "vue";
import * as echarts from "echarts/core";
import { BarChart, LineChart, PieChart, type BarSeriesOption, type LineSeriesOption, type PieSeriesOption } from "echarts/charts";
import {
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
  type GridComponentOption,
  type LegendComponentOption,
  type TitleComponentOption,
  type TooltipComponentOption,
} from "echarts/components";
import { CanvasRenderer } from "echarts/renderers";

echarts.use([
  BarChart,
  LineChart,
  PieChart,
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
  CanvasRenderer,
]);

type InlineEChartsOption = echarts.ComposeOption<
  | BarSeriesOption
  | LineSeriesOption
  | PieSeriesOption
  | GridComponentOption
  | LegendComponentOption
  | TitleComponentOption
  | TooltipComponentOption
>;

export interface InlineChartSpec {
  type: "bar" | "line" | "pie";
  title?: string;
  unit?: string;
  xAxis?: string[];
  series?: Array<{
    name: string;
    data: Array<number | { name: string; value: number }>;
  }>;
  items?: Array<{ name: string; value: number }>;
}

const props = defineProps<{ spec: InlineChartSpec }>();
const hostRef = ref<HTMLElement | null>(null);
let chart: echarts.ECharts | null = null;
let resizeObserver: ResizeObserver | null = null;
let themeObserver: MutationObserver | null = null;

const PALETTE = ["#2563eb", "#f59e0b", "#ef4444", "#10b981", "#8b5cf6", "#06b6d4"];

function cssVar(name: string, fallback: string): string {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim() || fallback;
}

function buildOption(spec: InlineChartSpec): InlineEChartsOption {
  const text1 = cssVar("--text-1", "#0f172a");
  const text2 = cssVar("--text-2", "#475569");
  const border = cssVar("--border", "#e2e8f0");
  const surface = cssVar("--surface-solid", "#ffffff");
  const unit = spec.unit ? ` ${spec.unit}` : "";

  const base: InlineEChartsOption = {
    color: PALETTE,
    backgroundColor: "transparent",
    title: spec.title
      ? {
          text: spec.title,
          left: 8,
          top: 6,
          textStyle: { color: text1, fontSize: 12.5, fontWeight: 600 },
        }
      : undefined,
    tooltip: {
      trigger: spec.type === "pie" ? "item" : "axis",
      backgroundColor: surface,
      borderColor: border,
      textStyle: { color: text1, fontSize: 12 },
      valueFormatter: (v) => `${v}${unit}`,
    },
  };

  if (spec.type === "pie") {
    const rawData =
      spec.items
      ?? spec.series?.[0]?.data?.filter(
        (d): d is { name: string; value: number } => typeof d === "object" && d !== null && "value" in d,
      )
      ?? [];
    return {
      ...base,
      legend: {
        bottom: 4,
        itemWidth: 10,
        itemHeight: 10,
        textStyle: { color: text2, fontSize: 11 },
      },
      series: [
        {
          name: spec.series?.[0]?.name || spec.title || "分布",
          type: "pie",
          radius: ["40%", "66%"],
          center: ["50%", spec.title ? "50%" : "46%"],
          label: { color: text2, fontSize: 11, formatter: `{b}: {c}${unit}` },
          data: rawData,
        },
      ],
    };
  }

  const seriesList = (spec.series ?? []).map((s) => ({
    name: s.name,
    type: spec.type,
    data: s.data,
    smooth: spec.type === "line",
    barMaxWidth: 28,
    itemStyle: spec.type === "bar" ? { borderRadius: [4, 4, 0, 0] } : undefined,
  }));

  return {
    ...base,
    legend:
      seriesList.length > 1
        ? {
            top: spec.title ? 28 : 4,
            itemWidth: 10,
            itemHeight: 10,
            textStyle: { color: text2, fontSize: 11 },
          }
        : undefined,
    grid: {
      left: 12,
      right: 16,
      top: spec.title ? (seriesList.length > 1 ? 54 : 38) : 20,
      bottom: 12,
      containLabel: true,
    },
    xAxis: {
      type: "category",
      data: spec.xAxis ?? [],
      axisLabel: { color: text2, fontSize: 11, interval: 0, hideOverlap: true },
      axisLine: { lineStyle: { color: border } },
      axisTick: { show: false },
    },
    yAxis: {
      type: "value",
      minInterval: 1,
      axisLabel: { color: text2, fontSize: 11 },
      splitLine: { lineStyle: { color: border, type: "dashed" } },
    },
    series: seriesList,
  };
}

function render() {
  if (!chart) return;
  chart.setOption(buildOption(props.spec), true);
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

watch(() => props.spec, render, { deep: true });

onBeforeUnmount(() => {
  themeObserver?.disconnect();
  resizeObserver?.disconnect();
  chart?.dispose();
  chart = null;
});
</script>

<template>
  <div class="inline-chart-card">
    <div ref="hostRef" class="inline-chart-canvas" role="img" :aria-label="spec.title || '统计图表'" />
  </div>
</template>

<style scoped>
.inline-chart-card {
  margin: 0.75em 0;
  padding: 6px 8px 4px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--surface-solid);
}
.inline-chart-canvas {
  width: 100%;
  height: 230px;
}
</style>
