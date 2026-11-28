<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch, inject } from "vue";
import { routeLocationKey } from "vue-router";
import { ElMessage } from "element-plus";
import type { EquipmentAction, EquipmentItemView, LedgerQuery, Option } from "../api/equipment";
import { fetchLedger, loadOptions, runAction } from "../api/equipment";
import { LIFECYCLE_STATUS_LABELS } from "@shared/src/risk";
import type { Permission } from "@shared/src/role";
import RiskBadge from "../components/RiskBadge.vue";
import EquipmentDetailDrawer from "../components/EquipmentDetailDrawer.vue";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";
import { useTodoBadgeStore } from "../stores/todoBadge";

const { can } = useRole();
const route = inject(routeLocationKey, null);
const badge = useTodoBadgeStore();

function locationIdFromQuery(value: unknown): number | null {
  if (typeof value !== "string" || !/^\d+$/.test(value)) return null;
  const id = Number(value);
  return Number.isSafeInteger(id) && id > 0 ? id : null;
}

const transferTarget = computed(() => locationIdFromQuery(route?.query.transferToLocationId));
const INITIAL_QUERY = {
  keyword: "",
  modelId: null as number | null,
  locationId: locationIdFromQuery(route?.query.locationId),
  status: null as number | null,
  riskLevel: null as LedgerQuery["riskLevel"],
};

const { rows, total, page, size, query, loading, error, load, search, reset, goPage, changeSize } =
  useTable<EquipmentItemView, typeof INITIAL_QUERY>(
    (params) => fetchLedger(params as unknown as LedgerQuery),
    INITIAL_QUERY,
    10,
  );

const models = ref<Option[]>([]);
const locations = ref<Option[]>([]);
const transferTargetName = computed(() => locations.value.find((location) => location.id === transferTarget.value)?.name);
const statusOptions = Object.entries(LIFECYCLE_STATUS_LABELS).map(([code, label]) => ({
  value: Number(code),
  label,
}));
const riskOptions = [
  { value: "over", label: "超期" },
  { value: "soon", label: "临期" },
  { value: "aged", label: "超龄未报废" },
  { value: "noloc", label: "点位缺失" },
  { value: "ok", label: "正常" },
];

onMounted(async () => {
  await load();
  const options = await loadOptions();
  models.value = options.models;
  locations.value = options.locations;
});

watch(() => route?.query.locationId, (value) => {
  query.value.locationId = locationIdFromQuery(value);
  void search();
});

function statusText(code: number | null | undefined) {
  return code == null ? "—" : (LIFECYCLE_STATUS_LABELS[code] ?? String(code));
}

// ---- 行内动作 -------------------------------------------------------------
// 可执行动作由后端按状态机给出（allowedActions），这里只叠加"我没有这个权限"的过滤。
const ACTION_META: Record<
  EquipmentAction,
  { label: string; permission: Permission }
> = {
  enable: { label: "启用", permission: "equipment.dispose" },
  transfer: { label: "调拨", permission: "equipment.dispose" },
  startMaintenance: { label: "送维保", permission: "equipment.dispose" },
  finishMaintenance: { label: "完成维保", permission: "equipment.dispose" },
  pendingScrap: { label: "报批报废", permission: "equipment.scrap" },
  scrap: { label: "报废", permission: "equipment.scrap" },
};

const dialog = reactive({
  open: false,
  loading: false,
  row: null as EquipmentItemView | null,
  action: "enable" as EquipmentAction,
});
const form = reactive({
  locationId: null as number | null,
  reason: "",
  maintenanceType: null as number | null,
  vendor: "",
  cost: null as number | null,
});

const needsLocation = computed(() => dialog.action === "enable" || dialog.action === "transfer");
const needsMaintenance = computed(() => dialog.action === "finishMaintenance");
const needsReason = computed(
  () =>
    dialog.action === "startMaintenance" ||
    dialog.action === "pendingScrap" ||
    dialog.action === "scrap",
);

