<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, shallowRef } from "vue";
import { LIFECYCLE_STATUS_LABELS, RISK_LABELS, type RiskLevel } from "@shared/src/risk";
import { fetchRiskReport, type DueWindow, type RiskReport, type RiskReportQuery } from "../api/compliance";
import { loadOptions, type Option } from "../api/equipment";
import EquipmentDetailDrawer from "../components/EquipmentDetailDrawer.vue";
import RiskBadge from "../components/RiskBadge.vue";

const riskOrder: RiskLevel[] = ["over", "aged", "noloc", "soon", "ok"];
const windows: { value: DueWindow; label: string }[] = [
  { value: 7, label: "0–7 天" },
  { value: 15, label: "8–15 天" },
  { value: 30, label: "16–30 天" },
];
const query = reactive<RiskReportQuery>({
  modelId: null, locationId: null, riskLevel: null, dueWindow: null, current: 1, size: 10,
});
const report = shallowRef<RiskReport | null>(null);
const models = shallowRef<Option[]>([]);
const locations = shallowRef<Option[]>([]);
const loading = ref(false);
const error = ref("");
const optionsError = ref(false);
const drawer = reactive({ open: false, itemId: null as number | null });
let pending: AbortController | null = null;

const activeWindow = computed(() => windows.find((window) => window.value === query.dueWindow));
const detailLabel = computed(() => {
  if (query.riskLevel) return `${RISK_LABELS[query.riskLevel]}器材`;
  if (activeWindow.value) return `${activeWindow.value.label}临期器材`;
  return "器材明细";
});

async function load() {
  pending?.abort();
  const request = new AbortController();
  pending = request;
  error.value = "";
  loading.value = true;
  try {
    const result = await fetchRiskReport(query, request.signal);
    if (!request.signal.aborted) report.value = result;
  } catch (cause) {
    if (!request.signal.aborted) {
      report.value = null;
      error.value = cause instanceof Error ? cause.message : "无法加载合规看板";
    }
  } finally {
    if (!request.signal.aborted) loading.value = false;
  }
}

async function loadScopeOptions() {
  optionsError.value = false;
  try {
    const options = await loadOptions();
    models.value = options.models;
    locations.value = options.locations;
  } catch {
    optionsError.value = true;
  }
}

function reloadFirstPage() {
  query.current = 1;
  return load();
}

function filterRisk(risk: RiskLevel) {
  query.riskLevel = query.riskLevel === risk ? null : risk;
  query.dueWindow = null;
  return reloadFirstPage();
}

function filterWindow(window: DueWindow) {
  query.dueWindow = query.dueWindow === window ? null : window;
  query.riskLevel = null;
  return reloadFirstPage();
}

function clearDetailFilter() {
  query.riskLevel = null;
  query.dueWindow = null;
  return reloadFirstPage();
}

function filterLocation(id: number) {
  query.locationId = id;
  return reloadFirstPage();
}

function goPage(current: number) {
  query.current = current;
  return load();
}

function openItem(id: number) {
  drawer.itemId = id;
  drawer.open = true;
}

onMounted(() => {
  void load();
  void loadScopeOptions();
});
onBeforeUnmount(() => pending?.abort());
</script>

