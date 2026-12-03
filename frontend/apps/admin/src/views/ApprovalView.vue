<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { message } from "ant-design-vue";
import type { PurchaseRequestView, SupplierOption } from "../api/purchase";
import {
  approveRequest,
  convertRequest,
  fetchRequests,
  fetchSuppliers,
  rejectRequest,
  REQUEST_REASON_LABELS,
  REQUEST_STATUS_LABELS,
} from "../api/purchase";
import { sourceLabel } from "@shared/src/role";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";
import TablePager from "../components/TablePager.vue";

const { can } = useRole();
const [messageApi, messageHolder] = message.useMessage();

// 默认视图按角色分流：审批人看"待审批"，采购员看"已批准（可转单）"。
// 两者共用这个页面，但第一眼看到的应该是"我能做的那件事"。
const INITIAL_QUERY = {
  status: (can("request.approve") ? 10 : can("request.convert") ? 20 : null) as number | null,
};

const { rows, total, page, size, query, loading, error, load, search, reset, goPage, changeSize } =
  useTable<PurchaseRequestView, typeof INITIAL_QUERY>(
    (params) => fetchRequests({ ...params, modelId: null }),
    INITIAL_QUERY,
    10,
  );

const statusOptions = Object.entries(REQUEST_STATUS_LABELS).map(([code, label]) => ({
  value: Number(code),
  label,
}));
const columns = [
  { title: "申请单号", dataIndex: "requestNo", key: "requestNo", width: 164 },
  { title: "器材型号", dataIndex: "modelName", key: "modelName", width: 180, ellipsis: true },
  { title: "数量", dataIndex: "quantity", key: "quantity", width: 72, align: "right" as const },
  { title: "申请原因", dataIndex: "reason", key: "reason", width: 100 },
  { title: "申请人", dataIndex: "applicantName", key: "applicantName", width: 104 },
  { title: "状态", dataIndex: "status", key: "status", width: 92 },
  { title: "申请时间", dataIndex: "createTime", key: "createTime", width: 136 },
  { title: "操作", key: "action", width: 176, align: "right" as const },
];

const suppliers = ref<SupplierOption[]>([]);

onMounted(async () => {
  await load();
  suppliers.value = await fetchSuppliers();
});

const drawer = reactive({ open: false, row: null as PurchaseRequestView | null });
const decision = reactive({ open: false, loading: false, mode: "approve" as "approve" | "reject", reason: "" });
const convertDialog = reactive({
  open: false,
  loading: false,
  row: null as PurchaseRequestView | null,
  supplierId: null as number | null,
});

const canReject = computed(() => decision.reason.trim().length > 0);
const canConvert = computed(() => convertDialog.supplierId != null && !convertDialog.loading);

function openDrawer(row: PurchaseRequestView) {
  drawer.row = row;
  drawer.open = true;
}

function customRow(record: PurchaseRequestView) {
  return { onClick: () => openDrawer(record) };
}

function openDecision(row: PurchaseRequestView, mode: "approve" | "reject") {
  decision.mode = mode;
  decision.reason = "";
  decision.open = true;
  drawer.row = row;
}

// 提交函数入口再校验一次权限：按钮隐藏只是体验，函数本身也要有防线。
async function submitDecision() {
  if (!drawer.row || !can("request.approve", drawer.row.targetLocationId ?? null)) return;
  if (decision.mode === "reject" && !canReject.value) {
    messageApi.warning("驳回必须填写理由");
    return;
  }
  decision.loading = true;
  try {
    if (decision.mode === "approve") {
      await approveRequest(drawer.row.id);
      messageApi.success("已批准");
    } else {
      await rejectRequest(drawer.row.id, decision.reason.trim());
      messageApi.success("已驳回");
    }
    decision.open = false;
    drawer.open = false;
    await load();
  } catch (cause) {
    messageApi.error(cause instanceof Error ? cause.message : "操作失败");
  } finally {
    decision.loading = false;
  }
}

function openConvert(row: PurchaseRequestView) {
  if (!can("request.convert", row.targetLocationId ?? null)) return;
  convertDialog.row = row;
  convertDialog.supplierId = null;
  convertDialog.open = true;
}

