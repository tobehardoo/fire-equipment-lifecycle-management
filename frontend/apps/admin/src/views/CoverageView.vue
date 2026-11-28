<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from "vue";
import {
  fetchCoverage,
  saveCoverage,
  type CoverageReport,
  type LocationCoverage,
} from "../api/complianceOperations";
import { useRole } from "../hooks/useRole";

const { can } = useRole();
const report = shallowRef<CoverageReport | null>(null);
const loading = ref(false);
const error = ref("");
const keyword = ref("");
const gapsOnly = ref(false);
const editing = shallowRef<LocationCoverage | null>(null);
const editor = ref<HTMLDialogElement | null>(null);
const values = ref<Record<string, number | "">>({});
const saving = ref(false);
const saveError = ref("");
let pending: AbortController | undefined;

const locations = computed(() => report.value?.locations ?? []);
const gapLocations = computed(() => locations.value.filter((location) => location.gapCount > 0));
const totalGap = computed(() => gapLocations.value.reduce((total, location) => total + location.gapCount, 0));
const categoryLabels = computed(() => new Map(report.value?.categories.map(({ code, label }) => [code, label])));
const visibleLocations = computed(() => {
  const search = keyword.value.trim().toLowerCase();
  const selected = gapsOnly.value ? gapLocations.value : locations.value;
  return selected.filter((location) => !search || [
    location.locationCode, location.locationName, location.building, location.floor, location.area,
  ].some((value) => value?.toLowerCase().includes(search)));
});
const valid = computed(() => Object.values(values.value).every((value) =>
  value === "" || (Number.isInteger(value) && value >= 1 && value <= 9999),
));

async function load() {
  pending?.abort();
  const request = new AbortController();
  pending = request;
  loading.value = true;
  error.value = "";
  try {
    const result = await fetchCoverage(undefined, request.signal);
    if (!request.signal.aborted) report.value = result;
  } catch (cause) {
    if (!request.signal.aborted) error.value = cause instanceof Error ? cause.message : "无法读取点位配备";
  } finally {
    if (!request.signal.aborted) loading.value = false;
  }
}

function edit(location: LocationCoverage) {
  if (!can("masterdata.manage")) return;
  editing.value = location;
  values.value = Object.fromEntries(location.requirements.map(({ category, requiredCount }) => [category, requiredCount]));
  saveError.value = "";
  editor.value?.showModal();
}

async function save() {
  if (!editing.value || !valid.value || saving.value || !can("masterdata.manage")) return;
  saving.value = true;
  saveError.value = "";
  try {
    await saveCoverage(editing.value.locationId, Object.entries(values.value).flatMap(([category, value]) =>
      value === "" ? [] : [{ category, requiredCount: value }],
    ));
    editor.value?.close();
    await load();
  } catch (cause) {
    saveError.value = cause instanceof Error ? cause.message : "保存失败";
  } finally {
    saving.value = false;
  }
}

onMounted(load);
onBeforeUnmount(() => pending?.abort());
</script>

<template>
  <section class="coverage" :aria-busy="loading">
    <dl v-if="report" class="metrics">
      <div><dt>点位</dt><dd>{{ locations.length }}</dd></div>
      <div><dt>有缺口的点位</dt><dd>{{ gapLocations.length }}</dd></div>
      <div :class="{ warning: totalGap > 0 }"><dt>缺口台数</dt><dd>{{ totalGap }}</dd></div>
      <div><dt>统计日期</dt><dd class="snapshot"><time :datetime="report.asOf">{{ report.asOf }}</time></dd></div>
    </dl>

    <div class="tools">
      <label class="search">
        <span>查找点位</span>
        <input v-model="keyword" type="search" placeholder="名称、编码或位置">
      </label>
      <label class="toggle"><input v-model="gapsOnly" type="checkbox"> 仅显示有缺口的点位</label>
      <a class="operations-button" href="/api/compliance/coverage/export">导出授权点位</a>
      <button type="button" class="button refresh" :disabled="loading" @click="load">刷新</button>
    </div>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-else-if="loading && !report" role="status">正在读取点位配备</p>
    <p v-else-if="!visibleLocations.length" class="empty" role="status">当前范围内没有匹配的点位</p>

    <div v-for="location in visibleLocations" :key="location.locationId" class="point">
      <header class="point-header">
        <div>
          <h2>{{ location.locationName }} <span class="code num">{{ location.locationCode }}</span></h2>
          <p>{{ [location.building, location.floor, location.area].filter(Boolean).join(" · ") || "未登记位置详情" }}</p>
          <p>责任人 {{ location.responsibleName || "未指定" }}</p>
        </div>
        <div class="actions">
          <span v-if="location.gapCount > 0" class="gap-days">缺口连续观测 {{ location.gapDays }} 天</span>
          <RouterLink :to="{ name: 'equipment', query: { locationId: location.locationId } }">查看器材</RouterLink>
          <RouterLink v-if="location.gapCount > 0 && can('equipment.dispose')"
            :to="{ name: 'equipment', query: { transferToLocationId: location.locationId } }">调拨补位</RouterLink>
          <button v-if="can('masterdata.manage')" type="button" class="button" @click="edit(location)">配置应配</button>
        </div>
      </header>
      <div v-if="location.requirements.length" class="table-scroll">
        <table :aria-label="`${location.locationName}按类别配备情况`">
          <thead>
            <tr><th scope="col">器材类别</th><th scope="col">应配</th><th scope="col">可用</th>
              <th scope="col">缺口</th><th scope="col">补配</th></tr>
          </thead>
          <tbody>
            <tr v-for="line in location.requirements" :key="line.category">
              <th scope="row">{{ categoryLabels.get(line.category) || line.category }}</th>
              <td class="num">{{ line.requiredCount }}</td>
              <td class="num">{{ line.availableCount }}</td>
              <td class="num" :class="{ warning: line.gapCount > 0 }">{{ line.gapCount }}</td>
              <td>
                <RouterLink v-if="line.gapCount > 0 && can('request.create')"
                  :to="{ name: 'purchase-requests', query: {
                    coverageLocationId: location.locationId, coverageCategory: line.category, coverageQuantity: line.gapCount,
                  } }">拟采购申请</RouterLink>
                <span v-else>—</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="empty point-empty">未配置应配台数<span v-if="location.legacyCategories"> · 原类别 {{ location.legacyCategories }}</span></p>
    </div>

    <dialog ref="editor" class="editor" aria-labelledby="coverage-editor-title"
      @close="editing = null" @cancel="saving && $event.preventDefault()">
      <form @submit.prevent="save">
        <h2 id="coverage-editor-title">{{ editing?.locationName }} · 应配台数</h2>
        <p>填写点位应配台数。留空的类别不参与缺口统计。</p>
        <div v-for="category in report?.categories" :key="category.code" class="form-row">
          <label :for="`coverage-${category.code}`">{{ category.label }}</label>
          <input :id="`coverage-${category.code}`" v-model.number="values[category.code]" type="number" min="1" max="9999"
            step="1" :disabled="saving">
        </div>
        <p v-if="saveError" class="error" role="alert">{{ saveError }}</p>
        <footer class="actions">
          <button type="button" class="button" :disabled="saving" @click="editor?.close()">取消</button>
          <button type="submit" class="button primary" :disabled="!valid || saving">{{ saving ? "保存中" : "保存" }}</button>
        </footer>
      </form>
    </dialog>
  </section>
