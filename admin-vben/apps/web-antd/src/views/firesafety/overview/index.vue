<script lang="ts" setup>
import type { AnalysisOverviewItem } from '@vben/common-ui';
import type { EchartsUIType } from '@vben/plugins/echarts';
import type { TabOption } from '@vben/types';

import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';

import {
  AnalysisChartCard,
  AnalysisChartsTabs,
  AnalysisOverview,
} from '@vben/common-ui';
import {
  createIconifyIcon,
} from '@vben/icons';
import { EchartsUI, useEcharts } from '@vben/plugins/echarts';
import { usePreferences } from '@vben/preferences';

import { useRole } from '@legacy-admin/hooks/useRole';
import { requestResult } from '@shared/src/http';
import { toQuery } from '@shared/src/result';
import { RISK_LABELS, type RiskLevel } from '@shared/src/risk';

import {
  fetchScopedCoverage,
  fetchScopedRiskReport,
  fetchScopedTrends,
  type CoverageReport,
  type RiskReport,
  type TrendReport,
} from '#/api/firesafety/compliance';
import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';
import { findRegionByCode, resolveDrilldownPath } from '#/utils/spatial';

defineOptions({ name: 'FireSafetyOverviewDashboard' });

interface RoleTodoCard {
  count: number;
  key: string;
  label: string;
  path: string;
  query?: Record<string, string>;
}

const IconEquipmentOk = createIconifyIcon('lucide:shield-check');
const IconHighRisk = createIconifyIcon('lucide:alert-triangle');
const IconDueSoon = createIconifyIcon('lucide:clock-3');
const IconCoverageOk = createIconifyIcon('lucide:check-circle-2');

const router = useRouter();
const { can } = useRole();
const { isDark } = usePreferences();

const loading = ref(false);
const error = ref('');
const regions = ref<RegionNode[]>([]);
const selectedRegionCode = ref<string>('all');

const riskReport = ref<RiskReport | null>(null);
const coverageReport = ref<CoverageReport | null>(null);
const trendReport = ref<TrendReport | null>(null);
const roleTodos = ref<RoleTodoCard[]>([]);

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

let activeController: AbortController | undefined;
let loadSeq = 0;

const chartTabs: TabOption[] = [
  { label: '点位配备达标对比（点击柱子下钻）', value: 'coverage' },
  { label: '近 30 天合规趋势', value: 'trends' },
];

const regionOptions = computed(() => [
  { label: '全机构总览', value: 'all' },
  ...regions.value.map((r) => ({ label: r.name, value: r.code })),
]);

const activeRegion = computed(() =>
  selectedRegionCode.value === 'all'
    ? undefined
    : findRegionByCode(regions.value, selectedRegionCode.value),
);

const activeRegionId = computed(() => activeRegion.value?.id ?? null);

function goEquipment(query: Record<string, string>, locationId?: null | number) {
  const path = resolveDrilldownPath(
    regions.value,
    selectedRegionCode.value,
    locationId,
    'equipment',
    '/equipment',
  );
  void router.push({ path, query });
}

function goCoverage(locationId?: null | number) {
  const path = resolveDrilldownPath(
    regions.value,
    selectedRegionCode.value,
    locationId,
    'coverage',
    '/coverage',
  );
  void router.push({
    path,
    query: locationId != null ? { locationId: String(locationId) } : {},
  });
}

function targetModulePath(leaf: string, globalPath: string): string {
  return selectedRegionCode.value !== 'all'
    ? `/region/${selectedRegionCode.value}/${leaf}`
    : globalPath;
}

const lifecycleModules = computed(() => {
  const items = [
    { key: 'purchase', label: '采购流程', path: targetModulePath('purchase', '/purchase-workbench'), allow: can('request.view') || can('order.view') },
    { key: 'equipment', label: '器材台账', path: targetModulePath('equipment', '/equipment'), allow: can('equipment.view') },
    { key: 'coverage', label: '点位配备', path: targetModulePath('coverage', '/coverage'), allow: can('dashboard.view') },
    { key: 'inspection', label: '巡检与整改', path: targetModulePath('inspection', '/inspection-workbench'), allow: can('todo.view') || can('inspection.view') || can('remediation.view') },
    { key: 'maintenance', label: '维保管理', path: targetModulePath('maintenance', '/maintenance-workbench'), allow: can('equipment.view') || can('todo.view') },
    { key: 'facility-ops', label: '设施运行与停用', path: targetModulePath('facility-operations', '/facility-operations'), allow: can('facility.view') },
    { key: 'facility-catalog', label: '消防设施档案', path: targetModulePath('facility-catalog', '/facility-catalog'), allow: can('facility.view') || can('facility.catalog.manage') },
  ];
  return items.filter((item) => item.allow);
});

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

  const locs = coverageReport.value?.locations ?? [];
  const configuredLocs = locs.filter((l) => (l.requiredCount ?? 0) > 0);
  const totalGap = locs.reduce((sum, l) => sum + (l.gapCount ?? 0), 0);
  const compliantLocs = configuredLocs.filter((l) => (l.gapCount ?? 0) <= 0).length;

  return [
    {
      icon: IconEquipmentOk,
      title: '正常在用器材',
      totalTitle: '在册器材总量',
      totalValue: total,
      value: okCount,
    },
    {
      icon: IconHighRisk,
      title: '需处置高风险',
      totalTitle: `超期 ${counts?.over ?? 0} · 超龄 ${counts?.aged ?? 0} · 缺位 ${counts?.noloc ?? 0}`,
      totalValue: total,
      value: highRisk,
    },
    {
      icon: IconDueSoon,
      title: '7 天内紧急到期',
      totalTitle: '30 天到期预警合计',
      totalValue: dueTotal,
      value: due7,
    },
    {
      icon: IconCoverageOk,
      title: '配备达标点位',
      totalTitle: `已配标准点位（缺口 ${totalGap} 台）`,
      totalValue: configuredLocs.length,
      value: compliantLocs,
    },
  ];
});

