<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { message } from "ant-design-vue";
import { encodeInspectionPhoto, submitInspection, type InspectionResult } from "../api/inspection";
import type { TodoView } from "../api/todo";
import {
  fetchTodos,
  handleTodo,
  PRIORITY_LABELS,
  TODO_STATUS_LABELS,
  TODO_TYPE_LABELS,
} from "../api/todo";
import { sourceLabel } from "@shared/src/role";
import { useTodoBadgeStore } from "../stores/todoBadge";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";
import EquipmentDetailDrawer from "../components/EquipmentDetailDrawer.vue";
import InspectionDraftInput from "../components/InspectionDraftInput.vue";
import TablePager from "../components/TablePager.vue";

const props = defineProps<{ inspectionOnly?: boolean }>();
const emit = defineEmits<{ inspected: [todo: TodoView] }>();
const badge = useTodoBadgeStore();
const { canAt } = useRole();
const [messageApi, messageHolder] = message.useMessage();

// 默认只看待处理：待办页的第一屏应该是"现在该做什么"
const INITIAL_QUERY = {
  status: 0 as number | null,
  todoType: (props.inspectionOnly ? "INSPECTION" : null) as string | null,
  priority: null as number | null,
};

const { rows, total, page, size, query, loading, error, load, search, reset, goPage, changeSize } =
  useTable<TodoView, typeof INITIAL_QUERY>((params) => fetchTodos(props.inspectionOnly ? { ...params, todoType: "INSPECTION" } : params), INITIAL_QUERY, 10);

onMounted(async () => {
  await load();
  await badge.refresh();
});

const typeOptions = Object.entries(TODO_TYPE_LABELS).map(([value, label]) => ({ value, label }));
const priorityOptions = Object.entries(PRIORITY_LABELS).map(([code, label]) => ({
  value: Number(code),
  label,
}));
const statusOptions = Object.entries(TODO_STATUS_LABELS).map(([code, label]) => ({
  value: Number(code),
  label,
}));
const columns = [
  { title: "优先级", dataIndex: "priority", key: "priority", width: 108 },
  { title: "器材编号", dataIndex: "equipmentNo", key: "equipmentNo", width: 150 },
  { title: "器材型号", dataIndex: "modelName", key: "modelName", width: 180, ellipsis: true },
  { title: "点位", dataIndex: "locationName", key: "locationName", width: 150, ellipsis: true },
  { title: "应做处置", dataIndex: "todoType", key: "todoType", width: 118 },
  { title: "截止日", dataIndex: "dueDate", key: "dueDate", width: 116 },
  { title: "来源", dataIndex: "source", key: "source", width: 92 },
  { title: "状态", dataIndex: "status", key: "status", width: 92 },
  { title: "操作", key: "action", width: 110, align: "right" as const },
];

const handling = reactive({ id: null as number | null });
const detailItemId = ref<number | null>(null);
const detailOpen = ref(false);
const inspection = reactive({
  open: false,
  row: null as TodoView | null,
  result: null as InspectionResult | null,
  reason: "",
  photo: null as File | null,
  error: "",
  saving: false,
  fromDraft: false,
});
const canSubmitInspection = computed(() => canAt("inspection.submit", inspection.row?.locationId ?? null) && !inspection.saving
  && (inspection.result === 1 || (inspection.result === 2 && inspection.reason.trim().length > 0)));

function showEquipment(itemId: number) {
  detailItemId.value = itemId;
  detailOpen.value = true;
}

function openInspection(row: TodoView) {
  if (row.status !== 0 || row.todoType !== "INSPECTION" || !canAt("inspection.submit", row.locationId ?? null)) return;
  Object.assign(inspection, { open: true, row, result: null, reason: "", photo: null, error: "", fromDraft: false });
}

function applyInspectionDraft(result: InspectionResult, reason: string) {
  Object.assign(inspection, { result, reason, fromDraft: true });
}

function selectInspectionPhoto(event: Event) {
  inspection.photo = (event.target as HTMLInputElement).files?.[0] ?? null;
}

