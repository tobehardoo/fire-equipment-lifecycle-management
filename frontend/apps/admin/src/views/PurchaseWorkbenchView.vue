<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { fetchModelOptions, type Option } from "../api/equipment";
import { approveRequest, convertRequest, fetchOrders, fetchRequests, fetchSuppliers, rejectRequest,
  REQUEST_STATUS_LABELS, ORDER_STATUS_LABELS, type PurchaseOrder, type PurchaseRequestView,
  type SupplierOption } from "../api/purchase";
import PurchaseOrderReceipt from "../components/PurchaseOrderReceipt.vue";
import PurchaseRequestForm from "./PurchaseRequestView.vue";
import { useRole } from "../hooks/useRole";

const { can, canAt } = useRole();
const stages = [
  { key: "request", label: "申请", count: "全部申请", status: null, read: "request.view" },
  { key: "approval", label: "审批", count: "待审批", status: 10, read: "request.view" },
  { key: "order", label: "采购单", count: "待转单", status: 20, read: "request.view" },
  { key: "receipt", label: "入库", count: "待收货采购单", status: 30, read: "order.view" },
] as const;
type Stage = (typeof stages)[number];
type QueueRow = { id: number; requestId?: number | null; number: string; note: string; request?: PurchaseRequestView; order?: PurchaseOrder };
type Queue = { total: number; records: QueueRow[] };
const route = useRoute();
const stageKeys = new Set<Stage["key"]>(stages.map((stage) => stage.key));
function stageFromQuery(value: unknown): Stage["key"] | undefined {
  return typeof value === "string" && stageKeys.has(value as Stage["key"]) ? (value as Stage["key"]) : undefined;
}
const visible = computed(() => stages.filter((stage) => can(stage.read)));
const activeKey = ref<Stage["key"]>(stageFromQuery(route?.query?.stage) ?? "request");
watch(() => route?.query?.stage, (value) => {
  const next = stageFromQuery(value);
  if (next) activeKey.value = next;
});
const active = computed(() => visible.value.find((stage) => stage.key === activeKey.value) ?? visible.value[0]);
const counts = ref<Partial<Record<Stage["key"], number>>>({});
const page = ref(1);
const pageSize = 10;
const queue = ref<Queue>({ total: 0, records: [] });
const pending = ref(false);
const queueError = ref("");
const selection = ref<QueueRow>();
const request = ref<PurchaseRequestView>();
const order = ref<PurchaseOrder>();
const detailError = ref("");
const detailLoading = ref(false);
const modelOptions = ref<Option[]>([]);
const receiptOpen = ref(false);
const receiptBusy = ref(false);
const action = ref<"approve" | "reject" | "convert">();
const actionBusy = ref(false);
const reason = ref("");
const supplierId = ref<number>();
const suppliers = ref<SupplierOption[]>([]);
const feedback = ref("");
let queueSeq = 0, countSeq = 0, detailSeq = 0;

async function readQueue(stage: Stage, current: number, size: number): Promise<Queue> {
  if (!can(stage.read)) return { total: 0, records: [] };
  if (stage.key === "receipt") {
    const data = await fetchOrders({ current, size, status: stage.status });
    return { total: data.total, records: data.records.map((row) => ({ id: row.id, requestId: row.requestId,
      number: row.orderNumber, note: ORDER_STATUS_LABELS[row.status ?? 0] ?? "未知状态", order: row })) };
  }
  const data = await fetchRequests({ current, size, status: stage.status });
  return { total: data.total, records: data.records.map((row) => ({ id: row.id, requestId: row.id,
    number: row.requestNo, note: REQUEST_STATUS_LABELS[row.status] ?? "未知状态", request: row })) };
}

function describe(cause: unknown) { return cause instanceof Error ? cause.message : "请求失败，请重试"; }

async function loadCounts() {
  const seq = ++countSeq;
  const rows = await Promise.all(visible.value.map(async (stage) => {
    try { return [stage.key, (await readQueue(stage, 1, 1)).total] as const; }
    catch { return [stage.key, undefined] as const; }
  }));
  if (seq === countSeq) counts.value = Object.fromEntries(rows);
}

async function loadQueue() {
  const seq = ++queueSeq;
  const stage = active.value;
  queue.value = { total: 0, records: [] };
  queueError.value = "";
  pending.value = !!stage;
  if (!stage) return;
  try {
    const data = await readQueue(stage, page.value, pageSize);
    if (seq !== queueSeq) return;
    if (page.value > 1 && !data.records.length && data.total) { page.value--; return; }
    queue.value = data;
  } catch (cause) { if (seq === queueSeq) queueError.value = describe(cause); }
  finally { if (seq === queueSeq) pending.value = false; }
}

function switchStage(key: Stage["key"]) {
  activeKey.value = key;
  page.value = 1;
}