<template>
  <section class="dashboard">
    <header class="scope-bar">
      <div class="snapshot">
        <span>统计日期</span>
        <time v-if="report" class="num" :datetime="report.asOf">{{ report.asOf }}</time>
        <span v-else>—</span>
      </div>
      <div class="scope-controls">
        <el-select v-model="query.modelId" aria-label="型号" placeholder="全部型号" clearable
          :value-on-clear="null" @change="reloadFirstPage">
          <el-option v-for="model in models" :key="model.id" :label="model.name" :value="model.id" />
        </el-select>
        <el-select v-model="query.locationId" aria-label="点位" placeholder="全部点位" clearable
          :value-on-clear="null" @change="reloadFirstPage">
          <el-option v-for="location in locations" :key="location.id" :label="location.name" :value="location.id" />
        </el-select>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
    </header>

    <p v-if="optionsError" class="scope-error" role="status">
      型号或点位选项加载失败。<button type="button" class="link" @click="loadScopeOptions">重试</button>
    </p>
    <div v-if="error" class="panel state" role="alert">
      <p>{{ error }}</p>
      <el-button @click="load">重新加载</el-button>
    </div>
    <div v-else-if="!report" class="panel state" role="status">正在加载看板</div>

    <template v-else>
      <section class="panel overview" aria-label="风险概况">
        <div class="inventory-total">
          <span>范围内器材</span>
          <strong class="num-lg">{{ report.total }}</strong>
          <span>台</span>
        </div>
        <div class="risk-buttons" aria-label="按风险筛选器材">
          <button v-for="risk in riskOrder" :key="risk" type="button" class="risk-tile"
            :data-risk-filter="risk" :aria-pressed="query.riskLevel === risk" @click="filterRisk(risk)">
            <RiskBadge :risk="risk" />
            <span class="num-lg">{{ report.riskCounts[risk] }}</span>
          </button>
        </div>
      </section>

      <div class="split">
        <section class="panel chart">
          <h2>临期分布</h2>
          <div v-for="window in windows" :key="window.value" class="window-row">
            <button type="button" class="window-label" :aria-pressed="query.dueWindow === window.value"
              @click="filterWindow(window.value)">
              {{ window.label }}
            </button>
            <progress :aria-label="`${window.label}临期器材`"
              :value="report.dueWindows[window.value]" :max="Math.max(1, report.riskCounts.soon)" />
            <span class="num">{{ report.dueWindows[window.value] }} 台</span>
          </div>
        </section>
        <section class="panel locations">
          <h2>点位风险</h2>
          <p v-if="!report.locations.length" class="scope-error">当前范围暂无器材</p>
          <table v-else>
            <thead>
              <tr><th scope="col">点位</th><th scope="col">需关注</th><th scope="col">合计</th></tr>
            </thead>
            <tbody>
              <tr v-for="location in report.locations" :key="location.locationId ?? 'missing'">
                <td>
                  <button v-if="location.locationId !== null" class="link" type="button"
                    @click="filterLocation(location.locationId)">{{ location.locationName }}</button>
                  <span v-else>{{ location.locationName }}</span>
                </td>
                <td class="num">{{ location.attentionCount }}</td>
                <td class="num">{{ location.total }}</td>
              </tr>
            </tbody>
          </table>
        </section>
      </div>

      <section class="panel details" :aria-busy="loading" aria-label="器材明细">
        <div class="details-header">
          <h2>{{ detailLabel }}</h2>
          <span class="num">{{ report.items.total }} 台</span>
          <el-button v-if="query.riskLevel || query.dueWindow" text type="primary"
            @click="clearDetailFilter">清除明细筛选</el-button>
        </div>
        <el-table v-loading="loading" :data="report.items.records" row-key="id" empty-text="当前筛选没有器材">
          <el-table-column label="器材编号" min-width="184">
            <template #default="{ row }">
              <button type="button" class="link num" :data-equipment-id="row.id" @click="openItem(row.id)">
                {{ row.equipmentNo }}
              </button>
            </template>
          </el-table-column>
          <el-table-column prop="modelName" label="型号" min-width="150" />
          <el-table-column label="点位" min-width="136">
            <template #default="{ row }">{{ row.locationName || "未绑定" }}</template>
          </el-table-column>
          <el-table-column label="状态" width="96">
            <template #default="{ row }">{{ LIFECYCLE_STATUS_LABELS[row.status] ?? "—" }}</template>
          </el-table-column>
          <el-table-column label="风险" width="130">
            <template #default="{ row }"><RiskBadge :risk="row.riskLevel" /></template>
          </el-table-column>
          <el-table-column label="距处置到期" width="112" align="right">
            <template #default="{ row }">
              <span class="num">{{ row.daysToDue == null ? "—" : `${row.daysToDue} 天` }}</span>
            </template>
          </el-table-column>
        </el-table>
        <el-pagination v-if="report.items.pages > 1" background layout="prev, pager, next"
          :page-size="query.size" :total="report.items.total" :current-page="query.current"
          @current-change="goPage" />
      </section>
    </template>

    <EquipmentDetailDrawer v-model:open="drawer.open" :item-id="drawer.itemId" />
  </section>
