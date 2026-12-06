<script setup lang="ts">
import { computed, inject, onMounted, ref, watch } from "vue";
import { routeLocationKey } from "vue-router";
import { useRole } from "../hooks/useRole";
import { listFacilities, type FacilityCatalog } from "../api/facilities";
import { facilityApprovalLabels, facilityCaseKindLabels, facilityCaseStatusLabels, facilityImpactLabels,
  facilityTime, getFacilityBoard, getFacilityCase, listFacilityCases, type FacilityBoardArea,
  type FacilityCaseDetails, type FacilityCaseEntry, type FacilityCaseKind,
  type FacilityCaseStage, type FacilityCaseSummary } from "../api/facilityOperations";
import FacilityCaseCreate from "../components/FacilityCaseCreate.vue";
import FacilityCaseDetail from "../components/FacilityCaseDetail.vue";
import "../styles/facilityOperations.css";

const route = inject(routeLocationKey, null);
const { can } = useRole();
const catalog = ref<FacilityCatalog>({ locations: [], systems: [] });
const areas = ref<FacilityBoardArea[]>([]);
const cases = ref<FacilityCaseSummary[]>([]);
const selectedId = ref<number | null>(null);
const detail = ref<FacilityCaseDetails | null>(null);
const expandedAreas = ref<number[]>([]);
const building = ref("");
const kind = ref<FacilityCaseKind | "">("");
const stage = ref<FacilityCaseStage>();
const stages = [
  ["INTAKE", "上报待核实"], ["PLAN", "影响核实与方案"], ["WORK", "处置复验"], ["RESTORE", "恢复与归档"],
] as const;
const stageCounts = ref<Partial<Record<FacilityCaseStage, number>>>({});
let stageRequest = 0;
async function refreshStageCounts() {
  const token = ++stageRequest;
  stageCounts.value = {};
  const query = { current: 1, size: 1, building: building.value || undefined, kind: kind.value || undefined };
  const counts = await Promise.all(stages.map(async ([key]) => {
    try { return [key, (await listFacilityCases({ ...query, stage: key })).total] as const; }
    catch { return [key, undefined] as const; }
  }));
  if (token === stageRequest) stageCounts.value = Object.fromEntries(counts);
}
function focusStage(key?: FacilityCaseStage) {
  stage.value = key;
  current.value = 1;
  void refreshOverview();
}
function refreshWorkspace() {
  void refreshOverview();
  void refreshStageCounts();
}
const impactedOnly = ref(false);
const composer = ref<FacilityCaseEntry | null>(null);
const loading = ref(false);
const detailLoading = ref(false);
const mutating = ref(false);
const listError = ref("");
const boardError = ref("");
const detailError = ref("");
const total = ref(0);
const current = ref(1);
const pageSize = 20;
let overviewRequest = 0;
let detailRequest = 0;

const canReport = computed(() => can("facility.report"));
const canPlan = computed(() => can("facility.plan"));
const canReplay = computed(() => can("facility.replay"));
const composerPermission = computed(() => composer.value === "planned" ? "facility.plan"
  : composer.value === "replay" ? "facility.replay" : "facility.report");
const composerSystems = computed(() => availableSystems.value.filter((system) => can(composerPermission.value, system.locationId)));
const buildings = computed(() => [...new Set([...catalog.value.locations.map((location) => location.building), ...areas.value.map((area) => area.building)])]);
const availableSystems = computed(() => catalog.value.systems.filter((system) => !building.value || system.building === building.value));
const impactedAreas = computed(() => areas.value.filter((area) => area.status === "AFFECTED"));
const visibleAreas = computed(() => impactedOnly.value ? impactedAreas.value
  : [...impactedAreas.value, ...areas.value.filter((area) => area.status !== "AFFECTED")]);
const sourceCount = computed(() => impactedAreas.value.reduce((count, area) => count + area.openCount, 0));

async function refreshCatalog() {
  try {
    catalog.value = await listFacilities();
  } catch (cause) {
    boardError.value = String((cause as Error).message ?? cause);
  }
}