function actionsFor(row: EquipmentItemView) {
  return (row.allowedActions ?? []).filter((action) => can(ACTION_META[action].permission));
}

/** 下拉菜单的 command 回调：把当前行闭包进去，模板里就不用写类型断言。 */
function commandHandler(row: EquipmentItemView) {
  return (action: string) => openAction(row, action as EquipmentAction);
}

function openAction(row: EquipmentItemView, action: EquipmentAction) {
  dialog.row = row;
  dialog.action = action;
  form.locationId = action === "transfer" && transferTargetName.value
    ? transferTarget.value
    : row.locationId ?? null;
  form.reason = "";
  form.maintenanceType = null;
  form.vendor = "";
  form.cost = null;
  dialog.open = true;
}

async function submitAction() {
  if (!dialog.row) return;
  const meta = ACTION_META[dialog.action];
  // 按钮隐藏只是体验；提交入口再校验一次，防止只读降级后经非常规触发写入。
  if (!can(meta.permission)) return;
  if (needsLocation.value && form.locationId == null) {
    ElMessage.warning("请选择目标点位");
    return;
  }
  dialog.loading = true;
  try {
    await runAction(dialog.row.id, dialog.action, {
      locationId: needsLocation.value ? form.locationId : undefined,
      reason: form.reason || undefined,
      maintenanceType: needsMaintenance.value ? form.maintenanceType : undefined,
      vendor: needsMaintenance.value ? form.vendor || undefined : undefined,
      cost: needsMaintenance.value ? form.cost : undefined,
    });
    dialog.open = false;
    drawer.open = false; // 履历已变，抽屉里的旧数据不能再展示
    ElMessage.success(`${meta.label}成功`);
    await load();
    // 维保完成会在服务端关掉对应待办，角标必须立刻跟上
    await badge.refresh();
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : `${meta.label}失败`);
  } finally {
    dialog.loading = false;
  }
}

// ---- 详情抽屉 -------------------------------------------------------------
const drawer = reactive({ open: false, itemId: null as number | null });

function openDetail(row: EquipmentItemView) {
  drawer.itemId = row.id;
  drawer.open = true;
}

/** 需要提醒的行：三类合规事实都打左侧色条，正常与临期不打。 */
function rowClass({ row }: { row: EquipmentItemView }) {
  return ["over", "aged", "noloc"].includes(row.riskLevel) ? "row-risk" : "";
}
</script>

