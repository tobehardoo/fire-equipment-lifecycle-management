<script setup lang="ts">
import { computed, inject, onMounted, reactive, ref } from "vue";
import { ElMessage } from "element-plus";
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

const { can } = useRole();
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

onMounted(async () => {
  await load();
  try {
    const options = await loadOptions(true);
    models.value = options.models;
    locations.value = options.locations;
    await openCoverageDraft();
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : "无法载入采购选项");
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
    ElMessage.info("该点位当前没有此类别的配备缺口");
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
    await createRequest({
      modelId: form.modelId,
      quantity: form.quantity,
      reason: form.reason,
      targetLocationId: form.targetLocationId,
      remark: form.remark || undefined,
    });
    dialog.open = false;
    ElMessage.success("申请已提交，等待审批");
    await load();
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : "提交失败");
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
      <el-select v-model="query.status" placeholder="申请状态" clearable style="width: 150px">
        <el-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value" />
      </el-select>
      <el-button type="primary" plain @click="search()">查询</el-button>
      <el-button text @click="reset()">重置</el-button>
      <span class="spacer"></span>
      <el-button v-if="can('request.create')" type="primary" @click="openCreate">发起采购申请</el-button>
    </div>

    <p v-if="error" class="error">{{ error }}</p>

    <div class="table-wrap">
      <el-table v-loading="loading" :data="rows" style="width: 100%">
        <el-table-column label="申请单号" width="164">
          <template #default="{ row }"><span class="num">{{ row.requestNo }}</span></template>
        </el-table-column>
        <el-table-column prop="modelName" label="器材型号" min-width="190" show-overflow-tooltip />
        <el-table-column label="数量" width="76" align="right">
          <template #default="{ row }"><span class="num">{{ row.quantity }}</span></template>
        </el-table-column>
        <el-table-column label="申请原因" width="104">
          <template #default="{ row }">{{ REQUEST_REASON_LABELS[row.reason] ?? row.reason }}</template>
        </el-table-column>
        <el-table-column label="目标点位" min-width="150">
          <template #default="{ row }">{{ row.locationName ?? "—" }}</template>
        </el-table-column>
        <el-table-column label="状态" width="96">
          <template #default="{ row }">
            <span class="status" :data-status="row.status">{{ REQUEST_STATUS_LABELS[row.status] ?? row.status }}</span>
          </template>
        </el-table-column>
        <el-table-column label="申请人" width="110">
          <template #default="{ row }">{{ row.applicantName ?? "—" }}</template>
        </el-table-column>
        <el-table-column label="申请时间" width="140">
          <template #default="{ row }"><span class="num">{{ timeText(row.createTime) }}</span></template>
        </el-table-column>
      </el-table>
    </div>

    <div class="pager">
      <el-pagination
        background
        layout="total, sizes, prev, pager, next"
        :total="total"
        :current-page="page"
        :page-size="size"
        :page-sizes="[10, 20, 50]"
        @current-change="goPage"
        @size-change="changeSize"
      />
    </div>

    <el-dialog v-model="dialog.open" title="发起采购申请" width="460px" :close-on-click-modal="false">
      <el-form label-position="top">
        <el-form-item label="器材型号">
          <el-select v-model="form.modelId" placeholder="选择型号" filterable style="width: 100%">
            <el-option v-for="m in formModels" :key="m.id" :label="m.name" :value="m.id" />
          </el-select>
        </el-form-item>
        <p v-if="draftCategory && !formModels.length" class="error">
          还未维护「{{ draftCategory.label }}」类别的器材型号。
        </p>
        <el-form-item label="数量">
          <el-input-number v-model="form.quantity" :min="1" :max="999" style="width: 100%" />
        </el-form-item>
        <el-form-item label="申请原因">
          <el-select v-model="form.reason" style="width: 100%">
            <el-option
              v-for="(label, code) in REQUEST_REASON_LABELS"
              :key="code"
              :label="label"
              :value="Number(code)"
            />
          </el-select>
        </el-form-item>
        <el-form-item :label="draftCategory ? '补配点位' : '目标点位（可选）'">
          <el-select v-model="form.targetLocationId" placeholder="选定后入库即可绑定"
            :clearable="!draftCategory" :disabled="Boolean(draftCategory)" style="width: 100%">
            <el-option v-for="l in locations" :key="l.id" :label="l.name" :value="l.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="补充说明" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialog.open = false">取消</el-button>
        <el-button type="primary" :loading="dialog.loading" :disabled="!canSubmit" @click="submit">
          提交
        </el-button>
      </template>
    </el-dialog>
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
:deep(.el-table th.el-table__cell) {
  font-size: var(--text-xs);
  font-weight: 500;
  letter-spacing: var(--tracking-label);
  color: var(--color-ink-4);
}
:deep(.el-table td.el-table__cell) {
  padding: 11px 0;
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
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--space-4);
}
</style>
