<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { getInspection, listInspections, type InspectionRecord } from "../api/inspection";
import { getRemediation, listRemediations, REMEDIATION_EVENT_LABELS, REMEDIATION_STATUS_LABELS,
  type RemediationDetail, type RemediationSummary } from "../api/remediation";
import { fetchTodos, type TodoView as TodoRow } from "../api/todo";
import { useRole } from "../hooks/useRole";
import TodoView from "./TodoView.vue";
import RemediationView from "./RemediationView.vue";

const { can } = useRole();
const stages = [
  { key: "todo", label: "待巡检", read: "todo.view" },
  { key: "inspection", label: "巡检记录", read: "inspection.view" },
  { key: "remediation", label: "整改", read: "remediation.view" },
  { key: "review", label: "待复核", read: "remediation.view" },
] as const;
type Stage = (typeof stages)[number];
type Row = { key: string; label: string; inspection?: InspectionRecord; remediation?: RemediationSummary };
const route = useRoute();
const stageKeys = new Set<Stage["key"]>(stages.map((stage) => stage.key));
function stageFromQuery(value: unknown): Stage["key"] | undefined {
  return typeof value === "string" && stageKeys.has(value as Stage["key"]) ? (value as Stage["key"]) : undefined;
}
const granted = computed(() => stages.filter((stage) => can(stage.read)));
const selectedStage = ref<Stage["key"]>(stageFromQuery(route?.query?.stage) ?? "todo");
watch(() => route?.query?.stage, (value) => {
  const next = stageFromQuery(value);
  if (next) selectedStage.value = next;
});
const active = computed(() => granted.value.find((stage) => stage.key === selectedStage.value) ?? granted.value[0]);
const rows = ref<Row[]>([]);
const counts = ref<Partial<Record<Stage["key"], number>>>({});
const current = ref(1);
const total = ref(0);
const size = 10;
const queueError = ref("");
const detailError = ref("");
const detailLoading = ref(false);
const busy = ref(false);
const actionOpen = ref(false);
const actionBusy = ref(false);
function onRemediationUpdated(detail: RemediationDetail) {
  if (detail.remediation.id !== remediation.value?.id) return;
  evidence.value = detail;
  remediation.value = detail.remediation;
  void refreshCounts();
  void refreshQueue();
}
const todo = ref<TodoRow>();
const record = ref<InspectionRecord>();
const remediation = ref<RemediationSummary>();
const evidence = ref<RemediationDetail>();
let generation = 0, detailGeneration = 0, countGeneration = 0;
function describe(cause: unknown) { return cause instanceof Error ? cause.message : "加载失败，请重试。"; }
function inspectionRow(row: InspectionRecord): Row {
  return { key: "inspection-" + row.id, label: "巡检 #" + row.id + " · 器材 #" + row.itemId + " · " + outcome(row), inspection: row };
}
function remediationRow(row: RemediationSummary): Row {
  return { key: "remediation-" + row.id, label: row.equipmentNo + " · " + REMEDIATION_STATUS_LABELS[row.status], remediation: row };
}
function outcome(row: InspectionRecord) { return row.result === 1 ? "正常" : "异常"; }

async function refreshCounts() {
  const seq = ++countGeneration;
  const producers: Record<Stage["key"], () => Promise<number>> = {
    todo: async () => (await fetchTodos({ current: 1, size: 1, todoType: "INSPECTION", status: 0 })).total,
    inspection: async () => (await listInspections({ current: 1, size: 1 })).total,
    remediation: async () => {
      const data = await Promise.all([
        listRemediations({ current: 1, size: 1, status: "REPORTED" }),
        listRemediations({ current: 1, size: 1, status: "ASSIGNED" }),
      ]);
      return data.reduce((sum, item) => sum + item.total, 0);
    },
    review: async () => (await listRemediations({ current: 1, size: 1, status: "REVIEW" })).total,
  };
  const results = await Promise.all(granted.value.map(async (stage) => {
    try { return [stage.key, await producers[stage.key]()] as const; }
    catch { return [stage.key, undefined] as const; }
  }));
  if (seq === countGeneration) counts.value = Object.fromEntries(results);
}