async function saveInspection() {
  const { row, result } = inspection;
  if (!row || result == null || !canSubmitInspection.value) return;
  inspection.saving = true;
  inspection.error = "";
  try {
    const photoBase64 = result === 2 ? await encodeInspectionPhoto(inspection.photo) : undefined;
    await submitInspection({
      itemId: row.itemId,
      todoId: row.id,
      result,
      ...(result === 2 ? { anomalyDesc: inspection.reason.trim() } : {}),
      ...(photoBase64 ? { photoBase64 } : {}),
      ...(inspection.fromDraft ? { source: "AGENT_DRAFT" as const } : {}),
    });
    inspection.open = false;
    messageApi.success("巡检记录已提交");
    emit("inspected", row);
    if (!props.inspectionOnly) showEquipment(row.itemId);
    await Promise.all([load(), badge.refresh()]);
  } catch (cause) {
    inspection.error = cause instanceof Error ? cause.message : "提交巡检失败";
  } finally {
    inspection.saving = false;
  }
}

async function handle(row: TodoView) {
  if (handling.id !== null || row.status !== 0 || row.todoType === "INSPECTION" || !canAt("todo.handle", row.locationId ?? null)) return;
  handling.id = row.id;
  try {
    await handleTodo(row.id);
    messageApi.success("已处理");
    await load();
    await badge.refresh();
  } catch (cause) {
    messageApi.error(cause instanceof Error ? cause.message : "处理失败");
  } finally {
    handling.id = null;
  }
}

function dueText(row: TodoView) {
  if (!row.dueDate) return "—";
  return row.dueDate;
}
</script>