const riskPieOrder: RiskLevel[] = ['over', 'aged', 'noloc', 'soon', 'ok'];

async function drawAllCharts() {
  const pieBorder = isDark.value ? '#1f2937' : '#ffffff';
  const locs = [...(coverageReport.value?.locations ?? [])]
    .sort((a, b) => (b.gapCount ?? 0) - (a.gapCount ?? 0) || (b.requiredCount ?? 0) - (a.requiredCount ?? 0))
    .slice(0, 12);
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
      legend: { data: ['待巡检待办', '按期完成', '配备缺口', '超期未结整改'], top: 4 },
      series: [
        {
          areaStyle: { opacity: 0.14 },
          data: trends.map((d) => d.inspectionsDue),
          itemStyle: { color: '#3b82f6' },
          name: '待巡检待办',
          smooth: true,
          type: 'line',
        },
        {
          areaStyle: { opacity: 0.14 },
          data: trends.map((d) => d.inspectionsOnTime),
          itemStyle: { color: '#10b981' },
          name: '按期完成',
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
          name: '超期未结整改',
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
          itemStyle: { borderColor: pieBorder, borderRadius: 6, borderWidth: 2 },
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
  const dueWindows = [7, 15, 30] as const;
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
      tooltip: { formatter: '{b}: {c} 台<br/>点击下钻查看对应到期窗口台账', trigger: 'axis' },
      xAxis: { data: ['0–7 天', '8–15 天', '16–30 天'], type: 'category' },
      yAxis: { minInterval: 1, type: 'value' },
    });
    inst?.off('click');
    inst?.on('click', (params: any) => {
      const windowDays = dueWindows[params?.dataIndex];
      goEquipment(
        windowDays ? { dueWindow: String(windowDays), riskLevel: 'soon' } : { riskLevel: 'soon' },
      );
    });
  }

  const topLocs = [...(riskReport.value?.locations ?? [])]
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
          name: '待处置器材数',
          type: 'bar',
        },
      ],
      tooltip: { formatter: '{b}: {c} 台待处置<br/>点击进入该点位台账', trigger: 'axis' },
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