async function refreshQueue() {
  const seq = ++generation;
  queueError.value = "";
  rows.value = [];
  total.value = 0;
  const stage = active.value;
  busy.value = !!stage && stage.key !== "todo";
  if (!stage || stage.key === "todo") return;
  try {
    const query = { current: current.value, size };
    if (stage.key === "inspection") {
      const data = await listInspections(query);
      if (seq !== generation) return;
      rows.value = data.records.map(inspectionRow);
      total.value = data.total;
    } else {
      const data = await listRemediations({ ...query, status: stage.key === "review" ? "REVIEW" : "REPORTED,ASSIGNED" });
      if (seq !== generation) return;
      rows.value = data.records.map(remediationRow);
      total.value = data.total;
    }
  } catch (cause) { if (seq === generation) queueError.value = describe(cause); }
  finally { if (seq === generation) busy.value = false; }
}

function choose(key: Stage["key"]) {
  selectedStage.value = key;
  current.value = 1;
}
function clearDetail() {
  ++detailGeneration;
  todo.value = undefined;
  record.value = undefined;
  remediation.value = undefined;
  evidence.value = undefined;
  actionOpen.value = false;
  actionBusy.value = false;
  detailError.value = "";
  detailLoading.value = false;
}
async function select(row: Row, fromTodo?: TodoRow) {
  clearDetail();
  const seq = detailGeneration;
  todo.value = fromTodo;
  record.value = row.inspection;
  remediation.value = row.remediation;
  detailLoading.value = true;
  try {
    if (!record.value && can("inspection.view")) {
      const linked = row.remediation ? await getInspection(row.remediation.inspectionId)
        : fromTodo ? (await listInspections({ current: 1, size: 1, todoId: fromTodo.id })).records[0] : undefined;
      if (seq !== detailGeneration) return;
      record.value = linked;
    }
    if (!remediation.value && record.value && can("remediation.view") && record.value.result === 2) {
      const result = await listRemediations({ current: 1, size: 1, inspectionId: record.value.id });
      if (seq !== detailGeneration) return;
      remediation.value = result.records[0];
    }
    if (remediation.value && can("remediation.view")) {
      const result = await getRemediation(remediation.value.id);
      if (seq === detailGeneration) evidence.value = result;
    }
  } catch (cause) { if (seq === detailGeneration) detailError.value = describe(cause); }
  finally { if (seq === detailGeneration) detailLoading.value = false; }
}

async function onInspected(row: TodoRow) {
  await Promise.all([select({ key: "todo-" + row.id, label: "" }, row), refreshCounts()]);
}

watch(() => granted.value.map((stage) => stage.key).join(","), () => {
  clearDetail();
  void refreshCounts();
}, { immediate: true });
watch([active, current], () => void refreshQueue(), { immediate: true });
</script>

