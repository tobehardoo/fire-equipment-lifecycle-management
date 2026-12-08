<script lang="ts" setup>
import type { AnalysisOverviewItem } from '@vben/common-ui';
import type { EchartsUIType } from '@vben/plugins/echarts';
import type { TabOption } from '@vben/types';

import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';

import {
  AnalysisChartCard,
  AnalysisChartsTabs,
  AnalysisOverview,
} from '@vben/common-ui';
import {
  SvgBellIcon,
  SvgCakeIcon,
  SvgCardIcon,
  SvgDownloadIcon,
} from '@vben/icons';
import { EchartsUI, useEcharts } from '@vben/plugins/echarts';

import { fetchRiskReport, type RiskReport } from '@legacy-admin/api/compliance';
import {
  fetchCoverage,
  fetchTrends,
  type CoverageReport,
  type TrendReport,
} from '@legacy-admin/api/complianceOperations';
import { RISK_LABELS, type RiskLevel } from '@shared/src/risk';

import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';

defineOptions({ name: 'FireSafetyOverviewDashboard' });

const router = useRouter();

const loading = ref(false);
const error = ref('');
const regions = ref<RegionNode[]>([]);
const selectedRegionCode = ref<string>('all');

const riskReport = ref<RiskReport | null>(null);
const coverageReport = ref<CoverageReport | null>(null);
const trendReport = ref<TrendReport | null>(null);

const trendChartRef = ref<EchartsUIType>();
const coverageChartRef = ref<EchartsUIType>();
const riskPieRef = ref<EchartsUIType>();
const dueBarRef = ref<EchartsUIType>();
const locationBarRef = ref<EchartsUIType>();

const { renderEcharts: renderTrendChart } = useEcharts(trendChartRef);
const { renderEcharts: renderCoverageChart } = useEcharts(coverageChartRef);
const { renderEcharts: renderRiskPie } = useEcharts(riskPieRef);
const { renderEcharts: renderDueBar } = useEcharts(dueBarRef);
const { renderEcharts: renderLocationBar } = useEcharts(locationBarRef);

const chartTabs: TabOption[] = [
  { label: '点位配备达标对比（点击柱子下钻）', value: 'coverage' },
  { label: '近 30 天合规趋势', value: 'trends' },
];

const regionOptions = computed(() => [
  { label: '全机构总览', value: 'all' },
  ...regions.value.map((r) => ({ label: r.name, value: r.code })),
]);

// 点位 ID -> 区域编码 映射，用于点击点位柱子精准跳到对应区域页面
const locationToRegionCode = computed(() => {
  const map = new Map<number, string>();
  for (const r of regions.value) {
    for (const b of r.buildings) {
      for (const l of b.locations) {
        map.set(l.id, r.code);
      }
    }
  }
  return map;
});

const allowedLocationIds = computed<null | Set<number>>(() => {
  if (selectedRegionCode.value === 'all') return null;
  const region = regions.value.find((r) => r.code === selectedRegionCode.value);
  if (!region) return null;
  return new Set(region.buildings.flatMap((b) => b.locations.map((l) => l.id)));
});

const filteredCoverageLocations = computed(() => {
  const all = coverageReport.value?.locations ?? [];
  if (!allowedLocationIds.value) return all;
  return all.filter((l) => allowedLocationIds.value!.has(l.locationId));
});

const filteredRiskLocations = computed(() => {
  const all = riskReport.value?.locations ?? [];
  if (!allowedLocationIds.value) return all;
  return all.filter((l) => l.locationId != null && allowedLocationIds.value!.has(l.locationId));
});

function targetRegionForDrilldown(locationId?: null | number): string {
  if (locationId != null && locationToRegionCode.value.has(locationId)) {
    return locationToRegionCode.value.get(locationId)!;
  }
  if (selectedRegionCode.value !== 'all') return selectedRegionCode.value;
  return regions.value[0]?.code ?? '';
}