async function refreshOverview() {
  const token = ++overviewRequest;
  loading.value = true;
  listError.value = "";
  boardError.value = "";
  const [board, queue] = await Promise.allSettled([
    getFacilityBoard(building.value || undefined),
    listFacilityCases({ current: current.value, size: pageSize, building: building.value || undefined, kind: kind.value || undefined, ...(stage.value ? { stage: stage.value } : {}) }),
  ]);
  if (token !== overviewRequest) return;
  if (board.status === "fulfilled") areas.value = board.value;
  else {
    areas.value = [];
    boardError.value = String(board.reason?.message ?? board.reason);
  }
  if (queue.status === "fulfilled") {
    cases.value = queue.value.records;
    total.value = queue.value.total;
  } else {
    cases.value = [];
    total.value = 0;
    listError.value = String(queue.reason?.message ?? queue.reason);
  }
  loading.value = false;
}

async function openCase(id: number) {
  if (mutating.value) return;
  const token = ++detailRequest;
  composer.value = null;
  selectedId.value = id;
  detail.value = null;
  detailError.value = "";
  detailLoading.value = true;
  try {
    const found = await getFacilityCase(id);
    if (token === detailRequest) detail.value = found;
  } catch (cause) {
    if (token === detailRequest) detailError.value = String((cause as Error).message ?? cause);
  } finally {
    if (token === detailRequest) detailLoading.value = false;
  }
}

function dismissCase() {
  if (mutating.value) return;
  detailRequest++;
  detailError.value = "";
  detailLoading.value = false;
  selectedId.value = null;
  detail.value = null;
}

function changeFilter(newScope = false) {
  current.value = 1;
  expandedAreas.value = [];
  if (newScope) {
    areas.value = [];
    cases.value = [];
    total.value = 0;
    dismissCase();
  }
  refreshWorkspace();
}

function toggleArea(areaId: number) {
  expandedAreas.value = expandedAreas.value.includes(areaId)
    ? expandedAreas.value.filter((id) => id !== areaId)
    : [...expandedAreas.value, areaId];
}

function startCase(entry: FacilityCaseEntry) {
  const permission = entry === "planned" ? "facility.plan" : entry === "replay" ? "facility.replay" : "facility.report";
  if (mutating.value || !can(permission)) return;
  dismissCase();
  composer.value = entry;
}

function acceptDetail(newDetail: FacilityCaseDetails) {
  selectedId.value = newDetail.summary.id;
  detail.value = newDetail;
  composer.value = null;
  mutating.value = false;
  current.value = 1;
  refreshWorkspace();
}

function movePage(delta: number) {
  current.value += delta;
  void refreshOverview();
}

function openFromRoute(value: unknown) {
  if (typeof value === "string" && /^\d+$/.test(value) && Number.isSafeInteger(Number(value)) && Number(value) > 0) {
    void openCase(Number(value));
  }
}

watch(() => route?.query.caseId, openFromRoute);
onMounted(() => {
  void refreshCatalog();
  refreshWorkspace();
  openFromRoute(route?.query.caseId);
});
</script>

