<script lang="ts" setup>
import type { AnalysisOverviewItem } from '@vben/common-ui';
import type { EchartsUIType } from '@vben/plugins/echarts';
import type { TabOption } from '@vben/types';

import { computed, defineAsyncComponent, nextTick, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';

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
import EquipmentDetailDrawer from '@legacy-admin/components/EquipmentDetailDrawer.vue';
import RiskBadge from '@legacy-admin/components/RiskBadge.vue';
import { LIFECYCLE_STATUS_LABELS, RISK_LABELS, type RiskLevel } from '@shared/src/risk';

defineOptions({ name: 'FireSafetyOverviewDashboard' });

const CoverageView = defineAsyncComponent(
  () => import('@legacy-admin/views/CoverageView.vue'),
);

const route = useRoute();
const router = useRouter();

const loading = ref(false);
const error = ref('');
const riskReport = ref<RiskReport | null>(null);
const coverageReport = ref<CoverageReport | null>(null);
const trendReport = ref<TrendReport | null>(null);

const selectedRisk = ref<RiskLevel | undefined>(undefined);
const detailTab = ref<'coverage' | 'items'>('items');
const drawer = reactive({ itemId: null as null | number, open: false });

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
  { label: '近 30 天合规趋势', value: 'trends' },
  { label: '点位配备达标对比', value: 'coverage' },
];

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

const itemColumns = [
  { dataIndex: 'equipmentNo', ellipsis: true, key: 'equipmentNo', title: '器材编号', width: 170 },
  { dataIndex: 'modelName', ellipsis: true, key: 'modelName', title: '型号', width: 150 },
  { dataIndex: 'locationName', ellipsis: true, key: 'locationName', title: '所属点位', width: 160 },
  { dataIndex: 'status', key: 'status', title: '状态', width: 96 },
  { dataIndex: 'riskLevel', key: 'riskLevel', title: '风险等级', width: 120 },
  { align: 'right' as const, dataIndex: 'daysToDue', key: 'daysToDue', title: '距到期(天)', width: 110 },
];

const riskOptions: Array<{ label: string; value: RiskLevel }> = [
  { label: '已超期', value: 'over' },
  { label: '超龄报废', value: 'aged' },
  { label: '未落位', value: 'noloc' },
  { label: '临期预警', value: 'soon' },
  { label: '正常', value: 'ok' },
];