<template>
  <section class="ledger">
    <div class="toolbar">
      <el-input
        v-model="query.keyword"
        placeholder="编号 / 序列号"
        clearable
        style="width: 200px"
        @keyup.enter="search()"
      />
      <el-select v-model="query.modelId" placeholder="器材型号" clearable style="width: 220px">
        <el-option v-for="m in models" :key="m.id" :label="m.name" :value="m.id" />
      </el-select>
      <el-select v-model="query.locationId" placeholder="点位" clearable style="width: 200px">
        <el-option v-for="l in locations" :key="l.id" :label="l.name" :value="l.id" />
      </el-select>
      <el-select v-model="query.status" placeholder="生命周期阶段" clearable style="width: 150px">
        <el-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value" />
      </el-select>
      <el-select v-model="query.riskLevel" placeholder="合规风险" clearable style="width: 150px">
        <el-option v-for="r in riskOptions" :key="r.value" :label="r.label" :value="r.value" />
      </el-select>
      <el-button type="primary" plain @click="search()">查询</el-button>
      <el-button text @click="reset()">重置</el-button>
    </div>

    <p v-if="error" class="error">{{ error }}</p>
    <p v-if="transferTargetName && can('equipment.dispose')" class="operations-success">选择器材后点「调拨」，表单将预填目标点位 {{ transferTargetName }}。</p>

    <div class="table-wrap">
      <el-table
        v-loading="loading"
        :data="rows"
        style="width: 100%"
        :row-class-name="rowClass"
        @row-click="openDetail"
      >
        <el-table-column label="器材编号" width="150">
          <template #default="{ row }"><span class="num">{{ row.equipmentNo }}</span></template>
        </el-table-column>
        <el-table-column prop="modelName" label="器材型号" min-width="190" show-overflow-tooltip />
        <el-table-column label="点位" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.locationName">{{ row.locationName }}</span>
            <span v-else class="site-missing">未绑定点位</span>
          </template>
        </el-table-column>
        <el-table-column label="阶段" width="96">
          <template #default="{ row }">{{ statusText(row.status) }}</template>
        </el-table-column>
        <el-table-column label="下次检验" width="118">
          <template #default="{ row }">
            <span class="num">{{ row.nextInspectionAt ?? "—" }}</span>
          </template>
        </el-table-column>
        <el-table-column label="剩余" width="112" align="right">
          <template #default="{ row }">
            <span v-if="row.daysToDue === null" class="num">—</span>
            <span v-else-if="row.daysToDue < 0" class="num over">{{ -row.daysToDue }} 天前超期</span>
            <span v-else class="num">{{ row.daysToDue }} 天</span>
          </template>
        </el-table-column>
        <el-table-column label="合规风险" width="116">
          <template #default="{ row }"><RiskBadge :risk="row.riskLevel" /></template>
        </el-table-column>
        <el-table-column label="操作" width="92" align="right">
          <template #default="{ row }">
            <el-dropdown
              v-if="actionsFor(row).length"
              trigger="click"
              @command="commandHandler(row)"
            >
              <el-button text type="primary" size="small" @click.stop>处置</el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-for="action in actionsFor(row)" :key="action" :command="action">
                    {{ ACTION_META[action].label }}
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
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

    <EquipmentDetailDrawer v-model:open="drawer.open" :item-id="drawer.itemId" />

    <el-dialog
      v-model="dialog.open"
      :title="ACTION_META[dialog.action].label"
      width="420px"
      :close-on-click-modal="false"
    >
      <p class="dialog-target">{{ dialog.row?.equipmentNo }} · {{ dialog.row?.modelName }}</p>

      <el-form label-position="top">
        <el-form-item v-if="needsLocation" label="目标点位">
          <el-select v-model="form.locationId" placeholder="选择点位" style="width: 100%">
            <el-option v-for="l in locations" :key="l.id" :label="l.name" :value="l.id" />
          </el-select>
        </el-form-item>

        <template v-if="needsMaintenance">
          <el-form-item label="维保类型">
            <el-select v-model="form.maintenanceType" placeholder="选择类型" style="width: 100%">
              <el-option :value="1" label="充装" />
              <el-option :value="2" label="换件" />
              <el-option :value="3" label="试压" />
              <el-option :value="4" label="其他" />
            </el-select>
          </el-form-item>
          <el-form-item label="执行方">
            <el-input v-model="form.vendor" placeholder="维保单位" />
          </el-form-item>
          <el-form-item label="费用">
            <el-input v-model.number="form.cost" placeholder="0.00" />
          </el-form-item>
        </template>

        <el-form-item v-if="needsReason" label="理由">
          <el-input
            v-model="form.reason"
            type="textarea"
            :rows="3"
            placeholder="简述原因，会写入履历"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialog.open = false">取消</el-button>
        <el-button type="primary" :loading="dialog.loading" @click="submitAction">确认</el-button>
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

.ledger :deep(.el-table th.el-table__cell) {
  font-size: var(--text-xs);
  font-weight: 500;
  letter-spacing: var(--tracking-label);
  text-transform: uppercase;
  color: var(--color-ink-4);
}

.ledger :deep(.el-table td.el-table__cell) {
  padding: 11px 0;
}

.ledger :deep(.el-table__row) {
  cursor: pointer;
}

.site-missing {
  color: var(--risk-over);
}

.num.over {
  color: var(--risk-over);
}

.no-action {
  color: var(--color-ink-4);
  font-size: var(--text-sm);
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--space-4);
}

.dialog-target {
  margin: 0 0 var(--space-4);
  font-size: var(--text-sm);
  color: var(--color-ink-3);
}
</style>