async function created(row: PurchaseRequestView) {
  switchStage("request");
  const selected = { id: row.id, requestId: row.id, number: row.requestNo, note: "待审批" };
  await Promise.all([openRow(selected), loadCounts(), loadQueue()]);
}

function may(actionName: "approve" | "reject" | "convert") {
  const row = request.value;
  if (!row || !can("request.view")) return false;
  if (actionName === "convert") return row.status === 20 && canAt("request.convert", row.targetLocationId ?? null);
  return row.status === 10 && canAt("request.approve", row.targetLocationId ?? null);
}

async function openRow(row: QueueRow, refresh = false) {
  const seq = ++detailSeq;
  selection.value = row;
  request.value = !refresh && can("request.view") ? row.request : undefined;
  order.value = !refresh && can("order.view") ? row.order : undefined;
  if (!refresh) receiptOpen.value = false;
  action.value = undefined;
  detailError.value = "";
  detailLoading.value = true;
  const id = row.requestId;
  const results = await Promise.allSettled([
    id != null && can("request.view") && !request.value
      ? fetchRequests({ current: 1, size: 1, requestId: id }).then((data) => data.records[0]) : request.value,
    id != null && can("order.view") && !order.value
      ? fetchOrders({ current: 1, size: 1, status: null, requestId: id }).then((data) => data.records[0])
      : order.value ?? (can("order.view") ? row.order : undefined),
  ]);
  if (seq !== detailSeq) return;
  const [requestResult, orderResult] = results;
  if (requestResult.status === "fulfilled") request.value = requestResult.value;
  if (orderResult.status === "fulfilled") order.value = orderResult.value;
  detailError.value = results.filter((result) => result.status === "rejected")
    .map((result) => describe(result.reason)).join("；");
  detailLoading.value = false;
}

async function beginAction(next: "approve" | "reject" | "convert") {
  if (!may(next)) return;
  action.value = next;
  reason.value = "";
  supplierId.value = undefined;
  feedback.value = "";
  if (next === "convert" && !suppliers.value.length) {
    try { suppliers.value = await fetchSuppliers(); }
    catch (cause) { feedback.value = describe(cause); }
  }
}

async function submitAction() {
  const row = request.value, selected = selection.value, next = action.value;
  if (!row || !selected || !next || actionBusy.value || !may(next)) return;
  if (next === "reject" && !reason.value.trim()) return;
  if (next === "convert" && supplierId.value == null) return;
  actionBusy.value = true;
  feedback.value = "";
  try {
    if (next === "approve") await approveRequest(row.id);
    else if (next === "reject") await rejectRequest(row.id, reason.value.trim());
    else await convertRequest(row.id, supplierId.value!);
    feedback.value = "操作成功，已刷新各阶段。";
    await Promise.all([openRow(selected, true), loadCounts(), loadQueue()]);
  } catch (cause) { feedback.value = describe(cause); }
  finally { actionBusy.value = false; }
}

async function showReceipt() {
  if (!order.value || !can("order.view")) return;
  receiptOpen.value = true;
  if (!modelOptions.value.length) {
    try { modelOptions.value = await fetchModelOptions(); }
    catch { /* Receipt supports model ID fallback. */ }
  }
}

async function received(status: number) {
  if (order.value) order.value = { ...order.value, status };
  await Promise.all([loadCounts(), loadQueue()]);
}

watch(() => visible.value.map((stage) => stage.key).join(","), () => {
  ++detailSeq;
  selection.value = undefined;
  request.value = undefined;
  order.value = undefined;
  action.value = undefined;
  receiptOpen.value = false;
  detailLoading.value = false;
  void loadCounts();
}, { immediate: true });
watch([active, page], () => void loadQueue(), { immediate: true });
</script>

