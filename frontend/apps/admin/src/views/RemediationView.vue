<script setup lang="ts">
import { computed, reactive, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { encodeInspectionPhoto } from "../api/inspection";
import {
  DISPOSITION_LABELS,
  REMEDIATION_EVENT_LABELS,
  REMEDIATION_STATUS_LABELS,
  getRemediation,
  getRemediationAssignees,
  listRemediations,
  remediationEvidenceUrl,
  submitRemediationAction,
  type RemediationAssignee,
  type RemediationDetail,
  type RemediationEvent,
} from "../api/remediation";
import RemediationActions from "../components/RemediationActions.vue";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";
import { useAuthStore } from "../stores/auth";

const props = defineProps<{ workbenchCaseId?: number }>();
const emit = defineEmits<{ updated: [detail: RemediationDetail]; busy: [value: boolean] }>();
const route = useRoute();
const auth = useAuthStore();
const { can } = useRole();
const canAssign = computed(() => detail.value != null && can("remediation.assign", detail.value.remediation.locationId));
const canReview = computed(() => detail.value != null && can("remediation.review", detail.value.remediation.locationId));
const canDoWork = computed(() => detail.value != null && can("remediation.work", detail.value.remediation.locationId)
  && auth.user?.businessUserId != null
  && auth.user.businessUserId === detail.value?.remediation.assigneeId);
const filters = [
  { value: "open", label: "待处置" },
  { value: "overdue", label: "已超期" },
  { value: "closed", label: "已结束" },
] as const;
type Filter = (typeof filters)[number]["value"];

const { rows, total, page, size, query, loading, error, load, search, goPage } = useTable(
  (params) => listRemediations({
    current: params.current,
    size: params.size,
    open: params.filter !== "closed",
    overdue: params.filter === "overdue" ? true : undefined,
    itemId: params.itemId,
  }),
  { filter: "open" as Filter, itemId: null as number | null },
  20,
);

const detail = ref<RemediationDetail | null>(null);
const assignees = ref<RemediationAssignee[]>([]);
const pane = reactive({
  id: null as number | null, loading: false, saving: false,
  error: "", saveError: "", assigneesError: "", revision: 0,
});
let detailSequence = 0;

watch(() => pane.saving, (value) => emit("busy", value));
watch(() => props.workbenchCaseId, (value) => {
  if (value != null) void openDetail(value);
}, { immediate: true });
watch(() => route?.query.itemId, (value) => {
  if (props.workbenchCaseId != null) return;
  query.value.itemId = asId(value);
  void search();
}, { immediate: true });
watch(() => route?.query.caseId, (value) => {
  if (props.workbenchCaseId != null) return;
  const id = asId(value);
  if (id != null) void openDetail(id);
}, { immediate: true });

function asId(value: unknown) {
  if (typeof value !== "string" || !/^\d+$/.test(value)) return null;
  const id = Number(value);
  return Number.isSafeInteger(id) && id > 0 ? id : null;
}

function setFilter(filter: Filter) {
  query.value.filter = filter;
  void search();
}

async function openDetail(id: number) {
  const seq = ++detailSequence;
  Object.assign(pane, { id, loading: true, error: "", saveError: "", assigneesError: "" });
  detail.value = null;
  assignees.value = [];
  try {
    const result = await getRemediation(id);
    if (seq !== detailSequence) return;
    detail.value = result;
    pane.revision += 1;
    if (canAssign.value && ["REPORTED", "ASSIGNED"].includes(result.remediation.status)) {
      try {
        const options = await getRemediationAssignees(id);
        if (seq === detailSequence) assignees.value = options;
      } catch (cause) {
        if (seq === detailSequence) pane.assigneesError = errorText(cause, "加载责任人失败");
      }
    }
  } catch (cause) {
    if (seq === detailSequence) pane.error = errorText(cause, "加载整改详情失败");
  } finally {
    if (seq === detailSequence) pane.loading = false;
  }
}

async function applyAction(
  action: "assign" | "work" | "review" | "refer-scrap",
  payload: object,
  photo: File | null = null,
) {
  const id = pane.id;
  if (id == null || pane.saving) return;
  const allowed = action === "assign" ? canAssign.value : action === "work" ? canDoWork.value : canReview.value;
  if (!allowed) return;
  Object.assign(pane, { saving: true, saveError: "" });
  try {
    const photoBase64 = await encodeInspectionPhoto(photo);
    await submitRemediationAction(id, action, { ...payload, ...(photoBase64 ? { photoBase64 } : {}) });
    if (props.workbenchCaseId != null) {
      if (pane.id === id) {
        await openDetail(id);
        if (detail.value && pane.id === id) emit("updated", detail.value);
      }
    } else {
      await Promise.all([pane.id === id ? openDetail(id) : Promise.resolve(), load()]);
      if (!rows.value.length && page.value > 1) await goPage(page.value - 1);
    }
  } catch (cause) {
    if (pane.id === id) pane.saveError = errorText(cause, "提交整改操作失败");
  } finally {
    pane.saving = false;
  }
}

function errorText(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback;
}

function displayTime(time: string) {
  return time.replace("T", " ").slice(0, 16);
}

function eventSummary(event: RemediationEvent): string[] {
  if (!event.detail) return [];
  try {
    const details = JSON.parse(event.detail) as Record<string, unknown>;
    const sentences: string[] = [];
    if (typeof details.disposition === "string") {
      const label = DISPOSITION_LABELS[details.disposition as keyof typeof DISPOSITION_LABELS];
      if (label) sentences.push(label);
    }
    if (typeof details.assigneeName === "string") sentences.push(`责任人 ${details.assigneeName}`);
    if (typeof details.dueDate === "string") sentences.push(`期限 ${details.dueDate}`);
    if (typeof details.passed === "boolean") sentences.push(details.passed ? "复验通过" : "退回整改");
    if (typeof details.note === "string") sentences.push(details.note);
    return sentences;
  } catch {
    return [event.detail];
  }
}
</script>

<template>
  <section class="remediations" :class="{ embedded: workbenchCaseId != null }">
    <div v-if="workbenchCaseId == null" class="worklist" :aria-busy="loading">
      <header class="list-head">
        <div class="filters" role="group" aria-label="整改状态">
          <button v-for="filter in filters" :key="filter.value" type="button"
            :aria-pressed="query.filter === filter.value" @click="setFilter(filter.value)">
            {{ filter.label }}
          </button>
        </div>
        <span>{{ total }} 条记录</span>
      </header>
      <p v-if="error" class="callout" role="alert">{{ error }}</p>
      <p v-else-if="loading && !rows.length" class="callout">正在加载整改记录…</p>
      <p v-else-if="!rows.length" class="callout">没有符合条件的整改记录</p>
      <ul v-else class="case-list">
        <li v-for="row in rows" :key="row.id">
          <button class="case-row" type="button" :aria-pressed="pane.id === row.id" :disabled="pane.saving"
            @click="openDetail(row.id)">
            <span class="case-heading">
              <strong class="num">{{ row.equipmentNo }}</strong>
              <span class="case-status" :data-status="row.status">{{ REMEDIATION_STATUS_LABELS[row.status] }}</span>
            </span>
            <span class="case-anomaly">{{ row.anomalyDescription }}</span>
            <span class="case-meta">{{ row.locationName ?? "未绑定点位" }} · {{ row.assigneeName ?? "待分派" }}</span>
            <span class="case-date">期限 <span class="num">{{ row.dueDate }}</span></span>
          </button>
        </li>
      </ul>
      <nav v-if="total > size" class="list-pages" aria-label="整改记录分页">
        <button type="button" :disabled="page <= 1 || loading" @click="goPage(page - 1)">上一页</button>
        <span class="num">{{ page }} / {{ Math.ceil(total / size) }}</span>
        <button type="button" :disabled="page * size >= total || loading" @click="goPage(page + 1)">下一页</button>
      </nav>
    </div>

    <article class="case-pane" :aria-busy="pane.loading || pane.saving" aria-label="整改详情">
      <p v-if="pane.error" class="callout" role="alert">{{ pane.error }}</p>
      <p v-else-if="!detail" class="callout">{{ pane.loading ? "正在加载详情…" : "选择一条记录查看处置和证据" }}</p>
      <template v-else>
        <header class="case-title">
          <div>
            <h2 class="num">{{ detail.remediation.equipmentNo }}</h2>
            <p>{{ detail.remediation.locationName ?? "未绑定点位" }}</p>
          </div>
          <span class="case-status" :data-status="detail.remediation.status">
            {{ REMEDIATION_STATUS_LABELS[detail.remediation.status] }}
          </span>
        </header>
        <p class="case-description">{{ detail.remediation.anomalyDescription }}</p>
        <dl class="case-facts">
          <div><dt>报告人</dt><dd>{{ detail.remediation.reporterName ?? "—" }}</dd></div>
          <div><dt>责任人</dt><dd>{{ detail.remediation.assigneeName ?? "待分派" }}</dd></div>
          <div><dt>完成期限</dt><dd class="num">{{ detail.remediation.dueDate }}</dd></div>
          <div><dt>处置方式</dt><dd>{{ detail.remediation.disposition ? DISPOSITION_LABELS[detail.remediation.disposition] : "待分派" }}</dd></div>
        </dl>
        <p v-if="pane.saveError" class="callout" role="alert">{{ pane.saveError }}</p>
        <RemediationActions :key="pane.revision" :remediation="detail.remediation" :can-assign="canAssign" :can-review="canReview"
          :can-do-work="canDoWork" :assignees="assignees" :assignees-error="pane.assigneesError"
          :busy="pane.saving" @submit="applyAction" />
        <h3 class="history-title">处置记录与证据</h3>
        <ol v-if="detail.events.length" class="case-history">
          <li v-for="event in detail.events" :key="event.id">
            <strong>{{ REMEDIATION_EVENT_LABELS[event.eventType] ?? event.eventType }}</strong>
            <p class="event-meta">{{ event.operatorName ?? "—" }} · {{ displayTime(event.occurredAt) }}</p>
            <p v-for="(line, index) in eventSummary(event)" :key="index">{{ line }}</p>
            <a v-if="event.evidenceId" :href="remediationEvidenceUrl(detail.remediation.id, event.evidenceId)"
              target="_blank" rel="noopener noreferrer">查看证据照片</a>
          </li>
        </ol>
        <p v-else class="event-meta">暂无处置记录</p>
      </template>
    </article>
  </section>
</template>

<style scoped>
.remediations {
  display: grid;
  grid-template-columns: minmax(260px, 2fr) minmax(0, 3fr);
  gap: var(--space-4);
  align-items: start;
}
.remediations.embedded { grid-template-columns: minmax(0, 1fr); }
.worklist, .case-pane {
  min-width: 0;
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-md);
}
.list-head, .list-pages, .case-heading, .case-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--space-2);
}
.list-head, .list-pages { padding: var(--space-3); }
.list-head > span, .case-meta, .case-date, .case-title p, .event-meta { color: var(--color-ink-3); font-size: var(--text-sm); }
.filters { display: flex; flex-wrap: wrap; gap: var(--space-1); }
.filters button, .list-pages button {
  padding: var(--space-2);
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--color-ink-2);
  font: inherit;
  cursor: pointer;
}
.filters button[aria-pressed="true"] { color: var(--color-brand); border-color: var(--color-line-strong); }
.list-pages button:disabled { opacity: .45; cursor: default; }
.case-list, .case-history { list-style: none; margin: 0; padding: 0; }
.case-row {
  display: grid;
  gap: var(--space-1);
  width: 100%;
  border: 0;
  border-top: 1px solid var(--color-line);
  border-left: 3px solid transparent;
  background: transparent;
  color: var(--color-ink-1);
  padding: var(--space-3);
  text-align: left;
  font: inherit;
  cursor: pointer;
}
.case-row:hover, .case-row[aria-pressed="true"] { background: var(--color-bg-sunken); }
.case-row[aria-pressed="true"] { border-left-color: var(--color-brand); }
.case-anomaly { overflow-wrap: anywhere; }
.case-status {
  display: inline-block;
  border: 1px solid currentColor;
  border-radius: var(--radius-pill);
  padding: 1px var(--space-2);
  color: var(--color-ink-3);
  font-size: var(--text-xs);
  white-space: nowrap;
}
.case-status[data-status="REPORTED"], .case-status[data-status="ASSIGNED"] { color: var(--risk-over); }
.case-status[data-status="REVIEW"] { color: var(--risk-soon); }
.case-status[data-status="RESOLVED"] { color: var(--color-brand); }
.case-pane { padding: var(--space-4); }
.case-title { align-items: flex-start; }
.case-title h2 { margin: 0; font-size: 22px; }
.case-title p, .callout { margin: var(--space-1) 0 0; }
.worklist .callout { margin: 0; padding: var(--space-4); border-top: 1px solid var(--color-line); }
.callout[role="alert"] { color: var(--risk-over); }
.case-description {
  border-left: 3px solid var(--risk-over);
  background: var(--color-bg-sunken);
  margin: var(--space-3) 0;
  padding: var(--space-2) var(--space-3);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.case-facts { display: grid; grid-template-columns: repeat(2, 1fr); gap: var(--space-3); margin: 0 0 var(--space-4); }
.case-facts dt { color: var(--color-ink-3); font-size: var(--text-xs); }
.case-facts dd { margin: 0; overflow-wrap: anywhere; }
.history-title { margin: var(--space-4) 0 var(--space-2); font-size: var(--text-base); }
.case-history li { border-top: 1px solid var(--color-line); padding: var(--space-2) 0; }
.case-history p { margin: 2px 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.case-history a { color: var(--color-brand); text-underline-offset: 2px; text-decoration: underline; }
@media (max-width: 720px) {
  .remediations { grid-template-columns: 1fr; }
  .case-list { max-height: 280px; overflow: auto; }
}
</style>
