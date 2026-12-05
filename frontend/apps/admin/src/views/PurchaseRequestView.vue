<script setup lang="ts">
import { computed, inject, onMounted, reactive, ref } from "vue";
import { message } from "ant-design-vue";
import { routeLocationKey } from "vue-router";
import type { Option } from "../api/equipment";
import { loadOptions } from "../api/equipment";
import { fetchCoverage, type CoverageCategory } from "../api/complianceOperations";
import type { PurchaseRequestView } from "../api/purchase";
import {
  createRequest,
  fetchRequests,
  REQUEST_REASON_LABELS,
  REQUEST_STATUS_LABELS,
} from "../api/purchase";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";
import TablePager from "../components/TablePager.vue";

const props = defineProps<{ createOnly?: boolean }>();
const emit = defineEmits<{ created: [request: PurchaseRequestView] }>();
const { can } = useRole();
const [messageApi, messageHolder] = message.useMessage();
const route = inject(routeLocationKey, null);

const INITIAL_QUERY = { status: null as number | null };

const { rows, total, page, size, query, loading, error, load, search, reset, goPage, changeSize } =
  useTable<PurchaseRequestView, typeof INITIAL_QUERY>(
    (params) => fetchRequests({ ...params, modelId: null }),
    INITIAL_QUERY,
    10,
  );

const models = ref<Array<Option & { category?: string | null }>>([]);
const locations = ref<Option[]>([]);
const draftCategory = ref<CoverageCategory | null>(null);
const formModels = computed(() => {
  const category = draftCategory.value;
  if (!category) return models.value;
  return models.value.filter((model) => [category.code, category.label].includes(model.category?.trim() ?? ""));
});
const statusOptions = Object.entries(REQUEST_STATUS_LABELS).map(([code, label]) => ({
  value: Number(code),
  label,
}));
const columns = [
  { title: "申请单号", dataIndex: "requestNo", key: "requestNo", width: 164 },
  { title: "器材型号", dataIndex: "modelName", key: "modelName", width: 190, ellipsis: true },
  { title: "数量", dataIndex: "quantity", key: "quantity", width: 76, align: "right" as const },
  { title: "申请原因", dataIndex: "reason", key: "reason", width: 104 },
  { title: "目标点位", dataIndex: "locationName", key: "locationName", width: 150, ellipsis: true },
  { title: "状态", dataIndex: "status", key: "status", width: 96 },
  { title: "申请人", dataIndex: "applicantName", key: "applicantName", width: 110 },
  { title: "申请时间", dataIndex: "createTime", key: "createTime", width: 140 },
];

onMounted(async () => {
  if (!props.createOnly) await load();
  try {
    const options = await loadOptions(true);
    models.value = options.models;
    locations.value = options.locations;
    if (!props.createOnly) await openCoverageDraft();
  } catch (cause) {
    messageApi.error(cause instanceof Error ? cause.message : "无法载入采购选项");
  }
});

const dialog = reactive({ open: false, loading: false });
const form = reactive({
  modelId: null as number | null,
  quantity: 1,
  reason: 1,
  targetLocationId: null as number | null,
  remark: "",
});

const canSubmit = computed(
  () => form.modelId != null && form.quantity >= 1 && form.quantity <= 999 && !dialog.loading,
);

function openCreate() {
  draftCategory.value = null;
  dialog.open = true;
  form.modelId = null;
  form.quantity = 1;
  form.reason = 1;
  form.targetLocationId = null;
  form.remark = "";
}

async function openCoverageDraft() {
  const locationId = route?.query.coverageLocationId;
  const categoryCode = route?.query.coverageCategory;
  const suggestedQuantity = route?.query.coverageQuantity;
  if (!can("request.create") || typeof locationId !== "string" || typeof categoryCode !== "string"
      || typeof suggestedQuantity !== "string" || !/^\d+$/.test(locationId) || !/^\d+$/.test(suggestedQuantity)) {
    return;
  }
  const id = Number(locationId);
  if (!Number.isSafeInteger(id) || id < 1 || Number(suggestedQuantity) < 1) return;

  const coverage = await fetchCoverage(id);
  const point = coverage.locations.find((location) => location.locationId === id);
  const gap = point?.requirements.find((entry) => entry.category === categoryCode);
  const category = coverage.categories.find((entry) => entry.code === categoryCode);
  if (!point || !gap || gap.gapCount < 1 || !category) {
    messageApi.info("该点位当前没有此类别的配备缺口");
    return;
  }
  openCreate();
  draftCategory.value = category;
  form.targetLocationId = id;
  form.quantity = Math.min(gap.gapCount, 999);
  form.remark = `补齐「${point.locationName}」${category.label}配备缺口`;
  if (formModels.value.length === 1) form.modelId = formModels.value[0]?.id ?? null;
}

async function submit() {
  if (!canSubmit.value || form.modelId == null || !can("request.create")) return;
  dialog.loading = true;
  try {
    const created = await createRequest({
      modelId: form.modelId,
      quantity: form.quantity,
      reason: form.reason,
      targetLocationId: form.targetLocationId,
      remark: form.remark || undefined,
    });
    dialog.open = false;
    messageApi.success("申请已提交，等待审批");
    emit("created", created);
    if (!props.createOnly) await load();
  } catch (cause) {
    messageApi.error(cause instanceof Error ? cause.message : "提交失败");
  } finally {
    dialog.loading = false;
  }
}