function drawAllCharts() {
  const trends = trendReport.value?.days ?? [];
  if (trendChartRef.value) {
    renderTrendChart({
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

  const locs = (coverageReport.value?.locations ?? []).slice(0, 12);
  if (coverageChartRef.value) {
    renderCoverageChart({
      grid: { bottom: 28, containLabel: true, left: 16, right: 16, top: 36 },
      legend: { data: ['应配标准', '实际可用', '配备缺口'], top: 4 },
      series: [
        {
          barMaxWidth: 22,
          data: locs.map((l) => l.requiredCount),
          itemStyle: { borderRadius: [4, 4, 0, 0], color: '#94a3b8' },
          name: '应配标准',
          type: 'bar',
        },
        {
          barMaxWidth: 22,
          data: locs.map((l) => l.availableCount),
          itemStyle: { borderRadius: [4, 4, 0, 0], color: '#3b82f6' },
          name: '实际可用',
          type: 'bar',
        },
        {
          barMaxWidth: 22,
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
  }

  const counts = riskReport.value?.riskCounts;
  if (riskPieRef.value) {
    renderRiskPie({
      legend: { bottom: 0, left: 'center' },
      series: [
        {
          avoidLabelOverlap: true,
          center: ['50%', '44%'],
          data: [
            { itemStyle: { color: '#ef4444' }, name: RISK_LABELS.over, value: counts?.over ?? 0 },
            { itemStyle: { color: '#f97316' }, name: RISK_LABELS.aged, value: counts?.aged ?? 0 },
            { itemStyle: { color: '#8b5cf6' }, name: RISK_LABELS.noloc, value: counts?.noloc ?? 0 },
            { itemStyle: { color: '#f59e0b' }, name: RISK_LABELS.soon, value: counts?.soon ?? 0 },
            { itemStyle: { color: '#10b981' }, name: RISK_LABELS.ok, value: counts?.ok ?? 0 },
          ],
          itemStyle: { borderColor: '#fff', borderRadius: 6, borderWidth: 2 },
          label: { show: false },
          name: '风险分布',
          radius: ['42%', '68%'],
          type: 'pie',
        },
      ],
      tooltip: { formatter: '{b}: {c} 台 ({d}%)', trigger: 'item' },
    });
  }

  const due = riskReport.value?.dueWindows;
  if (dueBarRef.value) {
    renderDueBar({
      grid: { bottom: 20, containLabel: true, left: 12, right: 16, top: 20 },
      series: [
        {
          barMaxWidth: 34,
          data: [
            { itemStyle: { borderRadius: [6, 6, 0, 0], color: '#ef4444' }, value: due?.[7] ?? 0 },
            { itemStyle: { borderRadius: [6, 6, 0, 0], color: '#f59e0b' }, value: due?.[15] ?? 0 },
            { itemStyle: { borderRadius: [6, 6, 0, 0], color: '#3b82f6' }, value: due?.[30] ?? 0 },
          ],
          label: { position: 'top', show: true },
          type: 'bar',
        },
      ],
      tooltip: { trigger: 'axis' },
      xAxis: { data: ['0–7 天', '8–15 天', '16–30 天'], type: 'category' },
      yAxis: { minInterval: 1, type: 'value' },
    });
  }

  const topLocs = [...(riskReport.value?.locations ?? [])]
    .sort((a, b) => b.attentionCount - a.attentionCount || b.total - a.total)
    .slice(0, 6)
    .reverse();
  if (locationBarRef.value) {
    renderLocationBar({
      grid: { bottom: 16, containLabel: true, left: 10, right: 24, top: 16 },
      series: [
        {
          barMaxWidth: 16,
          data: topLocs.map((l) => l.attentionCount),
          itemStyle: { borderRadius: [0, 6, 6, 0], color: '#f97316' },
          label: { position: 'right', show: true },
          name: '异常台数',
          type: 'bar',
        },
      ],
      tooltip: { trigger: 'axis' },
      xAxis: { minInterval: 1, type: 'value' },
      yAxis: { data: topLocs.map((l) => l.locationName), type: 'category' },
    });
  }
}

async function loadAll() {
  loading.value = true;
  error.value = '';
  const controller = new AbortController();
  try {
    const [risk, coverage, trends] = await Promise.all([
      fetchRiskReport(
        {
          current: 1,
          dueWindow: null,
          locationId: null,
          modelId: null,
          riskLevel: selectedRisk.value ?? null,
          size: 12,
        },
        controller.signal,
      ),
      fetchCoverage(undefined, controller.signal),
      fetchTrends(30, null, controller.signal),
    ]);
    riskReport.value = risk;
    coverageReport.value = coverage;
    trendReport.value = trends;
    await nextTick();
    drawAllCharts();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '无法加载看板数据';
  } finally {
    loading.value = false;
  }
}

function openItem(id: number) {
  drawer.itemId = id;
  drawer.open = true;
}

watch(
  () => route.query.tab,
  (tab) => {
    if (tab === 'coverage') detailTab.value = 'coverage';
  },
  { immediate: true },
);

watch(
  [trendChartRef, coverageChartRef, riskPieRef, dueBarRef, locationBarRef],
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
      <template #trends>
        <div class="h-[300px] w-full">
          <EchartsUI ref="trendChartRef" />
        </div>
      </template>
      <template #coverage>
        <div class="h-[300px] w-full">
          <EchartsUI ref="coverageChartRef" />
        </div>
      </template>
    </AnalysisChartsTabs>

    <div class="mt-5 w-full md:flex">
      <AnalysisChartCard class="mt-5 md:mr-4 md:mt-0 md:w-1/3" title="器材风险等级分布">
        <div class="h-[260px] w-full">
          <EchartsUI ref="riskPieRef" />
        </div>
      </AnalysisChartCard>
      <AnalysisChartCard class="mt-5 md:mr-4 md:mt-0 md:w-1/3" title="临期处置时间窗口">
        <div class="h-[260px] w-full">
          <EchartsUI ref="dueBarRef" />
        </div>
      </AnalysisChartCard>
      <AnalysisChartCard class="mt-5 md:mt-0 md:w-1/3" title="重点风险点位排行">
        <div class="h-[260px] w-full">
          <EchartsUI ref="locationBarRef" />
        </div>
      </AnalysisChartCard>
    </div>

    <AnalysisChartCard class="mt-5" title="风险器材明细与点位配备">
      <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
        <a-segmented
          v-model:value="detailTab"
          :options="[
            { label: '风险器材明细', value: 'items' },
            { label: '点位配备标准管理', value: 'coverage' },
          ]"
        />
        <div v-if="detailTab === 'items'" class="flex flex-wrap items-center gap-2">
          <a-select
            v-model:value="selectedRisk"
            allow-clear
            placeholder="按风险等级筛选"
            style="width: 160px"
            @change="loadAll"
          >
            <a-select-option v-for="opt in riskOptions" :key="opt.value" :value="opt.value">
              {{ opt.label }}
            </a-select-option>
          </a-select>
          <a-button :loading="loading" @click="loadAll">刷新数据</a-button>
          <a-button type="primary" @click="router.push('/equipment')">全部台账</a-button>
        </div>
      </div>

      <a-table
        v-if="detailTab === 'items'"
        :columns="itemColumns"
        :custom-row="(record: any) => ({ onClick: () => openItem(record.id), style: { cursor: 'pointer' } })"
        :data-source="riskReport?.items.records ?? []"
        :loading="loading"
        :pagination="false"
        row-key="id"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'status'">
            {{ LIFECYCLE_STATUS_LABELS[record.status as keyof typeof LIFECYCLE_STATUS_LABELS] ?? record.status }}
          </template>
          <template v-else-if="column.key === 'riskLevel'">
            <RiskBadge :level="record.riskLevel" />
          </template>
          <template v-else-if="column.key === 'daysToDue'">
            {{ record.daysToDue ?? '—' }}
          </template>
        </template>
      </a-table>

      <CoverageView v-else />
    </AnalysisChartCard>

    <EquipmentDetailDrawer
      :item-id="drawer.itemId"
      :open="drawer.open"
      @close="drawer.open = false"
    />
  </div>
</template>