<template>
  <div class="operations-stack">
    <section class="operations-card" aria-label="巡检流程">
      <h2>巡检流程</h2>
      <nav class="operations-form" aria-label="巡检阶段">
        <button v-for="(stage, index) in stages" :key="stage.key" type="button" class="operations-button"
          :class="{ 'operations-primary': active?.key === stage.key }" :aria-pressed="active?.key === stage.key"
          :disabled="!can(stage.read) || actionBusy" @click="choose(stage.key)">
          {{ index + 1 }}. {{ stage.label }} · {{ can(stage.read) ? (counts[stage.key] ?? "—") : "无权限" }}
        </button>
      </nav>
      <p>整改数量不含已进入待复核的事项。巡检记录显示可见历史总数。</p>
      <div class="operations-form">
        <RouterLink v-if="can('inspection.view')" to="/mobile-inspection">现场扫码巡检</RouterLink>
        <button class="operations-button" type="button" @click="refreshCounts(); refreshQueue()">刷新阶段</button>
      </div>
    </section>
    <section v-if="active?.key === 'todo'" class="operations-card" aria-label="巡检待办队列">
      <h2>巡检待办</h2>
      <TodoView inspection-only @inspected="onInspected" />
    </section>
    <section v-else class="operations-card" aria-label="巡检阶段队列" :aria-busy="busy">
      <h2>{{ active?.label ?? "无访问权限" }}</h2>
      <p v-if="queueError" role="alert" class="operations-error">{{ queueError }}</p>
      <p v-else-if="busy" role="status">正在加载队列…</p>
      <p v-else-if="!rows.length">当前没有符合条件的记录。</p>
      <ul v-else class="inspection-queue">
        <li v-for="row in rows" :key="row.key">
          <button class="operations-button" type="button"
            :disabled="actionBusy" :aria-pressed="row.inspection ? record?.id === row.inspection.id : remediation?.id === row.remediation?.id"
            @click="select(row)">{{ row.label }}</button>
        </li>
      </ul>
      <div v-if="total > size" class="operations-form">
        <button class="operations-button" type="button" :disabled="current === 1 || busy" @click="current--">上一页</button>
        <span>第 {{ current }} 页 · 共 {{ total }} 条</span>
        <button class="operations-button" type="button" :disabled="current * size >= total || busy" @click="current++">下一页</button>
      </div>
    </section>
    <section class="operations-card operations-stack" aria-label="单笔巡检全流程">
      <h2>单笔巡检全流程</h2>
      <p v-if="detailLoading" role="status">正在加载关联记录…</p>
      <p v-if="detailError" role="alert" class="operations-error">{{ detailError }}</p>
      <p v-if="!todo && !record && !remediation && !detailLoading">选择一条记录，或提交一笔待办巡检。</p>
      <div v-else class="inspection-steps">
        <article><h3>待巡检</h3><p>{{ todo ? "待办 #" + todo.id + " · 已提交" : record?.todoId ? "待办 #" + record.todoId : record ? "无关联待办" : "—" }}</p></article>
        <article><h3>巡检记录</h3><p>{{ !can('inspection.view') ? "无权限" : record ? "#" + record.id + " · " + outcome(record) : "—" }}</p><p v-if="record">{{ record.inspectedAt }}</p></article>
        <article><h3>整改</h3><p>{{ !can('remediation.view') ? "无权限" : remediation ? "#" + remediation.id + " · " + REMEDIATION_STATUS_LABELS[remediation.status] : detailLoading || detailError ? "—" : record?.result === 1 ? "正常，无需整改" : "没有可见记录" }}</p>
          <button v-if="remediation && can('remediation.view')" class="operations-button" type="button"
            :disabled="actionBusy" :aria-expanded="actionOpen" @click="actionOpen = !actionOpen">{{ actionOpen ? "收起整改办理" : "办理或查看整改事项" }}</button></article>
        <article><h3>复核记录</h3><ul v-if="evidence?.events.some((event) => event.eventType === 'REMEDIATION_REVIEWED')">
          <li v-for="event in evidence.events.filter((item) => item.eventType === 'REMEDIATION_REVIEWED')" :key="event.id">
            {{ REMEDIATION_EVENT_LABELS[event.eventType] }} · {{ event.operatorName ?? "—" }} · {{ event.occurredAt }}
          </li>
        </ul><p v-else>{{ !can('remediation.view') ? "无权限" : detailLoading || detailError ? "—" : "没有可见复核记录" }}</p></article>
      </div>
      <RemediationView v-if="actionOpen && remediation && can('remediation.view')" :key="remediation.id"
        :workbench-case-id="remediation.id" @busy="actionBusy = $event" @updated="onRemediationUpdated" />
    </section>
  </div>
</template>

<style scoped>
.inspection-steps { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 210px), 1fr)); gap: 16px; }
.inspection-queue { padding-inline-start: 0; list-style: none; display: grid; gap: 8px; }
</style>
