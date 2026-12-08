<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch, inject } from "vue";
import { routeLocationKey } from "vue-router";
import { message } from "ant-design-vue";
import type { EquipmentAction, EquipmentItemView, LedgerQuery, Option } from "../api/equipment";
import { fetchLedger, loadOptions, runAction } from "../api/equipment";
import { LIFECYCLE_STATUS_LABELS } from "@shared/src/risk";
import type { Permission } from "@shared/src/role";
import RiskBadge from "../components/RiskBadge.vue";
import EquipmentDetailDrawer from "../components/EquipmentDetailDrawer.vue";
import TablePager from "../components/TablePager.vue";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";
import { useTodoBadgeStore } from "../stores/todoBadge";

const { can } = useRole();
const route = inject(routeLocationKey, null);
const badge = useTodoBadgeStore();
const [messageApi, messageHolder] = message.useMessage();

function locationIdFromQuery(value: unknown): number | null {
  if (typeof value !== "string" || !/^\d+$/.test(value)) return null;
  const id = Number(value);
  return Number.isSafeInteger(id) && id > 0 ? id : null;
}

function riskLevelFromQuery(value: unknown): LedgerQuery["riskLevel"] {
  return value === "over" || value === "soon" || value === "aged" || value === "noloc" || value === "ok"
    ? value
    : null;
}