<template>
  <section class="facility-workspace" aria-label="设施运行工作台">
    <div class="facility-heading">
      <div class="facility-inline">
        <label class="facility-field board-filter">楼栋范围
          <select v-model="building" :disabled="mutating" @change="changeFilter(true)">
            <option value="">全部可访问楼栋</option>
            <option v-for="name in buildings" :key="name" :value="name">{{ name }}</option>
          </select>
        </label>
        <button type="button" class="facility-button board-refresh" :disabled="loading" @click="refreshWorkspace">刷新现场</button>
      </div>
      <div class="facility-inline">
        <button v-if="canReport" type="button" class="facility-button is-primary" :disabled="mutating" @click="startCase('faults')">上报故障</button>
        <button v-if="canPlan" type="button" class="facility-button" :disabled="mutating" @click="startCase('planned')">发起计划停用</button>
        <button v-if="canReplay" type="button" class="facility-button" :disabled="mutating" @click="startCase('replay')">重放模拟事件</button>
      </div>
    </div>

    <FacilityCaseCreate v-if="composer" :key="composer" :entry="composer" :systems="composerSystems"
      @created="acceptDetail" @cancel="composer = null" @busy="mutating = $event" />

    <nav class="facility-pane facility-body facility-inline" aria-label="设施处置阶段">
      <button type="button" class="facility-button" :aria-pressed="!stage" :disabled="mutating" @click="focusStage()">全部阶段</button>
      <button v-for="[key, label] in stages" :key="key" type="button" class="facility-button"
        :aria-pressed="stage === key" :disabled="mutating" @click="focusStage(key)">{{ label }} · {{ stageCounts[key] ?? "—" }}</button>
      <p class="facility-muted">同一事项的方案、处置或分区恢复可能并行；各阶段数量不可相加。恢复与归档含历史事项。</p>
    </nav>

    <section class="facility-pane facility-board" aria-label="区域现场状态" :aria-busy="loading">
      <header class="facility-board-heading">
        <div><h2>区域现场状态</h2><p class="facility-board-copy">现场影响依据已核实的故障与实际停用，审批进度在事件中独立查看。</p></div>
        <dl v-if="!boardError && !loading" class="facility-board-metrics">
          <div><dt>受影响区域</dt><dd :data-count="impactedAreas.length">{{ impactedAreas.length }}</dd></div>
          <div><dt>未解除影响</dt><dd :data-count="sourceCount">{{ sourceCount }}</dd></div>
          <div><dt>保护区域</dt><dd>{{ areas.length }}</dd></div>
        </dl>
      </header>
      <div class="facility-body facility-heading">
        <label class="facility-choice"><input v-model="impactedOnly" type="checkbox" /> 仅显示受影响区域</label>
        <p v-if="loading" role="status" class="facility-muted">正在刷新现场状态…</p>
      </div>
      <p v-if="boardError" class="facility-message is-error" role="alert">{{ boardError }}</p>
      <p v-else-if="!visibleAreas.length && !loading" class="facility-empty">{{ impactedOnly ? '当前范围暂无受影响区域。' : '当前范围暂无保护区域。' }}</p>
      <div v-else-if="visibleAreas.length" class="facility-table-wrap"><table class="facility-table">
        <thead><tr><th scope="col">保护区域</th><th scope="col">楼栋 / 楼层</th><th scope="col">现场状态</th><th scope="col">未解除</th><th scope="col">影响来源</th></tr></thead>
        <tbody>
          <template v-for="area in visibleAreas" :key="area.areaId">
            <tr>
              <td><strong>{{ area.areaName }}</strong><br /><span class="facility-code">{{ area.areaCode }}</span></td>
              <td>{{ area.building }}<template v-if="area.floor"> / {{ area.floor }}</template></td>
              <td><span class="facility-badge" :data-tone="area.status === 'AFFECTED' ? 'risk' : 'ok'">{{ area.status === 'AFFECTED' ? '受影响' : '无未解除影响' }}</span></td>
              <td class="facility-code">{{ area.openCount }}</td>
              <td><button v-if="area.sources.length" type="button" class="facility-button" :aria-expanded="expandedAreas.includes(area.areaId)"
                :aria-label="`查看${area.areaName}影响来源`" @click="toggleArea(area.areaId)">{{ expandedAreas.includes(area.areaId) ? '收起' : '查看来源' }}</button><span v-else class="facility-muted">—</span></td>
            </tr>
            <tr v-if="expandedAreas.includes(area.areaId)">
              <td colspan="5" class="facility-source-cell">
                <ul class="facility-source-list" :aria-label="`${area.areaName}的影响来源`">
                  <li v-for="source in area.sources" :key="source.impactId">
                    <p><strong>{{ source.circuitCode }} · {{ source.circuitName }}</strong> <span class="facility-badge" :data-tone="source.status === 'RESTORED' ? 'ok' : 'risk'">{{ facilityImpactLabels[source.status] }}</span></p>
                    <p>{{ source.summary }}</p>
                    <p class="facility-muted"><template v-if="source.source === 'SIMULATION'">模拟事件 · </template>{{ facilityApprovalLabels[source.approvalStatus] }} · 责任人 {{ source.assigneeName || '待分派' }} · 期限 {{ facilityTime(source.dueAt) }}</p>
                    <button type="button" class="facility-button" :aria-label="`查看影响事件 ${source.caseId}`" :disabled="mutating" @click="openCase(source.caseId)">查看事件</button>
                  </li>
                </ul>
              </td>
            </tr>
          </template>
        </tbody>
      </table></div>
    </section>

    <div class="facility-split">
      <section class="facility-pane" aria-label="设施事件队列" :aria-busy="loading">
        <header class="facility-heading"><h2>{{ stages.find(([key]) => key === stage)?.[1] ?? "设施事件" }}</h2><span class="facility-code">{{ total }} 条</span></header>
        <div class="facility-body facility-stack">
          <label class="facility-field">事件类型
            <select v-model="kind" @change="changeFilter()">
              <option value="">全部类型</option><option value="FAULT">突发故障</option><option value="PLANNED">计划停用</option>
            </select>
          </label>
          <p v-if="listError" class="facility-message is-error" role="alert">{{ listError }}</p>
          <p v-else-if="!cases.length" class="facility-muted">{{ loading ? '正在读取事件…' : '当前范围暂无设施事件。' }}</p>
          <button v-for="item in cases" :key="item.id" type="button" class="facility-case-pick" :aria-label="`打开事件 ${item.id}`"
            :aria-pressed="item.id === selectedId" :disabled="mutating" @click="openCase(item.id)">
            <span class="facility-inline"><span class="facility-badge" :data-tone="item.openImpactCount ? 'risk' : 'ok'">{{ facilityCaseStatusLabels[item.status] }}</span><span class="facility-code">#{{ item.id }}</span></span>
            <strong>{{ item.summary }}</strong>
            <span class="facility-muted">{{ item.building }} · {{ facilityCaseKindLabels[item.kind] }} · {{ facilityApprovalLabels[item.approvalStatus] }}</span>
          </button>
          <div v-if="total > pageSize" class="facility-inline">
            <button type="button" class="facility-button" :disabled="current === 1 || loading" @click="movePage(-1)">上一页</button>
            <span class="facility-code">第 {{ current }} 页</span>
            <button type="button" class="facility-button" :disabled="current * pageSize >= total || loading" @click="movePage(1)">下一页</button>
          </div>
        </div>
      </section>

      <FacilityCaseDetail v-if="detail" :key="detail.summary.id" :detail="detail" @updated="acceptDetail" @busy="mutating = $event" @dismiss="dismissCase" />
      <div v-else class="facility-pane facility-empty" :aria-busy="detailLoading">
        <p v-if="detailError" class="facility-message is-error" role="alert">{{ detailError }}</p>
        <p v-else>{{ detailLoading ? '正在读取事件详情…' : '选择事件后查看影响来源、停用方案和复验履历。' }}</p>
      </div>
    </div>
  </section>
