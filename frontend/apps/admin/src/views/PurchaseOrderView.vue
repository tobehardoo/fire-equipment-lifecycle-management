<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { fetchModelOptions, type Option } from "../api/equipment";
import {
  fetchOrderLines,
  fetchOrders,
  fetchSuppliers,
  ORDER_STATUS_LABELS,
  receiveOrder,
  type OrderLine,
  type OrderReceipt,
  type PurchaseOrder,
  type SupplierOption,
} from "../api/purchase";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";

const { can } = useRole();
const { rows, total, page, size, query, loading, error, load, search, goPage, changeSize } =
  useTable<PurchaseOrder, { status: number | null }>(fetchOrders, { status: 30 }, 10);

const models = ref<Option[]>([]);
const suppliers = ref<SupplierOption[]>([]);
const open = ref(false);
const selected = ref<PurchaseOrder | null>(null);
const lines = ref<OrderLine[]>([]);
const producedDates = ref<Record<number, string>>({});
const receipt = ref<OrderReceipt | null>(null);
const loadingLines = ref(false);
const detailError = ref("");
const submitting = ref(false);
let detailRequest = 0;

const pendingLines = computed(() => lines.value.filter((line) => (line.inboundQuantity ?? 0) < line.quantity));
const awaitingReceipt = computed(() => selected.value?.status === 30 && can("order.receive"));
const today = new Date();
const maxDate = [today.getFullYear(), today.getMonth() + 1, today.getDate()]
  .map((part) => String(part).padStart(2, "0"))
  .join("-");
const canSubmit = computed(() => awaitingReceipt.value && !loadingLines.value && !submitting.value
  && pendingLines.value.length > 0
  && pendingLines.value.every(({ id }) => producedDates.value[id] && producedDates.value[id] <= maxDate));

onMounted(async () => {
  const [, modelResult, supplierResult] = await Promise.allSettled([load(), fetchModelOptions(), fetchSuppliers()]);
  if (modelResult.status === "fulfilled") models.value = modelResult.value;
  if (supplierResult.status === "fulfilled") suppliers.value = supplierResult.value;
});

function modelName(id: number) {
  return models.value.find((model) => model.id === id)?.name ?? `型号 #${id}`;
}

function supplierName(id: number | null | undefined) {
  if (id == null) return "—";
  return suppliers.value.find((supplier) => supplier.id === id)?.name ?? `供应商 #${id}`;
}

function statusText(status: number | null | undefined) {
  return status == null ? "—" : (ORDER_STATUS_LABELS[status] ?? String(status));
}

function amountText(amount: number | null | undefined) {
  return amount == null ? "—" : Number(amount).toFixed(2);
}

async function loadLines(id: number) {
  const request = ++detailRequest;
  loadingLines.value = true;
  detailError.value = "";
  try {
    const result = await fetchOrderLines(id);
    if (request === detailRequest) lines.value = result;
  } catch (cause) {
    if (request === detailRequest) {
      detailError.value = cause instanceof Error ? cause.message : "采购单明细加载失败";
    }
  } finally {
    if (request === detailRequest) loadingLines.value = false;
  }
}

async function showDetails(order: PurchaseOrder) {
  selected.value = order;
  receipt.value = null;
  producedDates.value = {};
  lines.value = [];
  open.value = true;
  await loadLines(order.id);
}

