<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { ElMessage } from "element-plus";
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
import { useAuthStore } from "../stores/auth";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";

const auth = useAuthStore();
const { can } = useRole();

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

function openDecision(row: PurchaseRequestView, mode: "approve" | "reject") {
  decision.mode = mode;
  decision.reason = "";
  decision.open = true;
  drawer.row = row;
}

// 提交函数入口再校验一次权限：按钮隐藏只是体验，函数本身也要有防线。
async function submitDecision() {
  if (!drawer.row || !can("request.approve")) return;
  if (decision.mode === "reject" && !canReject.value) {
    ElMessage.warning("驳回必须填写理由");
    return;
  }
  decision.loading = true;
  try {
    const approverId = auth.user?.businessUserId ?? null;
    if (decision.mode === "approve") {
      await approveRequest(drawer.row.id, approverId);
      ElMessage.success("已批准");
    } else {
      await rejectRequest(drawer.row.id, approverId, decision.reason.trim());
      ElMessage.success("已驳回");
    }
    decision.open = false;
    drawer.open = false;
    await load();
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : "操作失败");
  } finally {
    decision.loading = false;
  }
}

function openConvert(row: PurchaseRequestView) {
  convertDialog.row = row;
  convertDialog.supplierId = null;
  convertDialog.open = true;
}

async function submitConvert() {
  if (!convertDialog.row || !can("request.convert") || convertDialog.supplierId == null) return;
  convertDialog.loading = true;
  try {
    const order = await convertRequest(
      convertDialog.row.id,
      convertDialog.supplierId,
      auth.user?.businessUserId ?? null,
    );
    convertDialog.open = false;
    ElMessage.success(`已转采购单 ${order.orderNumber}`);
    await load();
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : "转单失败");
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
      <el-select v-model="query.status" placeholder="申请状态" clearable style="width: 150px">
        <el-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value" />
      </el-select>
      <el-button type="primary" plain @click="search()">查询</el-button>
      <el-button text @click="reset()">重置</el-button>
      <span class="hint">共 {{ total }} 条</span>
    </div>

    <p v-if="error" class="error">{{ error }}</p>

    <div class="table-wrap">
      <el-table v-loading="loading" :data="rows" style="width: 100%" @row-click="openDrawer">
        <el-table-column label="申请单号" width="164">
          <template #default="{ row }"><span class="num">{{ row.requestNo }}</span></template>
        </el-table-column>
        <el-table-column prop="modelName" label="器材型号" min-width="180" show-overflow-tooltip />
        <el-table-column label="数量" width="72" align="right">
          <template #default="{ row }"><span class="num">{{ row.quantity }}</span></template>
        </el-table-column>
        <el-table-column label="申请原因" width="100">
          <template #default="{ row }">{{ REQUEST_REASON_LABELS[row.reason] ?? row.reason }}</template>
        </el-table-column>
        <el-table-column label="申请人" width="104">
          <template #default="{ row }">{{ row.applicantName ?? "—" }}</template>
        </el-table-column>
        <el-table-column label="状态" width="92">
          <template #default="{ row }">
            <span class="status" :data-status="row.status">
              {{ REQUEST_STATUS_LABELS[row.status] ?? row.status }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="申请时间" width="136">
          <template #default="{ row }"><span class="num">{{ timeText(row.createTime) }}</span></template>
        </el-table-column>
        <el-table-column label="操作" width="176" align="right">
          <template #default="{ row }">
            <template v-if="row.status === 10 && can('request.approve')">
              <el-button text type="primary" size="small" @click.stop="openDecision(row, 'approve')">
                通过
              </el-button>
              <el-button text type="danger" size="small" @click.stop="openDecision(row, 'reject')">
                驳回
              </el-button>
            </template>
            <el-button
              v-else-if="row.status === 20 && can('request.convert')"
              text
              type="primary"
              size="small"
              @click.stop="openConvert(row)"
            >
              转采购单
            </el-button>
            <span v-else class="no-action">—</span>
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

    <!-- 决策前先看全：不可逆动作不在表格行里点（ADR 0005 的取向） -->
    <el-drawer v-model="drawer.open" size="440px" :with-header="false">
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
          <template v-if="drawer.row.status === 10 && can('request.approve')">
            <el-button type="primary" @click="openDecision(drawer.row, 'approve')">通过</el-button>
            <el-button plain type="danger" @click="openDecision(drawer.row, 'reject')">驳回</el-button>
          </template>
          <el-button
            v-else-if="drawer.row.status === 20 && can('request.convert')"
            type="primary"
            @click="openConvert(drawer.row)"
          >
            转采购单
          </el-button>
          <span v-else class="no-action">当前状态无可执行动作</span>
        </div>
      </template>
    </el-drawer>

    <el-dialog
      v-model="decision.open"
      :title="decision.mode === 'approve' ? '批准采购申请' : '驳回采购申请'"
      width="420px"
      :close-on-click-modal="false"
    >
      <p class="dialog-target">
        {{ drawer.row?.requestNo }} · {{ drawer.row?.modelName }} × {{ drawer.row?.quantity }}
      </p>
      <el-form v-if="decision.mode === 'reject'" label-position="top">
        <el-form-item label="驳回理由（必填，≤500 字）">
          <el-input
            v-model="decision.reason"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="说明不批准的原因"
          />
        </el-form-item>
      </el-form>
      <p v-else class="confirm-text">批准后申请进入"已批准"，可由采购员转为采购单。</p>

      <template #footer>
        <el-button @click="decision.open = false">取消</el-button>
        <el-button
          type="primary"
          :loading="decision.loading"
          :disabled="decision.mode === 'reject' && !canReject"
          @click="submitDecision"
        >
          确认
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="convertDialog.open" title="转采购单" width="420px" :close-on-click-modal="false">
      <p class="dialog-target">
        {{ convertDialog.row?.requestNo }} · {{ convertDialog.row?.modelName }} × {{ convertDialog.row?.quantity }}
      </p>
      <el-form label-position="top">
        <el-form-item label="供应商">
          <el-select v-model="convertDialog.supplierId" placeholder="选择供应商" filterable style="width: 100%">
            <el-option v-for="s in suppliers" :key="s.id" :label="s.name" :value="s.id" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="convertDialog.open = false">取消</el-button>
        <el-button type="primary" :loading="convertDialog.loading" :disabled="!canConvert" @click="submitConvert">
          确认转单
        </el-button>
      </template>
    </el-dialog>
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
:deep(.el-table th.el-table__cell) {
  font-size: var(--text-xs);
  font-weight: 500;
  letter-spacing: var(--tracking-label);
  color: var(--color-ink-4);
}
:deep(.el-table td.el-table__cell) {
  padding: 11px 0;
}
:deep(.el-table__row) {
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
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--space-4);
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