</template>

<style scoped>
.board-filter select { min-width: 180px; }
.board-refresh { align-self: end; }
.facility-board > .facility-board-heading { display: flex; justify-content: space-between; gap: var(--space-5); align-items: center; background: var(--color-nav-bg); color: var(--color-nav-ink-active); border-radius: var(--radius-md) var(--radius-md) 0 0; }
.facility-board-heading h2 { color: var(--color-nav-ink-active); }
.facility-board-copy { color: var(--color-nav-ink-hover); }
.facility-board-metrics { display: flex; margin: 0; gap: var(--space-5); flex-wrap: wrap; }
.facility-board-metrics dt { color: var(--color-nav-ink-hover); font-size: var(--text-sm); white-space: nowrap; }
.facility-board-metrics dd { margin: 0; font: 650 var(--text-2xl)/1.4 var(--font-mono); font-variant-numeric: tabular-nums; }
.facility-board-metrics dd[data-count]:not([data-count="0"]) { color: var(--color-nav-badge-alert-ink); }
.facility-source-cell { background: var(--color-bg-sunken); }
.facility-source-list { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: var(--space-3); margin: 0; padding: 0; list-style: none; }
.facility-source-list li { display: grid; align-content: start; gap: var(--space-1); padding: var(--space-3); border-inline-start: 2px solid var(--facility-warn); background: var(--color-surface); }
.facility-source-list button { width: fit-content; margin-top: var(--space-1); }
.facility-case-pick { display: grid; width: 100%; gap: var(--space-1); padding: var(--space-3); border: 1px solid var(--facility-border); border-inline-start: 3px solid var(--facility-border); border-radius: var(--radius-sm); background: var(--color-surface); font: inherit; text-align: start; color: var(--color-ink-2); overflow-wrap: anywhere; cursor: pointer; }
.facility-case-pick[aria-pressed="true"] { border-inline-start-color: var(--facility-accent); background: var(--color-brand-soft); }
@media (max-width: 750px) { .facility-board > .facility-board-heading { align-items: start; flex-direction: column; } }
</style>