<template>
  <section>
    <div class="toolbar">
      <a-select v-model:value="query.status" placeholder="状态" allow-clear style="width: 120px"
        @clear="query.status = null">
        <a-select-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value">{{ s.label }}</a-select-option>
      </a-select>
      <a-select v-if="!inspectionOnly" v-model:value="query.todoType" placeholder="待办类型" allow-clear style="width: 150px"
        @clear="query.todoType = null">
        <a-select-option v-for="t in typeOptions" :key="t.value" :label="t.label" :value="t.value">{{ t.label }}</a-select-option>
      </a-select>
      <a-select v-model:value="query.priority" placeholder="优先级" allow-clear style="width: 150px"
        @clear="query.priority = null">
        <a-select-option v-for="p in priorityOptions" :key="p.value" :label="p.label" :value="p.value">{{ p.label }}</a-select-option>
      </a-select>
      <a-button type="primary" ghost @click="search()">查询</a-button>
      <a-button type="link" @click="reset()">重置</a-button>
      <span class="hint">待处理 {{ badge.pending }} 条</span>
    </div>

    <p v-if="error" class="error">{{ error }}</p>

    <div class="table-wrap">
      <a-table :columns="columns" :data-source="rows" :loading="loading" :pagination="false"
        :scroll="{ x: 'max-content' }" row-key="id">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'priority'">
            <span class="priority" :data-priority="record.priority">{{ PRIORITY_LABELS[record.priority] ?? record.priority }}</span>
          </template>
          <template v-else-if="column.key === 'equipmentNo'">
            <a-button v-if="record.equipmentNo" type="link" size="small" class="num" @click="showEquipment(record.itemId)">
              {{ record.equipmentNo }}
            </a-button>
            <span v-else>—</span>
          </template>
          <template v-else-if="column.key === 'locationName'">{{ record.locationName ?? "未绑定点位" }}</template>
          <template v-else-if="column.key === 'todoType'">{{ TODO_TYPE_LABELS[record.todoType] ?? record.todoType }}</template>
          <template v-else-if="column.key === 'dueDate'"><span class="num">{{ dueText(record) }}</span></template>
          <template v-else-if="column.key === 'source'">{{ sourceLabel(record.source) }}</template>
          <template v-else-if="column.key === 'status'">
            <span class="status" :data-status="record.status">{{ TODO_STATUS_LABELS[record.status] ?? record.status }}</span>
          </template>
          <template v-else-if="column.key === 'action'">
            <a-button
              v-if="record.status === 0 && record.todoType === 'INSPECTION' && canAt('inspection.submit', record.locationId ?? null)"
              type="link"
              size="small"
              @click="openInspection(record)"
            >
              记录巡检
            </a-button>
            <a-button
              v-else-if="record.status === 0 && record.todoType !== 'INSPECTION' && canAt('todo.handle', record.locationId ?? null)"
              type="link"
              size="small"
              :loading="handling.id === record.id"
              @click="handle(record)"
            >
              处理
            </a-button>
            <span v-else class="no-action">—</span>
          </template>
        </template>
      </a-table>
    </div>

    <TablePager :total="total" :current="page" :page-size="size" @page="goPage" @size="changeSize" />

    <a-modal
      v-model:open="inspection.open"
      title="记录巡检"
      width="min(480px, 92vw)"
      :mask-closable="false"
      :keyboard="!inspection.saving"
      :closable="!inspection.saving"
    >
      <p class="inspection-target">
        <strong class="num">{{ inspection.row?.equipmentNo ?? "器材" }}</strong>
        <span>{{ inspection.row?.modelName }}</span>
        <span>{{ inspection.row?.locationName }}</span>
      </p>
      <InspectionDraftInput
        v-if="inspection.open && inspection.row?.equipmentNo"
        :equipment-no="inspection.row.equipmentNo"
        :disabled="inspection.saving"
        @apply="applyInspectionDraft"
      />
      <fieldset class="inspection-result" :disabled="inspection.saving">
        <legend>巡检结果</legend>
        <label><input v-model="inspection.result" type="radio" name="inspection-result" :value="1" /> 正常</label>
        <label><input v-model="inspection.result" type="radio" name="inspection-result" :value="2" /> 异常</label>
      </fieldset>
      <label v-if="inspection.result === 2" class="inspection-reason">
        异常说明（必填，最多 500 字）
        <textarea v-model="inspection.reason" rows="3" maxlength="500" :disabled="inspection.saving" required />
      </label>
      <label v-if="inspection.result === 2" class="inspection-reason">
        现场照片（可选，JPEG 或 PNG，最多 2 MB）
        <input type="file" accept="image/jpeg,image/png" capture="environment"
          :disabled="inspection.saving" @change="selectInspectionPhoto" />
      </label>
      <p v-if="inspection.result === 2" class="inspection-warning">提交后将生成整改记录，器材暂停计入可用台数。</p>
      <p v-if="inspection.error" class="error" role="alert">{{ inspection.error }}</p>
      <template #footer>
        <a-button :disabled="inspection.saving" @click="inspection.open = false">取消</a-button>
        <a-button type="primary" :loading="inspection.saving" :disabled="!canSubmitInspection" @click="saveInspection">
          提交巡检
        </a-button>
      </template>
    </a-modal>

    <EquipmentDetailDrawer v-model:open="detailOpen" :item-id="detailItemId" />
    <component :is="messageHolder" />
  </section>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin-bottom: var(--space-4);
}
.hint {
  margin-left: auto;
  font-size: var(--text-sm);
  color: var(--color-ink-4);
}
.error {
  margin: 0 0 var(--space-3);
  font-size: var(--text-sm);
  color: var(--risk-over);
}
.table-wrap {
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-md);
  overflow: hidden;
}
.priority {
  font-size: var(--text-xs);
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  color: var(--color-ink-3);
  background: var(--color-bg-sunken);
  border: 1px solid var(--color-line);
}
.priority[data-priority="1"] {
  color: var(--risk-over);
  background: color-mix(in srgb, var(--risk-over) 8%, #fff);
  border-color: color-mix(in srgb, var(--risk-over) 28%, #fff);
}
.priority[data-priority="2"] {
  color: var(--risk-soon);
  background: color-mix(in srgb, var(--risk-soon) 8%, #fff);
  border-color: color-mix(in srgb, var(--risk-soon) 28%, #fff);
}
.status {
  font-size: var(--text-xs);
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--color-line-strong);
  color: var(--color-ink-3);
}
.status[data-status="0"] {
  color: var(--risk-soon);
  border-color: color-mix(in srgb, var(--risk-soon) 30%, #fff);
  background: color-mix(in srgb, var(--risk-soon) 8%, #fff);
}
.no-action {
  font-size: var(--text-sm);
  color: var(--color-ink-4);
}
.inspection-target,
.inspection-result {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-3);
  margin: 0 0 var(--space-4);
}
.inspection-target {
  color: var(--color-ink-3);
}
.inspection-result {
  border: 0;
  padding: 0;
}
.inspection-result legend {
  margin-bottom: var(--space-2);
  color: var(--color-ink-1);
  font-weight: 600;
}
.inspection-reason {
  display: grid;
  gap: var(--space-2);
}
.inspection-reason textarea {
  width: 100%;
  border: 1px solid var(--color-line-strong);
  border-radius: var(--radius-sm);
  padding: var(--space-2);
  color: var(--color-ink-1);
  font: inherit;
  resize: vertical;
}
.inspection-warning {
  color: var(--risk-over);
  font-size: var(--text-sm);
}
</style>