</template>

<style scoped>
.coverage { display: grid; gap: var(--space-4); }
.metrics { display: grid; grid-template-columns: repeat(4, 1fr); gap: 1px; margin: 0; border: 1px solid var(--color-line); border-radius: var(--radius-md); overflow: hidden; background: var(--color-line); }
.metrics > div { padding: var(--space-4); background: var(--color-surface); }
.metrics dt, .code, .point-header p, .empty { color: var(--color-ink-3); }
.metrics dd { margin: 0; font-size: var(--text-2xl, 24px); font-weight: 650; font-variant-numeric: tabular-nums; }
.metrics .snapshot { font-size: var(--text-lg); }
.tools, .actions, .search, .toggle, .point-header { display: flex; align-items: center; flex-wrap: wrap; gap: var(--space-3); }
.refresh { margin-inline-start: auto; }
.button, input { min-height: 36px; padding: 5px 10px; color: var(--color-ink-1); background: var(--color-surface); border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); font: inherit; }
.toggle input { min-height: auto; accent-color: var(--color-brand); }
.button { cursor: pointer; }
.button:hover:not(:disabled) { background: var(--color-bg-sunken); }
.button:disabled { opacity: .55; cursor: default; }
.button.primary { color: white; background: var(--color-brand-strong); }
.button.primary:hover:not(:disabled) { background: var(--color-brand); }
.point { border: 1px solid var(--color-line-strong); border-radius: var(--radius-md); background: var(--color-surface); }
.point-header { justify-content: space-between; padding: var(--space-4); }
h2 { margin: 0; font-size: var(--text-lg); }
.code { margin-inline-start: var(--space-2); font-size: var(--text-xs); font-weight: 400; }
.point-header p { margin: 3px 0 0; font-size: var(--text-sm); }
.gap-days, .warning, .error { color: var(--risk-over); }
.warning { font-weight: 650; }
.gap-days { padding: 3px 8px; border: 1px solid color-mix(in srgb, var(--risk-over) 25%, transparent); border-radius: var(--radius-pill); font-size: var(--text-xs); }
a { color: var(--color-brand-strong); text-decoration: underline; text-underline-offset: 3px; }
.table-scroll { overflow-x: auto; }
table { width: 100%; min-width: 420px; border-collapse: collapse; }
th, td { padding: var(--space-2) var(--space-4); border-top: 1px solid var(--color-line); text-align: left; }
thead { background: var(--color-bg-sunken); color: var(--color-ink-3); }
th { font-weight: 500; }
th:not(:first-child), td { text-align: right; }
.point-empty { margin: 0; padding: var(--space-3) var(--space-4); border-top: 1px solid var(--color-line); }
.editor { width: min(420px, calc(100% - 28px)); padding: var(--space-5); border: 1px solid var(--color-line-strong); border-radius: var(--radius-md); color: var(--color-ink-1); background: var(--color-surface); }
.editor::backdrop { background: rgb(16 30 50 / .46); }
.form-row { display: grid; grid-template-columns: 1fr minmax(90px, 140px); align-items: center; gap: var(--space-2); margin-block: var(--space-2); }
.form-row input { width: 100%; box-sizing: border-box; }
.editor footer { justify-content: flex-end; margin-top: var(--space-4); }
@media (max-width: 700px) {
  .metrics { grid-template-columns: repeat(2, 1fr); }
  .search { width: 100%; }
  .search input { flex: 1; min-width: 0; }
}
</style>
