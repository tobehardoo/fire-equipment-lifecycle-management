<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import type { Option } from "../api/equipment";
import {
  fetchOrderLines, fetchOrderReceipts, receiveOrder,
  type OrderLine, type OrderReceipt, type OrderReceiptRecord, type PurchaseOrder, type ReceiptBatch,
} from "../api/purchase";

const props = defineProps<{ order: PurchaseOrder; models: Option[]; canReceive: boolean }>();
const emit = defineEmits<{
  close: [];
  busy: [value: boolean];
  received: [receipt: OrderReceipt];
}>();

interface BatchDraft {
  id: number;
  lineId: number;
  producedAt: string;
  accepted: number | "";
  rejected: number | "";
  reason: string;
}

const lines = ref<OrderLine[]>([]);
const drafts = ref<BatchDraft[]>([]);
const loadingLines = ref(false);
const submitting = ref(false);
const detailError = ref("");
const receipt = ref<OrderReceipt | null>(null);
const awaitingReceipt = computed(() => props.order.status === 30 && props.canReceive);
const historyOpen = ref(false);
const historyRows = ref<OrderReceiptRecord[]>([]);
const historyLoading = ref(false);
const historyError = ref("");
const historyPage = ref(1);
const historyPages = ref(1);
const today = new Date();
const maxDate = [today.getFullYear(), today.getMonth() + 1, today.getDate()]
  .map((part) => String(part).padStart(2, "0")).join("-");
let nextDraftId = 0;
const submissionKeys = new Map<string, string>();

function remaining(line: OrderLine) {
  return line.quantity - (line.inboundQuantity ?? 0);
}

function batchesFor(lineId: number) {
  return drafts.value.filter((draft) => draft.lineId === lineId);
}

function modelName(id: number) {
  return props.models.find((model) => model.id === id)?.name ?? `型号 #${id}`;
}

function lineName(lineId: number) {
  const line = lines.value.find(({ id }) => lineId === id);
  return line ? modelName(line.modelId) : `明细 #${lineId}`;
}

function addBatch(lineId: number, initialQuantity = 0) {
  drafts.value.push({ id: ++nextDraftId, lineId, producedAt: "", accepted: initialQuantity, rejected: 0, reason: "" });
}

function removeBatch(id: number) {
  drafts.value = drafts.value.filter((draft) => draft.id !== id);
}

const batches = computed<ReceiptBatch[]>(() => drafts.value.map((draft) => ({
  lineId: draft.lineId,
  producedAt: draft.producedAt || undefined,
  acceptedQuantity: Number(draft.accepted),
  rejectedQuantity: Number(draft.rejected),
  rejectionReason: Number(draft.rejected) > 0 ? draft.reason.trim() || undefined : undefined,
})));

const enteredBatches = computed(() => batches.value.filter(({ acceptedQuantity, rejectedQuantity }) =>
  acceptedQuantity !== 0 || rejectedQuantity !== 0));
const hasAccepted = computed(() => enteredBatches.value.some(({ acceptedQuantity }) => acceptedQuantity > 0));

function remainingAfterArrival(line: OrderLine) {
  return enteredBatches.value.filter(({ lineId }) => lineId === line.id)
    .reduce((left, batch) => left - batch.acceptedQuantity - batch.rejectedQuantity, remaining(line));
}

const formError = computed(() => {
  if (enteredBatches.value.some(({ acceptedQuantity, rejectedQuantity }) =>
    !Number.isSafeInteger(acceptedQuantity) || !Number.isSafeInteger(rejectedQuantity)
    || acceptedQuantity < 0 || rejectedQuantity < 0)) return "台数须为非负整数。";
  if (lines.value.some((line) => remainingAfterArrival(line) < 0)) return "本次到货台数超过采购明细的待收台数。";
  if (enteredBatches.value.some(({ producedAt, acceptedQuantity }) =>
    (acceptedQuantity > 0 && !producedAt) || (producedAt && producedAt > maxDate))) return "请核对入库批次的实际生产日期。";
  if (enteredBatches.value.some(({ rejectedQuantity, rejectionReason }) =>
    rejectedQuantity > 0 && !rejectionReason)) return "请填写退回原因。";
  return "";
});
const canSubmit = computed(() => awaitingReceipt.value && !loadingLines.value && !submitting.value
  && !formError.value && enteredBatches.value.length > 0);

async function loadLines() {
  loadingLines.value = true;
  detailError.value = "";
  try {
    lines.value = await fetchOrderLines(props.order.id);
    drafts.value = [];
    const pending = lines.value.filter((line) => remaining(line) > 0);
    for (const line of pending) addBatch(line.id, pending.length === 1 ? remaining(line) : 0);
  } catch (cause) {
    lines.value = [];
    drafts.value = [];
    detailError.value = cause instanceof Error ? cause.message : "采购单明细加载失败";
  } finally {
    loadingLines.value = false;
  }
}