const transferTarget = computed(() => locationIdFromQuery(route?.query.transferToLocationId));
const INITIAL_QUERY = {
  keyword: "",
  modelId: null as number | null,
  locationId: locationIdFromQuery(route?.query.locationId),
  status: null as number | null,
  riskLevel: riskLevelFromQuery(route?.query.riskLevel),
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
const columns = [
  { title: "器材编号", dataIndex: "equipmentNo", key: "equipmentNo", width: 150 },
  { title: "器材型号", dataIndex: "modelName", key: "modelName", width: 190, ellipsis: true },
  { title: "点位", dataIndex: "locationName", key: "locationName", width: 170, ellipsis: true },
  { title: "阶段", dataIndex: "status", key: "status", width: 96 },
  { title: "下次检验", dataIndex: "nextInspectionAt", key: "nextInspectionAt", width: 118 },
  { title: "剩余", dataIndex: "daysToDue", key: "daysToDue", width: 112, align: "right" as const },
  { title: "合规风险", dataIndex: "riskLevel", key: "riskLevel", width: 116 },
  { title: "操作", key: "action", width: 92, align: "right" as const },
];

onMounted(async () => {
  await load();
  const options = await loadOptions();
  models.value = options.models;
  locations.value = options.locations;
});

watch(() => [route?.query.locationId, route?.query.riskLevel], ([loc, risk]) => {
  query.value.locationId = locationIdFromQuery(loc);
  query.value.riskLevel = riskLevelFromQuery(risk);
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

function permittedAction(row: EquipmentItemView, action: EquipmentAction) {
  const permission = ACTION_META[action].permission;
  return action === "enable" && row.locationId == null ? can(permission) : can(permission, row.locationId ?? null);
}

function actionsFor(row: EquipmentItemView) {
  return (row.allowedActions ?? []).filter((action) => permittedAction(row, action));
}

const destinationLocations = computed(() => locations.value.filter((location) =>
  can(ACTION_META[dialog.action].permission, location.id)));

function commandHandler(row: EquipmentItemView, { key }: { key: string }) {
  openAction(row, key as EquipmentAction);
}

function openAction(row: EquipmentItemView, action: EquipmentAction) {
  if (!actionsFor(row).includes(action)) return;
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
  // 按钮隐藏只是体验；提交入口再校验一次，防止只读降级后经非常规触发写入
  if (!permittedAction(dialog.row, dialog.action)) return;
  if (needsLocation.value && form.locationId == null) {
    messageApi.warning("请选择目标点位");
    return;
  }
  if (needsLocation.value && !can(meta.permission, form.locationId)) {
    messageApi.warning("目标点位超出当前操作权限范围");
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
    messageApi.success(`${meta.label}成功`);
    await load();
    // 维保完成会在服务端关掉对应待办，角标必须立刻跟上
    await badge.refresh();
  } catch (cause) {
    messageApi.error(cause instanceof Error ? cause.message : `${meta.label}失败`);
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
function customRow(record: EquipmentItemView) {
  const highlighted = ["over", "aged", "noloc"].includes(record.riskLevel);
  return {
    class: highlighted ? "row-risk" : "",
    "data-risk": record.riskLevel,
    onClick: () => openDetail(record),
  };
}
</script>

<template>
  <section class="ledger">
    <div class="toolbar">
      <a-input
        v-model:value="query.keyword"
        placeholder="编号 / 序列号"
        allow-clear
        style="width: 200px"
        @keyup.enter="search()"
      />
      <a-select v-model:value="query.modelId" placeholder="器材型号" allow-clear style="width: 220px"
        @clear="query.modelId = null">
        <a-select-option v-for="m in models" :key="m.id" :label="m.name" :value="m.id">{{ m.name }}</a-select-option>
      </a-select>
      <a-select v-model:value="query.locationId" placeholder="点位" allow-clear style="width: 200px"
        @clear="query.locationId = null">
        <a-select-option v-for="l in destinationLocations" :key="l.id" :label="l.name" :value="l.id">{{ l.name }}</a-select-option>
      </a-select>
      <a-select v-model:value="query.status" placeholder="生命周期阶段" allow-clear style="width: 150px"
        @clear="query.status = null">
        <a-select-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value">{{ s.label }}</a-select-option>
      </a-select>
      <a-select v-model:value="query.riskLevel" placeholder="合规风险" allow-clear style="width: 150px"
        @clear="query.riskLevel = null">
        <a-select-option v-for="r in riskOptions" :key="r.value" :label="r.label" :value="r.value">{{ r.label }}</a-select-option>
      </a-select>
      <a-button type="primary" ghost @click="search()">查询</a-button>
      <a-button type="link" @click="reset()">重置</a-button>
    </div>

    <p v-if="error" class="error">{{ error }}</p>
    <p v-if="transferTargetName && can('equipment.dispose')" class="operations-success">选择器材后点「调拨」，表单将预填目标点位 {{ transferTargetName }}。</p>

    <div class="table-wrap">
      <a-table
        class="ledger-table"
        :columns="columns"
        :data-source="rows"
        :loading="loading"
        :pagination="false"
        :scroll="{ x: 'max-content' }"
        :custom-row="customRow"
        row-key="id"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'equipmentNo'"><span class="num">{{ record.equipmentNo }}</span></template>
          <template v-else-if="column.key === 'locationName'">
            <span v-if="record.locationName">{{ record.locationName }}</span>
            <span v-else class="site-missing">未绑定点位</span>
          </template>
          <template v-else-if="column.key === 'status'">{{ statusText(record.status) }}</template>
          <template v-else-if="column.key === 'nextInspectionAt'"><span class="num">{{ record.nextInspectionAt ?? "—" }}</span></template>
          <template v-else-if="column.key === 'daysToDue'">
            <span v-if="record.daysToDue === null" class="num">—</span>
            <span v-else-if="record.daysToDue < 0" class="num over">{{ -record.daysToDue }} 天前超期</span>
            <span v-else class="num">{{ record.daysToDue }} 天</span>
          </template>
          <template v-else-if="column.key === 'riskLevel'"><RiskBadge :risk="record.riskLevel" /></template>
          <template v-else-if="column.key === 'action'">
            <a-dropdown v-if="actionsFor(record).length" :trigger="['click']">
              <a-button type="link" size="small" @click.stop>处置</a-button>
              <template #overlay>
                <a-menu @click="commandHandler(record, $event)">
                  <a-menu-item v-for="action in actionsFor(record)" :key="action">
                    {{ ACTION_META[action].label }}
                  </a-menu-item>
                </a-menu>
              </template>
            </a-dropdown>
            <span v-else class="no-action">—</span>
          </template>
        </template>
      </a-table>
    </div>

    <TablePager :total="total" :current="page" :page-size="size" @page="goPage" @size="changeSize" />

    <EquipmentDetailDrawer v-model:open="drawer.open" :item-id="drawer.itemId" />

    <a-modal v-model:open="dialog.open" :title="ACTION_META[dialog.action].label" :width="420" :mask-closable="false">
      <p class="dialog-target">{{ dialog.row?.equipmentNo }} · {{ dialog.row?.modelName }}</p>

      <a-form layout="vertical">
        <a-form-item v-if="needsLocation" label="目标点位">
          <a-select v-model:value="form.locationId" placeholder="选择点位" style="width: 100%">
            <a-select-option v-for="l in destinationLocations" :key="l.id" :label="l.name" :value="l.id">{{ l.name }}</a-select-option>
          </a-select>
        </a-form-item>

        <template v-if="needsMaintenance">
          <a-form-item label="维保类型">
            <a-select v-model:value="form.maintenanceType" placeholder="选择类型" style="width: 100%">
              <a-select-option :value="1" label="充装">充装</a-select-option>
              <a-select-option :value="2" label="换件">换件</a-select-option>
              <a-select-option :value="3" label="试压">试压</a-select-option>
              <a-select-option :value="4" label="其他">其他</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="执行方">
            <a-input v-model:value="form.vendor" placeholder="维保单位" />
          </a-form-item>
          <a-form-item label="费用">
            <a-input-number v-model:value="form.cost" placeholder="0.00" style="width: 100%" />
          </a-form-item>
        </template>

        <a-form-item v-if="needsReason" label="理由">
          <a-textarea
            v-model:value="form.reason"
            :rows="3"
            placeholder="简述原因，会写入履历"
          />
        </a-form-item>
      </a-form>

      <template #footer>
        <a-button @click="dialog.open = false">取消</a-button>
        <a-button type="primary" :loading="dialog.loading" @click="submitAction">确认</a-button>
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

.ledger-table :deep(.ant-table-tbody > tr) {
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

.dialog-target {
  margin: 0 0 var(--space-4);
  font-size: var(--text-sm);
  color: var(--color-ink-3);
}
</style>
