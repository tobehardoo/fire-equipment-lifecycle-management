<script setup lang="ts">
import { onMounted, ref } from "vue";
import { fetchModelOptions, type Option } from "../api/equipment";
import {
  fetchOrders,
  fetchSuppliers,
  ORDER_STATUS_LABELS,
  type OrderReceipt,
  type PurchaseOrder,
  type SupplierOption,
} from "../api/purchase";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";
import PurchaseOrderReceipt from "../components/PurchaseOrderReceipt.vue";

const { can } = useRole();
const { rows, total, page, size, query, loading, error, load, search, goPage, changeSize } =
  useTable<PurchaseOrder, { status: number | null }>(fetchOrders, { status: 30 }, 10);

const models = ref<Option[]>([]);
const suppliers = ref<SupplierOption[]>([]);
const open = ref(false);
const selected = ref<PurchaseOrder | null>(null);
const submitting = ref(false);

onMounted(async () => {
  const [, modelResult, supplierResult] = await Promise.allSettled([load(), fetchModelOptions(), fetchSuppliers()]);
  if (modelResult.status === "fulfilled") models.value = modelResult.value;
  if (supplierResult.status === "fulfilled") suppliers.value = supplierResult.value;
});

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

function showDetails(order: PurchaseOrder) {
  selected.value = order;
  open.value = true;
}

function closeDetails() {
  if (!submitting.value) open.value = false;
}

function beforeDialogClose(done: () => void) {
  if (!submitting.value) done();
}

function onReceipt(receipt: OrderReceipt) {
  if (selected.value) selected.value = { ...selected.value, status: receipt.status };
  void load();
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
      :show-close="false"
      :before-close="beforeDialogClose"
    >
      <div v-if="selected" class="order-head">
        <span>{{ supplierName(selected.supplierId) }}</span>
        <el-tag :type="selected.status === 40 ? 'success' : 'info'" effect="plain">{{ statusText(selected.status) }}</el-tag>
      </div>

      <PurchaseOrderReceipt
        v-if="open && selected"
        :key="selected.id"
        :order="selected"
        :models="models"
        :can-receive="can('order.receive')"
        @close="closeDetails"
        @busy="submitting = $event"
        @received="onReceipt"
      />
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
.error {
  margin: 0 0 var(--space-3);
  color: var(--risk-over);
}
</style>
