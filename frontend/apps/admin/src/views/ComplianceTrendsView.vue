<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from "vue";
import { fetchTrends, type TrendDay, type TrendReport } from "../api/complianceOperations";
import { fetchLocationOptions, type Option } from "../api/equipment";

const periods = [7, 30, 90] as const;
const period = ref<number>(30);
const locationId = ref<number | null>(null);
const locations = shallowRef<Option[]>([]);
const report = shallowRef<TrendReport | null>(null);
const loading = ref(false);
const error = ref("");
const optionsError = ref("");
let pending: AbortController | undefined;

const days = computed(() => [...(report.value?.days ?? [])].reverse());
const latest = computed(() => days.value[0]);

function percent(day: TrendDay) {
  return Math.round(1000 * day.inspectionsOnTime / day.inspectionsDue) / 10;
}

async function load() {
  pending?.abort();
  const request = new AbortController();
  pending = request;
  report.value = null;
  loading.value = true;
  error.value = "";
  try {
    const result = await fetchTrends(period.value, locationId.value, request.signal);
    if (!request.signal.aborted) report.value = result;
  } catch (cause) {
    if (!request.signal.aborted) error.value = cause instanceof Error ? cause.message : "无法读取合规趋势";
  } finally {
    if (!request.signal.aborted) loading.value = false;
  }
}

async function loadLocations() {
  optionsError.value = "";
  try {
    locations.value = await fetchLocationOptions();
  } catch {
    optionsError.value = "点位选项暂不可用。";
  }
}

watch([period, locationId], load);
onMounted(() => {
  void load();
  void loadLocations();
});
onBeforeUnmount(() => pending?.abort());
</script>

<template>
  <section class="trends" :aria-busy="loading">
    <div class="tools">
      <fieldset>
        <legend>日期范围</legend>
        <button v-for="daysBack in periods" :key="daysBack" type="button" :aria-pressed="period === daysBack"
          @click="period = daysBack">近 {{ daysBack }} 天</button>
      </fieldset>
      <label>
        <span>点位范围</span>
        <select v-model="locationId">
          <option :value="null">全部可见点位</option>
          <option v-for="location in locations" :key="location.id" :value="location.id">{{ location.name }}</option>
        </select>
      </label>
      <button type="button" class="refresh" :disabled="loading" @click="load">刷新</button>
    </div>
    <p v-if="optionsError" class="source" role="status">{{ optionsError }} <button type="button" @click="loadLocations">重试</button></p>
    <p v-if="error" class="notice error" role="alert">{{ error }}</p>
    <p v-else-if="loading" class="notice" role="status">正在读取已归档的快照</p>
    <p v-else-if="report && !days.length" class="notice" role="status">
      当前范围尚无快照。系统每日结束前采集，历史记录从首次成功采集开始。
    </p>

    <template v-if="latest && report">
      <div class="source">
        <span>{{ report.from }} 至 {{ report.through }} · 已采集 {{ days.length }} 天</span>
        <span>最新快照 <time :datetime="latest.date">{{ latest.date }}</time></span>
      </div>
      <dl class="metrics">
        <div>
          <dt>按期巡检率</dt>
          <dd>{{ latest.inspectionsDue ? `${percent(latest)}%` : "—" }}</dd>
          <small>{{ latest.inspectionsOnTime }} 按期完成 / {{ latest.inspectionsDue }} 到期</small>
        </div>
        <div>
          <dt>超期未结整改</dt><dd :class="{ warning: latest.overdueRemediations }">{{ latest.overdueRemediations }}</dd>
          <small>条</small>
        </div>
        <div>
          <dt>配备缺口</dt><dd :class="{ warning: latest.gapCount }">{{ latest.gapCount }}</dd>
          <small>台</small>
        </div>
      </dl>
      <div class="table-scroll">
        <table aria-label="每日合规快照">
          <thead>
            <tr><th scope="col">日期</th><th scope="col">已采集点位</th><th scope="col">按期巡检率</th>
              <th scope="col">超期未结整改</th><th scope="col">配备缺口</th></tr>
          </thead>
          <tbody>
            <tr v-for="day in days" :key="day.date">
              <th scope="row"><time :datetime="day.date">{{ day.date }}</time></th>
              <td>{{ day.capturedLocations }}</td>
              <td class="rate">
                <template v-if="day.inspectionsDue">
                  <progress :value="day.inspectionsOnTime" :max="day.inspectionsDue" :aria-label="`${day.date}按期巡检`" />
                  <span>{{ percent(day) }}% <small>({{ day.inspectionsOnTime }}/{{ day.inspectionsDue }})</small></span>
                </template>
                <span v-else>—</span>
              </td>
              <td :class="{ warning: day.overdueRemediations }">{{ day.overdueRemediations }}</td>
              <td :class="{ warning: day.gapCount }">{{ day.gapCount }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<style scoped>
.trends { display: grid; gap: var(--space-4); }
.tools, .tools label, .source { display: flex; align-items: center; flex-wrap: wrap; gap: var(--space-3); }
.tools fieldset { display: flex; gap: var(--space-2); padding: 0; border: 0; }
.tools legend { float: left; margin-inline-end: var(--space-2); padding: 8px 0; }
button, select { min-height: 36px; padding: 5px 10px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); color: var(--color-ink-1); background: var(--color-surface); font: inherit; }
button { cursor: pointer; }
button:disabled { opacity: .55; cursor: default; }
button[aria-pressed="true"] { border-color: var(--color-brand-line); color: var(--color-brand-strong); background: var(--color-brand-soft); }
.refresh { margin-inline-start: auto; }
.source { justify-content: space-between; color: var(--color-ink-3); }
.source time { color: var(--color-ink-1); }
.notice, .table-scroll, .metrics { margin: 0; border: 1px solid var(--color-line-strong); border-radius: var(--radius-md); background: var(--color-surface); }
.notice { padding: var(--space-5); }
.metrics { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 1px; background: var(--color-line); overflow: hidden; }
.metrics > div { padding: var(--space-4); background: var(--color-surface); }
.metrics dt, small, thead { color: var(--color-ink-3); }
.metrics dd { margin: 0; font-size: var(--text-2xl, 24px); font-weight: 650; font-variant-numeric: tabular-nums; }
.table-scroll { overflow: auto; }
table { width: 100%; min-width: 610px; border-collapse: collapse; font-variant-numeric: tabular-nums; }
th, td { padding: var(--space-3) var(--space-4); border-bottom: 1px solid var(--color-line); text-align: right; }
th:first-child, .rate { text-align: left; }
th { font-weight: 500; }
thead { background: var(--color-bg-sunken); }
tbody tr:last-child > * { border-bottom: 0; }
progress { width: 5rem; height: .5rem; margin-inline-end: var(--space-2); accent-color: var(--color-brand); vertical-align: middle; }
.warning, .error { color: var(--risk-over); }
.warning { font-weight: 650; }
@media (max-width: 650px) {
  .tools { align-items: stretch; }
  .metrics > div { padding: var(--space-3); }
}
</style>