function goEquipment(query: Record<string, string>, locationId?: null | number) {
  const code = targetRegionForDrilldown(locationId);
  const path = code ? `/region/${code}/equipment` : '/equipment';
  void router.push({ path, query });
}

function goCoverage(locationId?: null | number) {
  const code = targetRegionForDrilldown(locationId);
  const path = code ? `/region/${code}/coverage` : '/coverage';
  void router.push({
    path,
    query: locationId != null ? { locationId: String(locationId) } : {},
  });
}

const overviewItems = computed<AnalysisOverviewItem[]>(() => {
  const report = riskReport.value;
  const counts = report?.riskCounts;
  const total = report?.total ?? 0;
  const okCount = counts?.ok ?? 0;
  const highRisk = (counts?.over ?? 0) + (counts?.aged ?? 0) + (counts?.noloc ?? 0);
  const due7 = report?.dueWindows?.[7] ?? 0;
  const dueTotal =
    (report?.dueWindows?.[7] ?? 0) +
    (report?.dueWindows?.[15] ?? 0) +
    (report?.dueWindows?.[30] ?? 0);

  const locs = filteredCoverageLocations.value;
  const totalGap = locs.reduce((sum, l) => sum + (l.gapCount ?? 0), 0);
  const compliantLocs = locs.filter((l) => (l.gapCount ?? 0) <= 0).length;

  return [
    {
      icon: SvgCardIcon,
      title: '正常在用器材',
      totalTitle: '在册器材总量',
      totalValue: total,
      value: okCount,
    },
    {
      icon: SvgBellIcon,
      title: '需处置高风险',
      totalTitle: '超期 / 超龄 / 未落位',
      totalValue: highRisk,
      value: highRisk,
    },
    {
      icon: SvgDownloadIcon,
      title: '7 天内紧急临期',
      totalTitle: '30 天临期预警合计',
      totalValue: dueTotal,
      value: due7,
    },
    {
      icon: SvgCakeIcon,
      title: '配备达标点位',
      totalTitle: `点位总数（缺口 ${totalGap} 台）`,
      totalValue: locs.length,
      value: compliantLocs,
    },
  ];
});

const riskPieOrder: RiskLevel[] = ['over', 'aged', 'noloc', 'soon', 'ok'];