async function submitConvert() {
  if (!convertDialog.row || !can("request.convert", convertDialog.row.targetLocationId ?? null) || convertDialog.supplierId == null) return;
  convertDialog.loading = true;
  try {
    const order = await convertRequest(convertDialog.row.id, convertDialog.supplierId);
    convertDialog.open = false;
    messageApi.success(`已转采购单 ${order.orderNumber}`);
    await load();
  } catch (cause) {
    messageApi.error(cause instanceof Error ? cause.message : "转单失败");
  } finally {
    convertDialog.loading = false;
  }
}

function timeText(value?: string | null) {
  return value ? value.replace("T", " ").slice(0, 16) : "—";
}
</script>

<template>
  <section>
    <div class="toolbar">
      <a-select v-model:value="query.status" placeholder="申请状态" allow-clear style="width: 150px"
        @clear="query.status = null">
        <a-select-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value">{{ s.label }}</a-select-option>
      </a-select>
      <a-button type="primary" ghost @click="search()">查询</a-button>
      <a-button type="link" @click="reset()">重置</a-button>
      <span class="hint">共 {{ total }} 条</span>
    </div>

    <p v-if="error" class="error">{{ error }}</p>

    <div class="table-wrap">
      <a-table class="approval-table" :columns="columns" :data-source="rows" :loading="loading" :pagination="false"
        :scroll="{ x: 'max-content' }" :custom-row="customRow" row-key="id">
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'requestNo'"><span class="num">{{ record.requestNo }}</span></template>
          <template v-else-if="column.key === 'quantity'"><span class="num">{{ record.quantity }}</span></template>
          <template v-else-if="column.key === 'reason'">{{ REQUEST_REASON_LABELS[record.reason] ?? record.reason }}</template>
          <template v-else-if="column.key === 'applicantName'">{{ record.applicantName ?? "—" }}</template>
          <template v-else-if="column.key === 'status'">
            <span class="status" :data-status="record.status">
              {{ REQUEST_STATUS_LABELS[record.status] ?? record.status }}
            </span>
          </template>
          <template v-else-if="column.key === 'createTime'"><span class="num">{{ timeText(record.createTime) }}</span></template>
          <template v-else-if="column.key === 'action'">
            <template v-if="record.status === 10 && can('request.approve', record.targetLocationId ?? null)">
              <a-button type="link" size="small" @click.stop="openDecision(record, 'approve')">通过</a-button>
              <a-button type="link" size="small" danger @click.stop="openDecision(record, 'reject')">驳回</a-button>
            </template>
            <a-button
              v-else-if="record.status === 20 && can('request.convert', record.targetLocationId ?? null)"
              type="link"
              size="small"
              @click.stop="openConvert(record)"
            >
              转采购单
            </a-button>
            <span v-else class="no-action">—</span>
          </template>
        </template>
      </a-table>
    </div>

    <TablePager :total="total" :current="page" :page-size="size" @page="goPage" @size="changeSize" />

    <!-- 决策前先看全：不可逆动作不在表格行里点（ADR 0005 的取向） -->
    <a-drawer
      :open="drawer.open"
      :width="440"
      :closable="false"
      :header-style="{ display: 'none' }"
      :body-style="{ padding: '24px' }"
      @close="drawer.open = false"
    >
      <template v-if="drawer.row">
        <header class="drawer-head">
          <div>
            <h2 class="no num">{{ drawer.row.requestNo }}</h2>
            <p class="model">{{ drawer.row.modelName ?? "—" }}</p>
          </div>
          <span class="status" :data-status="drawer.row.status">
            {{ REQUEST_STATUS_LABELS[drawer.row.status] ?? drawer.row.status }}
          </span>
        </header>

        <dl class="facts">
          <div><dt>数量</dt><dd class="num">{{ drawer.row.quantity }} 台</dd></div>
          <div><dt>申请原因</dt><dd>{{ REQUEST_REASON_LABELS[drawer.row.reason] ?? drawer.row.reason }}</dd></div>
          <div><dt>目标点位</dt><dd>{{ drawer.row.locationName ?? "—" }}</dd></div>
          <div><dt>申请人</dt><dd>{{ drawer.row.applicantName ?? "—" }}</dd></div>
          <div><dt>申请时间</dt><dd class="num">{{ timeText(drawer.row.createTime) }}</dd></div>
          <div><dt>来源</dt><dd>{{ sourceLabel(drawer.row.source) }}</dd></div>
        </dl>

        <p v-if="drawer.row.remark" class="remark">备注：{{ drawer.row.remark }}</p>
        <p v-if="drawer.row.rejectReason" class="reject">驳回理由：{{ drawer.row.rejectReason }}</p>

        <div class="drawer-actions">
          <template v-if="drawer.row.status === 10 && can('request.approve', drawer.row.targetLocationId ?? null)">
            <a-button type="primary" @click="openDecision(drawer.row, 'approve')">通过</a-button>
            <a-button danger @click="openDecision(drawer.row, 'reject')">驳回</a-button>
          </template>
          <a-button
            v-else-if="drawer.row.status === 20 && can('request.convert', drawer.row.targetLocationId ?? null)"
            type="primary"
            @click="openConvert(drawer.row)"
          >
            转采购单
          </a-button>
          <span v-else class="no-action">当前状态无可执行动作</span>
        </div>
      </template>
    </a-drawer>

    <a-modal
      v-model:open="decision.open"
      :title="decision.mode === 'approve' ? '批准采购申请' : '驳回采购申请'"
      :width="420"
      :mask-closable="false"
    >
      <p class="dialog-target">
        {{ drawer.row?.requestNo }} · {{ drawer.row?.modelName }} × {{ drawer.row?.quantity }}
      </p>
      <a-form v-if="decision.mode === 'reject'" layout="vertical">
        <a-form-item label="驳回理由（必填，≤500 字）">
          <a-textarea
            v-model:value="decision.reason"
            :rows="3"
            :maxlength="500"
            show-count
            placeholder="说明不批准的原因"
          />
        </a-form-item>
      </a-form>
      <p v-else class="confirm-text">批准后申请进入"已批准"，可由采购员转为采购单。</p>

      <template #footer>
        <a-button @click="decision.open = false">取消</a-button>
        <a-button
          type="primary"
          :loading="decision.loading"
          :disabled="decision.mode === 'reject' && !canReject"
          @click="submitDecision"
        >
          确认
        </a-button>
      </template>
    </a-modal>

    <a-modal v-model:open="convertDialog.open" title="转采购单" :width="420" :mask-closable="false">
      <p class="dialog-target">
        {{ convertDialog.row?.requestNo }} · {{ convertDialog.row?.modelName }} × {{ convertDialog.row?.quantity }}
      </p>
      <a-form layout="vertical">
        <a-form-item label="供应商">
          <a-select v-model:value="convertDialog.supplierId" placeholder="选择供应商" show-search option-filter-prop="label" style="width: 100%">
            <a-select-option v-for="s in suppliers" :key="s.id" :label="s.name" :value="s.id">{{ s.name }}</a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
      <template #footer>
        <a-button @click="convertDialog.open = false">取消</a-button>
        <a-button type="primary" :loading="convertDialog.loading" :disabled="!canConvert" @click="submitConvert">
          确认转单
        </a-button>
      </template>
    </a-modal>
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
.approval-table :deep(.ant-table-tbody > tr) {
  cursor: pointer;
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
.drawer-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
  margin-bottom: var(--space-5);
}
.no {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  color: var(--color-ink-1);
}
.model {
  margin: 4px 0 0;
  font-size: var(--text-sm);
  color: var(--color-ink-3);
}
.facts {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--space-3) var(--space-4);
  margin: 0 0 var(--space-5);
  padding: var(--space-4) 0;
  border-top: 1px solid var(--color-line);
  border-bottom: 1px solid var(--color-line);
}
.facts dt {
  font-size: var(--text-xs);
  color: var(--color-ink-4);
}
.facts dd {
  margin: 3px 0 0;
  font-size: var(--text-base);
  color: var(--color-ink-2);
}
.remark,
.reject {
  margin: 0 0 var(--space-3);
  font-size: var(--text-sm);
  color: var(--color-ink-3);
  line-height: var(--leading-base);
}
.reject {
  color: var(--risk-over);
}
.drawer-actions {
  display: flex;
  gap: var(--space-2);
  margin-top: var(--space-5);
}
.no-action {
  font-size: var(--text-sm);
  color: var(--color-ink-4);
}
.dialog-target {
  margin: 0 0 var(--space-4);
  font-size: var(--text-sm);
  color: var(--color-ink-3);
}
.confirm-text {
  margin: 0;
  font-size: var(--text-sm);
  color: var(--color-ink-3);
}
</style>
