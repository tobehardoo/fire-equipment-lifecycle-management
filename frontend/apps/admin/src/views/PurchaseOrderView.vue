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
import TablePager from "../components/TablePager.vue";

const { canAt } = useRole();
const { rows, total, page, size, query, loading, error, load, search, goPage, changeSize } =
  useTable<PurchaseOrder, { status: number | null }>(fetchOrders, { status: 30 }, 10);

const models = ref<Option[]>([]);
const suppliers = ref<SupplierOption[]>([]);
const open = ref(false);
const selected = ref<PurchaseOrder | null>(null);
const submitting = ref(false);

const columns = [
  { title: "采购单号", dataIndex: "orderNumber", key: "orderNumber", width: 180 },
  { title: "供应商", dataIndex: "supplierId", key: "supplierId", width: 140, ellipsis: true },
  { title: "状态", dataIndex: "status", key: "status", width: 108 },
  { title: "总金额（元）", dataIndex: "totalAmount", key: "totalAmount", width: 130, align: "right" as const },
  { title: "预计交付日", dataIndex: "expectedDeliveryDate", key: "expectedDeliveryDate", width: 130 },
  { title: "操作", key: "action", width: 106, align: "right" as const },
];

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

function onReceipt(receipt: OrderReceipt) {
  if (selected.value) selected.value = { ...selected.value, status: receipt.status };
  void load();
}
</script>

<template>
  <section>
    <div class="toolbar">
      <a-select v-model:value="query.status" aria-label="采购单状态" placeholder="全部状态" allow-clear
        style="width: 150px" @clear="query.status = null">
        <a-select-option v-for="(label, status) in ORDER_STATUS_LABELS" :key="status" :label="label" :value="Number(status)">{{ label }}</a-select-option>
      </a-select>
      <a-button type="primary" ghost @click="search()">查询</a-button>
      <span class="count">共 {{ total }} 单</span>
    </div>

    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <div class="table-wrap">
      <a-table :columns="columns" :data-source="rows" :loading="loading" :pagination="false"
        :scroll="{ x: 'max-content' }" :locale="{ emptyText: '暂无采购单' }" row-key="id">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'orderNumber'"><span class="num">{{ record.orderNumber }}</span></template>
          <template v-else-if="column.key === 'supplierId'">{{ supplierName(record.supplierId) }}</template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="record.status === 40 ? 'success' : 'default'">{{ statusText(record.status) }}</a-tag>
          </template>
          <template v-else-if="column.key === 'totalAmount'"><span class="num">{{ amountText(record.totalAmount) }}</span></template>
          <template v-else-if="column.key === 'expectedDeliveryDate'"><span class="num">{{ record.expectedDeliveryDate ?? "—" }}</span></template>
          <template v-else-if="column.key === 'action'">
            <a-button type="link" size="small" @click="showDetails(record)">查看明细</a-button>
          </template>
        </template>
      </a-table>
    </div>

    <TablePager :total="total" :current="page" :page-size="size" @page="goPage" @size="changeSize" />

    <a-modal
      :open="open"
      :title="selected?.orderNumber ? `采购单 ${selected.orderNumber}` : '采购单明细'"
      width="min(680px, 92vw)"
      :mask-closable="false"
      :closable="false"
      :footer="null"
      @cancel="closeDetails"
    >
      <div v-if="selected" class="order-head">
        <span>{{ supplierName(selected.supplierId) }}</span>
        <a-tag :color="selected.status === 40 ? 'success' : 'default'">{{ statusText(selected.status) }}</a-tag>
      </div>

      <PurchaseOrderReceipt
        v-if="open && selected"
        :key="selected.id"
        :order="selected"
        :models="models"
        :can-receive="canAt('order.receive', selected.targetLocationId ?? null)"
        @close="closeDetails"
        @busy="submitting = $event"
        @received="onReceipt"
      />
    </a-modal>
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
.error {
  margin: 0 0 var(--space-3);
  color: var(--risk-over);
}
</style>