async function loadHistory(page = 1) {
  historyLoading.value = true;
  historyError.value = "";
  try {
    const result = await fetchOrderReceipts(props.order.id, page);
    historyRows.value = result.records;
    historyPage.value = page;
    historyPages.value = Math.max(1, Math.ceil(result.total / 10));
  } catch (cause) {
    historyError.value = cause instanceof Error ? cause.message : "收货记录加载失败";
  } finally {
    historyLoading.value = false;
  }
}

async function toggleHistory() {
  historyOpen.value = !historyOpen.value;
  if (historyOpen.value) await loadHistory();
}

async function confirmReceipt() {
  if (!canSubmit.value) return;
  const submittedBatches = enteredBatches.value;
  const fingerprint = JSON.stringify(submittedBatches);
  let key = submissionKeys.get(fingerprint);
  if (!key) {
    key = Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, "0")).join("");
    submissionKeys.set(fingerprint, key);
  }

  submitting.value = true;
  emit("busy", true);
  detailError.value = "";
  try {
    receipt.value = await receiveOrder(props.order.id, key, submittedBatches);
    submissionKeys.delete(fingerprint);
    emit("received", receipt.value);
    await Promise.all([loadLines(), historyOpen.value ? loadHistory() : undefined]);
  } catch (cause) {
    detailError.value = cause instanceof Error ? cause.message : "收货登记失败";
  } finally {
    submitting.value = false;
    emit("busy", false);
  }
}

onMounted(() => void loadLines());
</script>

<template>
  <form class="order-receipt" novalidate @submit.prevent="confirmReceipt">
    <div v-if="receipt" class="receipt-confirmation" role="status">
      <strong>本次入库 {{ receipt.generated }} 台<span v-if="receipt.rejected">，退回 {{ receipt.rejected }} 台</span></strong>
      <ul v-if="receipt.equipmentNumbers.length" class="numbers" aria-label="生成的器材编号">
        <li v-for="number in receipt.equipmentNumbers" :key="number" class="num">{{ number }}</li>
      </ul>
    </div>
    <p v-if="detailError" class="error" role="alert">{{ detailError }}</p>
    <p v-if="loadingLines" class="hint" role="status">正在加载采购明细…</p>
    <p v-else-if="!detailError && !lines.length" class="hint">暂无采购明细。</p>
    <article v-for="line in lines" :key="line.id" class="order-line">
      <div class="line-heading">
        <strong>{{ modelName(line.modelId) }}</strong>
        <span>已入库 {{ line.inboundQuantity ?? 0 }} / {{ line.quantity }} 台<span v-if="remaining(line) > 0"> · 待收 {{ remaining(line) }} 台</span></span>
      </div>
      <template v-if="awaitingReceipt && remaining(line) > 0">
        <fieldset v-for="(batch, index) in batchesFor(line.id)" :key="batch.id" :disabled="submitting">
          <legend>批次 {{ index + 1 }}</legend>
          <div class="fields">
            <label>
              实际生产日期
              <input v-model="batch.producedAt" type="date" :max="maxDate" :required="Number(batch.accepted) > 0"
                :aria-label="`批次 ${index + 1} 实际生产日期`" />
            </label>
            <label>
              入库台数
              <input v-model.number="batch.accepted" type="number" min="0" :max="remaining(line)" step="1"
                :aria-label="`批次 ${index + 1} 入库台数`" />
            </label>
            <label>
              退回台数
              <input v-model.number="batch.rejected" type="number" min="0" :max="remaining(line)" step="1"
                :aria-label="`批次 ${index + 1} 退回台数`" />
            </label>
            <button type="button" class="text-button" :aria-label="`移除批次 ${index + 1}`" @click="removeBatch(batch.id)">移除</button>
            <label v-if="Number(batch.rejected) > 0" class="reason">
              退回原因
              <input v-model="batch.reason" type="text" maxlength="500" required :aria-label="`批次 ${index + 1} 退回原因`" />
            </label>
          </div>
        </fieldset>
        <button type="button" class="text-button" :disabled="submitting" @click="addBatch(line.id)">添加生产批次</button>
      </template>
    </article>
    <p v-if="formError && awaitingReceipt" class="hint" role="status">{{ formError }}</p>
    <div class="history">
      <button type="button" class="text-button" :aria-expanded="historyOpen" :disabled="historyLoading" @click="toggleHistory">
        {{ historyOpen ? '收起收货记录' : '查看收货记录' }}
      </button>
      <template v-if="historyOpen">
        <p v-if="historyError" class="error" role="alert">{{ historyError }}</p>
        <p v-else-if="historyLoading" class="hint" role="status">正在加载收货记录…</p>
        <p v-else-if="!historyRows.length" class="hint">暂无收货记录。</p>
        <article v-for="entry in historyRows" :key="entry.id" class="history-entry">
          <strong>收货记录 #{{ entry.id }}</strong>
          <span>{{ entry.receivedAt.replace('T', ' ') }}<span v-if="entry.receivedBy"> · 经办人 #{{ entry.receivedBy }}</span></span>
          <ul>
            <li v-for="(batch, index) in entry.batches" :key="index">
              {{ lineName(batch.lineId) }}<span v-if="batch.producedAt"> · {{ batch.producedAt }} 生产</span>
              · 入库 {{ batch.acceptedQuantity }} 台<span v-if="batch.rejectedQuantity"> · 退回 {{ batch.rejectedQuantity }} 台（{{ batch.rejectionReason }}）</span>
              <div v-if="batch.equipmentNumbers.length" class="num numbers">{{ batch.equipmentNumbers.join(' · ') }}</div>
            </li>
          </ul>
        </article>
        <div v-if="historyPages > 1" class="history-pager">
          <button type="button" :disabled="historyLoading || historyPage <= 1" @click="loadHistory(historyPage - 1)">上一页</button>
          <span>第 {{ historyPage }} / {{ historyPages }} 页</span>
          <button type="button" :disabled="historyLoading || historyPage >= historyPages" @click="loadHistory(historyPage + 1)">下一页</button>
        </div>
      </template>
    </div>
    <div class="actions">
      <button type="button" :disabled="submitting" @click="emit('close')">关闭</button>
      <button v-if="awaitingReceipt" type="submit" class="primary" :disabled="!canSubmit">
        {{ submitting ? '正在登记…' : (enteredBatches.length && !hasAccepted ? '登记退回' : '确认入库') }}
      </button>
    </div>
  </form>