async function loadRoleTodos(regionId: null | number, signal: AbortSignal) {
  const qs = toQuery({ regionId });
  const tasks: Array<Promise<RoleTodoCard | null>> = [];

  if (can('todo.view')) {
    tasks.push(
      requestResult<{ pending: number }>(
        `/api/todos/count?${toQuery({ regionId, todoType: 'INSPECTION' })}`,
        { signal },
      )
        .then((res) => ({
          count: res.pending ?? 0,
          key: 'inspection-todo',
          label: '待巡检待办',
          path: targetModulePath('inspection', '/inspection-workbench'),
        }))
        .catch(() => null),
    );
  }
  if (can('request.approve')) {
    tasks.push(
      requestResult<{ total: number }>(
        `/api/purchase-requests/page?${toQuery({ current: 1, regionId, size: 1, status: 10 })}`,
        { signal },
      )
        .then((res) => ({
          count: res.total ?? 0,
          key: 'purchase-approve',
          label: '待审批采购',
          path: targetModulePath('purchase', '/purchase-workbench'),
          query: { stage: 'pending' },
        }))
        .catch(() => null),
    );
  }
  if (can('remediation.assign') || can('remediation.review')) {
    tasks.push(
      requestResult<{ total: number }>(
        `/api/remediations/page?${toQuery({ current: 1, open: true, regionId, size: 1 })}`,
        { signal },
      )
        .then((res) => ({
          count: res.total ?? 0,
          key: 'remediation-open',
          label: '待闭环整改',
          path: targetModulePath('inspection', '/inspection-workbench'),
          query: { stage: 'remediation' },
        }))
        .catch(() => null),
    );
  }
  if (can('facility.verify') || can('facility.approve')) {
    tasks.push(
      requestResult<Record<string, number>>(`/api/facility-cases/stage-counts?${qs}`, { signal })
        .then((res) => ({
          count: (res.INTAKE ?? 0) + (res.PLAN ?? 0),
          key: 'facility-plan',
          label: '待核实/审批停用',
          path: targetModulePath('facility-operations', '/facility-operations'),
        }))
        .catch(() => null),
    );
  }
  if (can('request.convert')) {
    tasks.push(
      requestResult<{ total: number }>(
        `/api/purchase-requests/page?${toQuery({ current: 1, regionId, size: 1, status: 20 })}`,
        { signal },
      )
        .then((res) => ({
          count: res.total ?? 0,
          key: 'purchase-convert',
          label: '待转采购单',
          path: targetModulePath('purchase', '/purchase-workbench'),
          query: { stage: 'approved' },
        }))
        .catch(() => null),
    );
  }
  if (can('order.receive')) {
    tasks.push(
      requestResult<{ total: number }>(
        `/api/purchase-orders/page?${toQuery({ current: 1, regionId, size: 1, status: 30 })}`,
        { signal },
      )
        .then((res) => ({
          count: res.total ?? 0,
          key: 'order-receive',
          label: '待入库采购单',
          path: targetModulePath('purchase', '/purchase-workbench'),
          query: { stage: 'purchasing' },
        }))
        .catch(() => null),
    );
  }

  const settled = await Promise.all(tasks);
  roleTodos.value = settled.filter((item): item is RoleTodoCard => item != null);
}

async function loadAll(reloadTree = false) {
  activeController?.abort();
  const controller = new AbortController();
  activeController = controller;
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    if (reloadTree || !regions.value.length) {
      regions.value = await fetchSpatialTree(false);
    }
    const regionId = activeRegionId.value;
    const [risk, coverage, trends] = await Promise.all([
      fetchScopedRiskReport(
        { current: 1, regionId, size: 1 },
        controller.signal,
      ),
      fetchScopedCoverage({ regionId }, controller.signal),
      fetchScopedTrends({ days: 30, regionId }, controller.signal),
      loadRoleTodos(regionId, controller.signal),
    ]);
    if (seq !== loadSeq) return;
    riskReport.value = risk;
    coverageReport.value = coverage;
    trendReport.value = trends;
    await nextTick();
    await drawAllCharts();
  } catch (cause) {
    if (controller.signal.aborted || seq !== loadSeq) return;
    error.value = cause instanceof Error ? cause.message : '无法加载看板数据';
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

watch(selectedRegionCode, () => {
  void loadAll(false);
});

watch(
  [isDark, trendChartRef, coverageChartRef, riskPieRef, dueBarRef, locationBarRef],
  () => {
    if (riskReport.value || coverageReport.value || trendReport.value) {
      void nextTick().then(() => drawAllCharts());
    }
  },
);

onMounted(() => {
  void loadAll(true);
});

onBeforeUnmount(() => {
  activeController?.abort();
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
      <div class="flex items-center gap-3 text-xs text-muted-foreground">
        <span>提示：点击柱状图或饼图扇区，可直接下钻至对应片区或台账明细</span>
        <a-button :loading="loading" size="small" @click="loadAll(true)">刷新看板</a-button>
      </div>
    </div>

    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" @close="error = ''">
      <template #action>
        <a-button size="small" @click="loadAll(false)">重试</a-button>
      </template>
    </a-alert>

    <a-card v-if="lifecycleModules.length" class="mb-4" size="small" title="全生命周期工作台">
      <div class="flex flex-wrap gap-2">
        <a-button
          v-for="mod in lifecycleModules"
          :key="mod.key"
          size="small"
          @click="router.push({ path: mod.path })"
        >
          {{ mod.label }}
        </a-button>
      </div>
    </a-card>

    <a-card v-if="roleTodos.length" class="mb-4" size="small" title="我的待办">
      <div class="flex flex-wrap gap-3">
        <a-button
          v-for="item in roleTodos"
          :key="item.key"
          :type="item.count > 0 ? 'primary' : 'default'"
          ghost
          size="small"
          @click="router.push({ path: item.path, query: item.query })"
        >
          {{ item.label }}：{{ item.count }}
        </a-button>
      </div>
    </a-card>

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
      <AnalysisChartCard class="mt-5 md:mr-4 md:mt-0 md:w-1/3" title="器材合规风险分布（点击下钻）">
        <div class="h-[270px] w-full">
          <EchartsUI ref="riskPieRef" />
        </div>
      </AnalysisChartCard>
      <AnalysisChartCard class="mt-5 md:mr-4 md:mt-0 md:w-1/3" title="到期处置时间窗口（点击下钻）">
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