function timeText(value?: string | null) {
  return value ? value.replace("T", " ").slice(0, 16) : "—";
}
</script>

<template>
  <section>
    <div class="toolbar">
      <template v-if="!createOnly"><a-select v-model:value="query.status" placeholder="申请状态" allow-clear style="width: 150px"
        @clear="query.status = null">
        <a-select-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value">{{ s.label }}</a-select-option>
      </a-select>
      <a-button type="primary" ghost @click="search()">查询</a-button>
      <a-button type="link" @click="reset()">重置</a-button>
      <span class="spacer"></span></template>
      <a-button v-if="can('request.create')" type="primary" @click="openCreate">发起采购申请</a-button>
    </div>

    <p v-if="error" class="error">{{ error }}</p>

    <div v-if="!createOnly" class="table-wrap">
      <a-table :columns="columns" :data-source="rows" :loading="loading" :pagination="false"
        :scroll="{ x: 'max-content' }" row-key="id">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'requestNo'"><span class="num">{{ record.requestNo }}</span></template>
          <template v-else-if="column.key === 'quantity'"><span class="num">{{ record.quantity }}</span></template>
          <template v-else-if="column.key === 'reason'">{{ REQUEST_REASON_LABELS[record.reason] ?? record.reason }}</template>
          <template v-else-if="column.key === 'locationName'">{{ record.locationName ?? "—" }}</template>
          <template v-else-if="column.key === 'status'">
            <span class="status" :data-status="record.status">{{ REQUEST_STATUS_LABELS[record.status] ?? record.status }}</span>
          </template>
          <template v-else-if="column.key === 'applicantName'">{{ record.applicantName ?? "—" }}</template>
          <template v-else-if="column.key === 'createTime'"><span class="num">{{ timeText(record.createTime) }}</span></template>
        </template>
      </a-table>
    </div>

    <TablePager v-if="!createOnly" :total="total" :current="page" :page-size="size" @page="goPage" @size="changeSize" />

    <a-modal v-model:open="dialog.open" title="发起采购申请" :width="460" :mask-closable="false">
      <a-form layout="vertical">
        <a-form-item label="器材型号">
          <a-select v-model:value="form.modelId" placeholder="选择型号" show-search option-filter-prop="label" style="width: 100%">
            <a-select-option v-for="m in formModels" :key="m.id" :label="m.name" :value="m.id">{{ m.name }}</a-select-option>
          </a-select>
          <div v-if="draftCategory && !formModels.length" class="error">
            还未维护「{{ draftCategory.label }}」类别的器材型号。
          </div>
        </a-form-item>
        <a-form-item label="数量">
          <a-input-number v-model:value="form.quantity" :min="1" :max="999" style="width: 100%" />
        </a-form-item>
        <a-form-item label="申请原因">
          <a-select v-model:value="form.reason" style="width: 100%">
            <a-select-option
              v-for="(label, code) in REQUEST_REASON_LABELS"
              :key="code"
              :label="label"
              :value="Number(code)"
            >{{ label }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item :label="draftCategory ? '补配点位' : '目标点位（可选）'">
          <a-select v-model:value="form.targetLocationId" placeholder="选定后入库即可绑定"
            :allow-clear="!draftCategory" :disabled="Boolean(draftCategory)"
            style="width: 100%" @clear="form.targetLocationId = null">
            <a-select-option v-for="l in locations" :key="l.id" :label="l.name" :value="l.id">{{ l.name }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="备注">
          <a-textarea v-model:value="form.remark" :rows="2" placeholder="补充说明" />
        </a-form-item>
      </a-form>

      <template #footer>
        <a-button @click="dialog.open = false">取消</a-button>
        <a-button type="primary" :loading="dialog.loading" :disabled="!canSubmit" @click="submit">
          提交
        </a-button>
      </template>
    </a-modal>
    <component :is="messageHolder" />
  </section>
</template>

<style scoped>
.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  align-items: center;
  margin-bottom: var(--space-4);
}
.spacer {
  flex: 1;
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
.status {
  font-size: var(--text-xs);
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--color-line-strong);
  color: var(--color-ink-3);
}
.status[data-status="10"] {
  color: var(--risk-soon);
  border-color: color-mix(in srgb, var(--risk-soon) 30%, #fff);
  background: color-mix(in srgb, var(--risk-soon) 8%, #fff);
}
.status[data-status="20"] {
  color: var(--color-brand);
  border-color: var(--color-brand-line);
  background: var(--color-brand-soft);
}
.status[data-status="30"] {
  color: var(--risk-over);
  border-color: color-mix(in srgb, var(--risk-over) 30%, #fff);
  background: color-mix(in srgb, var(--risk-over) 8%, #fff);
}
.status[data-status="40"] {
  color: var(--color-ink-3);
  background: var(--color-bg-sunken);
}
</style>