</template>

<style scoped>
.dashboard {
  display: grid;
  gap: var(--space-4);
}

.scope-bar,
.scope-controls,
.snapshot,
.details-header {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-3);
}

.scope-bar { justify-content: space-between; }
.scope-controls .el-select { width: 10rem; }
.snapshot, .scope-error { color: var(--color-ink-3); }
.snapshot time { color: var(--color-ink-1); }
.scope-error { margin: 0; }
.panel {
  border: 1px solid var(--color-line-strong);
  background: var(--color-surface);
  border-radius: var(--radius-md);
  min-width: 0;
}

.state { padding: var(--space-5); }
.state p { margin: 0 0 var(--space-3); }
.overview { display: flex; }
.inventory-total {
  display: grid;
  align-content: center;
  gap: var(--space-1);
  background: var(--color-brand-soft);
  border-inline-end: 1px solid var(--color-brand-line);
  color: var(--color-brand-strong);
  padding: var(--space-4) var(--space-6);
  white-space: nowrap;
}

.risk-buttons {
  flex: 1;
  display: grid;
  grid-template-columns: repeat(5, minmax(max-content, 1fr));
  gap: var(--space-2);
  padding: var(--space-2);
}

.risk-tile {
  display: grid;
  justify-items: start;
  align-content: center;
  gap: var(--space-3);
  padding: var(--space-3);
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  color: var(--color-ink-1);
  background: transparent;
  cursor: pointer;
  font: inherit;
}

.risk-tile:hover, .window-label:hover { background: var(--color-bg-sunken); }
.risk-tile[aria-pressed="true"], .window-label[aria-pressed="true"] {
  border-color: var(--color-brand-line);
  background: var(--color-brand-soft);
}

.split {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: var(--space-4);
}

.chart, .locations { padding: var(--space-4); }
h2 { margin: 0; font-size: var(--text-lg); line-height: var(--leading-tight); }
.chart h2, .locations h2 { margin-bottom: var(--space-3); }
.window-row {
  display: grid;
  grid-template-columns: 6rem minmax(0, 1fr) max-content;
  align-items: center;
  gap: var(--space-3);
  margin-top: var(--space-2);
}

.window-label {
  text-align: start;
  background: transparent;
  color: var(--color-ink-2);
  cursor: pointer;
  font: inherit;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  padding: var(--space-2);
}

progress {
  width: 100%;
  height: 8px;
  accent-color: var(--risk-soon);
}

.locations { max-height: 16rem; overflow: auto; }
.locations table { width: 100%; border-collapse: collapse; }
.locations :is(th, td) {
  padding: var(--space-2);
  border-bottom: 1px solid var(--color-line);
  text-align: right;
}
.locations :is(th, td):first-child { text-align: left; overflow-wrap: anywhere; }
.locations th { color: var(--color-ink-3); font-weight: 500; }
.link {
  padding: 0;
  border: none;
  background: none;
  color: var(--color-brand-strong);
  text-decoration: underline;
  text-underline-offset: 0.16em;
  cursor: pointer;
}

.details-header, .details .el-pagination { padding: var(--space-3) var(--space-4); }
.details .el-pagination { justify-content: end; }

@media (max-width: 900px) {
  .split { grid-template-columns: 1fr; }
  .overview { flex-direction: column; }
  .inventory-total {
    display: flex;
    align-items: baseline;
    gap: var(--space-2);
    border-inline-end: 0;
    border-bottom: 1px solid var(--color-brand-line);
  }
  .risk-buttons { grid-template-columns: repeat(auto-fit, minmax(6rem, 1fr)); }
}
</style>