async function drawAllCharts() {
  const locs = filteredCoverageLocations.value.slice(0, 12);
  if (coverageChartRef.value) {
    const inst = await renderCoverageChart({
      grid: { bottom: 28, containLabel: true, left: 16, right: 16, top: 36 },
      legend: { data: ['应配标准', '实际可用', '配备缺口'], top: 4 },
      series: [
        {
          barMaxWidth: 24,
          data: locs.map((l) => l.requiredCount),
          itemStyle: { borderRadius: [4, 4, 0, 0], color: '#94a3b8' },
          name: '应配标准',
          type: 'bar',
        },
        {
          barMaxWidth: 24,
          data: locs.map((l) => l.availableCount),
          itemStyle: { borderRadius: [4, 4, 0, 0], color: '#3b82f6' },
          name: '实际可用',
          type: 'bar',
        },
        {
          barMaxWidth: 24,
          data: locs.map((l) => l.gapCount),
          itemStyle: { borderRadius: [4, 4, 0, 0], color: '#ef4444' },
          name: '配备缺口',
          type: 'bar',
        },
      ],
      tooltip: { axisPointer: { type: 'shadow' }, trigger: 'axis' },
      xAxis: {
        axisLabel: { interval: 0, rotate: locs.length > 6 ? 20 : 0 },
        data: locs.map((l) => l.locationName),
        type: 'category',
      },
      yAxis: { minInterval: 1, type: 'value' },
    });
    inst?.off('click');
    inst?.on('click', (params: any) => {
      const target = locs[params?.dataIndex];
      if (target) goCoverage(target.locationId);
    });
  }

  const trends = trendReport.value?.days ?? [];
  if (trendChartRef.value) {
    await renderTrendChart({
      grid: { bottom: 24, containLabel: true, left: 16, right: 16, top: 36 },
      legend: { data: ['应检任务', '按时完成', '配备缺口', '逾期整改'], top: 4 },
      series: [
        {
          areaStyle: { opacity: 0.14 },
          data: trends.map((d) => d.inspectionsDue),
          itemStyle: { color: '#3b82f6' },
          name: '应检任务',
          smooth: true,
          type: 'line',
        },
        {
          areaStyle: { opacity: 0.14 },
          data: trends.map((d) => d.inspectionsOnTime),
          itemStyle: { color: '#10b981' },
          name: '按时完成',
          smooth: true,
          type: 'line',
        },
        {
          data: trends.map((d) => d.gapCount),
          itemStyle: { color: '#f59e0b' },
          name: '配备缺口',
          smooth: true,
          type: 'line',
        },
        {
          data: trends.map((d) => d.overdueRemediations),
          itemStyle: { color: '#ef4444' },
          name: '逾期整改',
          smooth: true,
          type: 'line',
        },
      ],
      tooltip: { trigger: 'axis' },
      xAxis: {
        boundaryGap: false,
        data: trends.map((d) => d.date.slice(5)),
        type: 'category',
      },
      yAxis: { minInterval: 1, type: 'value' },
    });
  }

  const counts = riskReport.value?.riskCounts;
  if (riskPieRef.value) {
    const pieColors: Record<RiskLevel, string> = {
      aged: '#f97316',
      noloc: '#8b5cf6',
      ok: '#10b981',
      over: '#ef4444',
      soon: '#f59e0b',
    };
    const inst = await renderRiskPie({
      legend: { bottom: 0, left: 'center' },
      series: [
        {
          avoidLabelOverlap: true,
          center: ['50%', '44%'],
          cursor: 'pointer',
          data: riskPieOrder.map((key) => ({
            itemStyle: { color: pieColors[key] },
            name: RISK_LABELS[key],
            riskKey: key,
            value: counts?.[key] ?? 0,
          })),
          itemStyle: { borderColor: '#fff', borderRadius: 6, borderWidth: 2 },
          label: { show: false },
          name: '风险分布',
          radius: ['42%', '68%'],
          type: 'pie',
        },
      ],
      tooltip: { formatter: '{b}: {c} 台 ({d}%)<br/>点击下钻查看台账', trigger: 'item' },
    });
    inst?.off('click');
    inst?.on('click', (params: any) => {
      const riskKey = params?.data?.riskKey as RiskLevel | undefined;
      if (riskKey) goEquipment({ riskLevel: riskKey });
    });
  }

  const due = riskReport.value?.dueWindows;
  if (dueBarRef.value) {
    const inst = await renderDueBar({
      grid: { bottom: 20, containLabel: true, left: 12, right: 16, top: 20 },
      series: [
        {
          barMaxWidth: 36,
          cursor: 'pointer',
          data: [
            { itemStyle: { borderRadius: [6, 6, 0, 0], color: '#ef4444' }, value: due?.[7] ?? 0 },
            { itemStyle: { borderRadius: [6, 6, 0, 0], color: '#f59e0b' }, value: due?.[15] ?? 0 },
            { itemStyle: { borderRadius: [6, 6, 0, 0], color: '#3b82f6' }, value: due?.[30] ?? 0 },
          ],
          label: { position: 'top', show: true },
          type: 'bar',
        },
      ],
      tooltip: { formatter: '{b}: {c} 台<br/>点击下钻查看临期台账', trigger: 'axis' },
      xAxis: { data: ['0–7 天', '8–15 天', '16–30 天'], type: 'category' },
      yAxis: { minInterval: 1, type: 'value' },
    });
    inst?.off('click');
    inst?.on('click', () => {
      goEquipment({ riskLevel: 'soon' });
    });
  }

  const topLocs = [...filteredRiskLocations.value]
    .sort((a, b) => b.attentionCount - a.attentionCount || b.total - a.total)
    .slice(0, 6)
    .reverse();
  if (locationBarRef.value) {
    const inst = await renderLocationBar({
      grid: { bottom: 16, containLabel: true, left: 10, right: 24, top: 16 },
      series: [
        {
          barMaxWidth: 16,
          cursor: 'pointer',
          data: topLocs.map((l) => l.attentionCount),
          itemStyle: { borderRadius: [0, 6, 6, 0], color: '#f97316' },
          label: { position: 'right', show: true },
          name: '异常台数',
          type: 'bar',
        },
      ],
      tooltip: { formatter: '{b}: {c} 台异常<br/>点击进入该点位台账', trigger: 'axis' },
      xAxis: { minInterval: 1, type: 'value' },
      yAxis: { data: topLocs.map((l) => l.locationName), type: 'category' },
    });
    inst?.off('click');
    inst?.on('click', (params: any) => {
      const target = topLocs[params?.dataIndex];
      if (target?.locationId != null) {
        goEquipment({ locationId: String(target.locationId) }, target.locationId);
      }
    });
  }
}