async function confirmReceipt() {
  const order = selected.value;
  if (!order || !canSubmit.value) return;
  submitting.value = true;
  detailError.value = "";
  try {
    receipt.value = await receiveOrder(order.id, pendingLines.value.map((line) => ({
      lineId: line.id,
      producedAt: producedDates.value[line.id],
    })));
    selected.value = { ...order, status: receipt.value.status };
    await Promise.all([loadLines(order.id), load()]);
  } catch (cause) {
    detailError.value = cause instanceof Error ? cause.message : "入库失败";
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <section>
    <div class="toolbar">
      <el-select v-model="query.status" aria-label="采购单状态" placeholder="全部状态" clearable style="width: 150px">
        <el-option v-for="(label, status) in ORDER_STATUS_LABELS" :key="status" :label="label" :value="Number(status)" />
      </el-select>
      <el-button type="primary" plain @click="search()">查询</el-button>
      <span class="count">共 {{ total }} 单</span>
    </div>

    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <div class="table-wrap">
      <el-table v-loading="loading" :data="rows" empty-text="暂无采购单">
        <el-table-column prop="orderNumber" label="采购单号" min-width="180" class-name="num" />
        <el-table-column label="供应商" min-width="140" show-overflow-tooltip>
          <template #default="{ row }">{{ supplierName(row.supplierId) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="108">
          <template #default="{ row }">
            <el-tag :type="row.status === 40 ? 'success' : 'info'" effect="plain">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="总金额（元）" width="130" align="right" class-name="num">
          <template #default="{ row }">{{ amountText(row.totalAmount) }}</template>
        </el-table-column>
        <el-table-column label="预计交付日" width="130" class-name="num">
          <template #default="{ row }">{{ row.expectedDeliveryDate ?? "—" }}</template>
        </el-table-column>
        <el-table-column label="操作" width="106" align="right">
          <template #default="{ row }">
            <el-button type="primary" size="small" text @click="showDetails(row)">查看明细</el-button>
          </template>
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

    <el-dialog
      v-model="open"
      :title="selected?.orderNumber ? `采购单 ${selected.orderNumber}` : '采购单明细'"
      width="min(680px, 92vw)"
      :close-on-click-modal="false"
      :close-on-press-escape="!submitting"
      :show-close="!submitting"
    >
      <div v-if="selected" class="order-head">
        <span>{{ supplierName(selected.supplierId) }}</span>
        <el-tag :type="selected.status === 40 ? 'success' : 'info'" effect="plain">{{ statusText(selected.status) }}</el-tag>
      </div>

      <div v-if="receipt" class="receipt" role="status">
        <strong>已入库 {{ receipt.generated }} 台</strong>
        <ul v-if="receipt.equipmentNumbers?.length" aria-label="生成的器材编号">
          <li v-for="number in receipt.equipmentNumbers" :key="number" class="num">{{ number }}</li>
        </ul>
      </div>

      <p v-if="awaitingReceipt && pendingLines.length" class="hint">
        按器材铭牌登记实际生产日期，同一采购明细的器材使用同一日期。确认后生成逐台编号。
      </p>
      <p v-if="detailError" class="error" role="alert">{{ detailError }}</p>
      <p v-else-if="loadingLines" class="hint" role="status">正在加载采购明细…</p>
      <p v-else-if="lines.length === 0" class="hint">暂无采购明细。</p>
      <ul v-if="lines.length" class="lines">
        <li v-for="line in lines" :key="line.id">
          <div class="line-description">
            <strong>{{ modelName(line.modelId) }}</strong>
            <small>已入库 {{ line.inboundQuantity ?? 0 }} / {{ line.quantity }} 台</small>
          </div>
          <label v-if="awaitingReceipt && (line.inboundQuantity ?? 0) < line.quantity" class="date-field">
            实际生产日期
            <input
              v-model="producedDates[line.id]"
              type="date"
              :max="maxDate"
              :disabled="submitting"
              :aria-label="`${modelName(line.modelId)}实际生产日期，明细 ${line.id}`"
              required
            />
          </label>
        </li>
      </ul>
      <template #footer>
        <el-button :disabled="submitting" @click="open = false">关闭</el-button>
        <el-button v-if="awaitingReceipt" type="primary" :loading="submitting" :disabled="!canSubmit" @click="confirmReceipt">
          确认入库
        </el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.toolbar,
.order-head {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  margin-bottom: var(--space-4);
}
.count {
  margin-left: auto;
  color: var(--color-ink-4);
}
.table-wrap {
  overflow: hidden;
  border: 1px solid var(--color-line);
  border-radius: var(--radius-md);
  background: var(--color-surface);
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--space-4);
}
.hint,
.error {
  margin: 0 0 var(--space-3);
}
.hint {
  color: var(--color-ink-3);
}
.error {
  color: var(--risk-over);
}
.lines,
.receipt ul {
  margin: 0;
  padding: 0;
  list-style: none;
}
.lines li {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) 0;
  border-top: 1px solid var(--color-line);
}
.line-description,
.date-field {
  display: grid;
  gap: var(--space-1);
}
.line-description small,
.date-field {
  color: var(--color-ink-3);
  font-size: var(--text-sm);
}
.date-field input {
  border: 1px solid var(--color-line-strong);
  border-radius: var(--radius-sm);
  padding: 6px 8px;
  color: var(--color-ink-1);
  background: var(--color-surface);
  font: inherit;
}
.receipt {
  margin: 0 0 var(--space-4);
  padding: var(--space-3);
  color: var(--color-ink-1);
  background: var(--color-brand-soft);
  border: 1px solid var(--color-brand-line);
  border-radius: var(--radius-sm);
}
.receipt ul {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2) var(--space-4);
  margin-top: var(--space-2);
  overflow-wrap: anywhere;
}
</style>