</template>

<style scoped>
.order-receipt { display: grid; gap: var(--space-3); }
.hint, .error { margin: 0; }
.hint, .line-heading span, .history-entry > span { color: var(--color-ink-3); font-size: var(--text-sm); }
.error { color: var(--risk-over); }
.order-line, .history, .actions { border-top: 1px solid var(--color-line); padding-top: var(--space-3); }
.line-heading, .history-pager, .actions { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
.line-heading { justify-content: space-between; }
fieldset { margin: var(--space-2) 0; padding: var(--space-2) var(--space-3) var(--space-3); min-width: 0; border: 1px solid var(--color-line); border-radius: var(--radius-md); }
legend { width: auto; margin: 0; padding: 0 var(--space-1); color: var(--color-ink-3); font-size: var(--text-sm); }
.fields { display: grid; grid-template-columns: minmax(132px, 2fr) repeat(2, minmax(68px, 1fr)) auto; gap: var(--space-2); align-items: end; }
.fields label { display: grid; gap: var(--space-1); min-width: 0; color: var(--color-ink-3); font-size: var(--text-sm); }
.fields .reason { grid-column: 1 / -1; }
input, button { min-height: 34px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); padding: 4px 8px; color: var(--color-ink-1); background: var(--color-surface); font: inherit; }
input { width: 100%; box-sizing: border-box; }
button { cursor: pointer; }
button:disabled { cursor: default; opacity: .55; }
button:focus-visible, input:focus-visible { outline: 2px solid var(--color-brand); outline-offset: 2px; }
.text-button { border-color: transparent; color: var(--color-brand); }
.primary { background: var(--color-brand); border-color: var(--color-brand); color: white; }
.actions { justify-content: flex-end; }
.receipt-confirmation, .history-entry { padding: var(--space-3); border: 1px solid var(--color-line); border-radius: var(--radius-md); }
.receipt-confirmation { background: var(--color-brand-soft); border-color: var(--color-brand-line); }
.history-entry { display: grid; gap: var(--space-1); margin-top: var(--space-2); }
.history-entry ul, .receipt-confirmation ul { margin: 0; padding: 0; list-style: none; }
.history-entry li + li { margin-top: var(--space-2); }
.numbers { overflow-wrap: anywhere; }
ul.numbers { display: flex; flex-wrap: wrap; gap: var(--space-1) var(--space-3); }
.history-pager { justify-content: flex-end; margin-top: var(--space-2); }
@media (max-width: 520px) {
  .fields { grid-template-columns: 1fr 1fr; }
  .fields label:first-child { grid-column: 1 / -1; }
}
</style>