async function loadAll() {
  loading.value = true;
  error.value = '';
  const controller = new AbortController();
  try {
    const [tree, risk, coverage, trends] = await Promise.all([
      fetchSpatialTree(false).catch(() => [] as RegionNode[]),
      fetchRiskReport(
        { current: 1, dueWindow: null, locationId: null, modelId: null, riskLevel: null, size: 1 },
        controller.signal,
      ),
      fetchCoverage(undefined, controller.signal),
      fetchTrends(30, null, controller.signal),
    ]);
    regions.value = tree;
    riskReport.value = risk;
    coverageReport.value = coverage;
    trendReport.value = trends;
    await nextTick();
    await drawAllCharts();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '无法加载看板数据';
  } finally {
    loading.value = false;
  }
}

watch(
  [selectedRegionCode, trendChartRef, coverageChartRef, riskPieRef, dueBarRef, locationBarRef],
  () => {
    if (riskReport.value || coverageReport.value || trendReport.value) {
      void nextTick().then(() => drawAllCharts());
    }
  },
);

onMounted(() => {
  void loadAll();
});
</script>

<template>
  <div class="p-5">
    <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
      <a-segmented
        v-if="regionOptions.length > 1"
        v-model:value="selectedRegionCode"
        :options="regionOptions"
      />
      <div class="flex items-center gap-3 text-xs text-gray-500">
        <span>提示：点击任意柱状图或饼图扇区，可直接下钻跳转到对应区域明细页面</span>
        <a-button :loading="loading" size="small" @click="loadAll">刷新看板</a-button>
      </div>
    </div>

    <a-alert
      v-if="error"
      :message="error"
      class="mb-4"
      closable
      show-icon
      type="error"
    />

    <AnalysisOverview :items="overviewItems" />

    <AnalysisChartsTabs :tabs="chartTabs" class="mt-5">
      <template #coverage>
        <div class="h-[310px] w-full">
          <EchartsUI ref="coverageChartRef" />
        </div>
      </template>
      <template #trends>
        <div class="h-[310px] w-full">
          <EchartsUI ref="trendChartRef" />
        </div>
      </template>
    </AnalysisChartsTabs>

    <div class="mt-5 w-full md:flex">
      <AnalysisChartCard class="mt-5 md:mr-4 md:mt-0 md:w-1/3" title="器材风险等级分布（点击下钻）">
        <div class="h-[270px] w-full">
          <EchartsUI ref="riskPieRef" />
        </div>
      </AnalysisChartCard>
      <AnalysisChartCard class="mt-5 md:mr-4 md:mt-0 md:w-1/3" title="临期处置时间窗口（点击下钻）">
        <div class="h-[270px] w-full">
          <EchartsUI ref="dueBarRef" />
        </div>
      </AnalysisChartCard>
      <AnalysisChartCard class="mt-5 md:mt-0 md:w-1/3" title="重点风险点位排行（点击下钻）">
        <div class="h-[270px] w-full">
          <EchartsUI ref="locationBarRef" />
        </div>
      </AnalysisChartCard>
    </div>
  </div>
</template>