<template>
  <div class="operations-stack">
    <section class="operations-card" aria-label="采购流程">
      <h2>采购流程</h2>
      <p>选择一个阶段查看授权范围内的队列，再选择一条记录查看完整进度。</p>
      <nav class="operations-form" aria-label="采购阶段">
        <button v-for="(stage, index) in stages" :key="stage.key" type="button" class="operations-button"
          :class="{ 'operations-primary': active?.key === stage.key }"
          :aria-pressed="active?.key === stage.key" :disabled="!can(stage.read) || actionBusy || receiptBusy"
          @click="switchStage(stage.key)">
          {{ index + 1 }}. {{ stage.label }} · {{ !can(stage.read) ? "无权限" : stage.count + " " + (counts[stage.key] ?? "—") }}
        </button>
      </nav>
      <div class="operations-form">
        <PurchaseRequestForm v-if="can('request.view') && can('request.create')" create-only @created="created" />
        <button type="button" class="operations-button" :disabled="pending" @click="loadCounts(); loadQueue()">刷新阶段</button>
      </div>
    </section>

    <section class="operations-card" aria-label="阶段队列" :aria-busy="pending">
      <h2>{{ active?.label ?? "无访问权限" }}队列</h2>
      <p v-if="queueError" class="operations-error" role="alert">{{ queueError }}</p>
      <p v-else-if="pending" role="status">正在加载队列…</p>
      <p v-else-if="!queue.records.length">当前没有符合条件的记录。</p>
      <ul v-else>
        <li v-for="row in queue.records" :key="active?.key + ':' + row.id">
          <button type="button" class="operations-button" :disabled="actionBusy || receiptBusy"
            :aria-pressed="selection === row" @click="openRow(row)">{{ row.number }} · {{ row.note }}</button>
        </li>
      </ul>
      <div v-if="queue.total > pageSize" class="operations-form">
        <button class="operations-button" type="button" :disabled="page === 1 || pending" @click="page--">上一页</button>
        <span>第 {{ page }} 页 · 共 {{ queue.total }} 条</span>
        <button class="operations-button" type="button" :disabled="page * pageSize >= queue.total || pending" @click="page++">下一页</button>
      </div>
    </section>

    <section class="operations-card operations-stack" aria-label="关联业务">
      <h2>{{ selection ? selection.number + " · 全流程" : "关联业务" }}</h2>
      <p v-if="!selection">从队列选择一笔业务，查看申请、审批、采购单和入库。</p>
      <template v-else>
        <p v-if="detailLoading" role="status">正在核对关联记录…</p>
        <p v-if="detailError" class="operations-error" role="alert">{{ detailError }}</p>
        <div class="workbench-steps">
          <article><h3>申请</h3><p>{{ !can('request.view') ? "无权限" : request ? request.requestNo + " · " + (request.modelName ?? "") + " × " + request.quantity : detailLoading || detailError ? "—" : "没有可见记录" }}</p>
            <p v-if="request?.locationName">{{ request.locationName }}</p></article>
          <article><h3>审批</h3><p>{{ !can('request.view') ? "无权限" : request?.status === 40 ? "已批准" : request ? REQUEST_STATUS_LABELS[request.status] : "—" }}</p>
            <p v-if="request?.approvedAt">{{ request.approvedAt.replace("T", " ") }}</p><p v-if="request?.rejectReason">{{ request.rejectReason }}</p>
            <button v-if="may('approve')" class="operations-button" :disabled="actionBusy" @click="beginAction('approve')">批准</button>
            <button v-if="may('reject')" class="operations-button" :disabled="actionBusy" @click="beginAction('reject')">驳回</button></article>
          <article><h3>采购单</h3><p>{{ !can('order.view') ? "无权限" : order ? order.orderNumber : detailLoading || detailError ? "—" : request?.status === 40 ? "没有可见记录" : "尚未生成" }}</p>
            <button v-if="may('convert')" class="operations-button" :disabled="actionBusy" @click="beginAction('convert')">转采购单</button></article>
          <article><h3>入库</h3><p>{{ !can('order.view') ? "无权限" : order ? ORDER_STATUS_LABELS[order.status ?? 0] ?? "未知状态" : detailLoading || detailError ? "—" : "尚未开始" }}</p>
            <button v-if="order && can('order.view')" class="operations-button" @click="showReceipt">查看明细、剩余量与入库批次</button></article>
        </div>
        <form v-if="action" class="operations-form" @submit.prevent="submitAction">
          <label v-if="action === 'reject'">驳回原因<input v-model="reason" maxlength="500" required /></label>
          <label v-if="action === 'convert'">供应商<select v-model="supplierId" required>
            <option :value="undefined" disabled>请选择供应商</option>
            <option v-for="supplier in suppliers" :key="supplier.id" :value="supplier.id">{{ supplier.name }}</option>
          </select></label>
          <button class="operations-button operations-primary" :disabled="actionBusy || !may(action)">
            {{ action === "approve" ? "确认批准" : action === "reject" ? "确认驳回" : "确认转单" }}
          </button>
          <button class="operations-button" type="button" :disabled="actionBusy" @click="action = undefined">取消</button>
        </form>
        <p v-if="feedback" role="status">{{ feedback }}</p>
        <PurchaseOrderReceipt v-if="receiptOpen && order && can('order.view')" :key="order.id"
          :order="order" :models="modelOptions" :can-receive="canAt('order.receive', order.targetLocationId ?? null)"
          @busy="receiptBusy = $event" @close="receiptOpen = false" @received="received($event.status)" />
      </template>
    </section>
  </div>
</template>

<style scoped>
.workbench-steps { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 220px), 1fr)); gap: 16px; }
ul { padding-inline-start: 0; list-style: none; display: grid; gap: 8px; }
</style>
