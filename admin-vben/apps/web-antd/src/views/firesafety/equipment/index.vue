<script lang="ts" setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';

import { Page } from '@vben/common-ui';
import { message } from 'ant-design-vue';

import { useRole } from '@legacy-admin/hooks/useRole';
import type { RiskLevel } from '@shared/src/risk';

import {
  fetchModelOptions,
  fetchScopedLedger,
  runAction,
  type ActionPayload,
  type EquipmentAction,
  type EquipmentItemView,
  type Option,
} from '#/api/firesafety/equipment';
import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';
import EquipmentDetailDrawer from '#/components/EquipmentDetailDrawer.vue';
import { downloadCsv } from '#/utils/csvExport';
import {
  findRegionByCode,
  getBuildingOptions,
  getFloorOptions,
  getScopedLocationOptions,
} from '#/utils/spatial';

import {
  ACTION_META,
  EQUIPMENT_STATUS_META,
  formatDaysToDue,
  getVisibleEquipmentActions,
  isHighRiskLevel,
  RISK_TAG_META,
} from './equipmentHelpers';

defineOptions({ name: 'EquipmentLedgerPage' });

const route = useRoute();
const router = useRouter();
const { can, canAt } = useRole();

const loading = ref(false);
const acting = ref(false);
const error = ref('');
const regions = ref<RegionNode[]>([]);
const models = ref<Option[]>([]);

const items = ref<EquipmentItemView[]>([]);
const total = ref(0);
const currentPage = ref(1);
const pageSize = ref(10);
let loadSeq = 0;

const filters = reactive({
  building: undefined as string | undefined,
  dueWindow: undefined as number | undefined,
  floor: undefined as string | undefined,
  includeUnassigned: false,
  keyword: '',
  locationId: undefined as number | undefined,
  modelId: undefined as number | undefined,
  regionId: undefined as number | undefined,
  riskLevel: undefined as RiskLevel | undefined,
  status: undefined as number | undefined,
});

const drawerOpen = ref(false);
const activeItemId = ref<null | number>(null);

const actionModalOpen = ref(false);
const activeAction = ref<EquipmentAction>('enable');
const activeItem = ref<EquipmentItemView | null>(null);
const actionForm = reactive<{
  cost?: number;
  locationId?: number;
  maintenanceType: number;
  reason: string;
  vendor: string;
}>({
  cost: undefined,
  locationId: undefined,
  maintenanceType: 1,
  reason: '',
  vendor: '',
});

const routeRegionCode = computed(() => (route.meta.regionCode as string | undefined) ?? '');
const lockedRegion = computed(() => findRegionByCode(regions.value, routeRegionCode.value));
const effectiveRegionId = computed(() => lockedRegion.value?.id ?? filters.regionId);
const activeRegionCode = computed(() => {
  if (lockedRegion.value) return lockedRegion.value.code;
  if (filters.regionId != null) {
    return regions.value.find((r) => r.id === filters.regionId)?.code;
  }
  return undefined;
});

const buildingOptions = computed(() => getBuildingOptions(regions.value, activeRegionCode.value));
const floorOptions = computed(() => getFloorOptions(buildingOptions.value, filters.building));
const scopedLocationOptions = computed(() =>
  getScopedLocationOptions(regions.value, activeRegionCode.value, filters.building, filters.floor),
);

const destinationLocationOptions = computed(() => {
  const base = lockedRegion.value
    ? getScopedLocationOptions(regions.value, lockedRegion.value.code)
    : getScopedLocationOptions(regions.value);
  return base.filter((loc) => {
    if (!canAt('equipment.dispose', loc.id)) return false;
    if (activeAction.value === 'transfer' && activeItem.value?.locationId === loc.id) return false;
    return true;
  });
});

const columns = [
  { dataIndex: 'equipmentNo', key: 'equipmentNo', title: '器材编号', width: 140 },
  { dataIndex: 'modelName', key: 'modelName', title: '器材型号', width: 170 },
  { dataIndex: 'locationName', key: 'locationName', title: '部署点位', width: 170 },
  { dataIndex: 'status', key: 'status', title: '生命周期阶段', width: 110 },
  { dataIndex: 'nextInspectionAt', key: 'nextInspectionAt', title: '下次检验', width: 115 },
  { dataIndex: 'daysToDue', key: 'daysToDue', title: '剩余天数', width: 105 },
  { dataIndex: 'riskLevel', key: 'riskLevel', title: '合规风险', width: 120 },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 200 },
];

const drawerRef = ref<InstanceType<typeof EquipmentDetailDrawer> | null>(null);
const selectedRowKeys = ref<number[]>([]);
const selectedItems = computed(() =>
  items.value.filter((it) => selectedRowKeys.value.includes(it.id)),
);
const batchModalOpen = ref(false);
const batchAction = ref<'enable' | 'transfer'>('enable');
const batchLocationId = ref<number | undefined>(undefined);
const batchReason = ref('');
const batchActing = ref(false);
const qrPrintOpen = ref(false);

function openBatchModal(action: 'enable' | 'transfer') {
  const eligible = selectedItems.value.filter((it) =>
    getVisibleEquipmentActions(it, canAt).includes(action),
  );
  if (!eligible.length) {
    message.warning(`所选器材中没有可执行「${ACTION_META[action].label}」的记录`);
    return;
  }
  batchAction.value = action;
  batchLocationId.value = undefined;
  batchReason.value = '';
  batchModalOpen.value = true;
}

async function submitBatchAction() {
  if (!batchLocationId.value) {
    message.warning('请选择目标部署点位');
    return;
  }
  const eligible = selectedItems.value.filter((it) =>
    getVisibleEquipmentActions(it, canAt).includes(batchAction.value),
  );
  if (!eligible.length) return;
  batchActing.value = true;
  let ok = 0;
  let fail = 0;
  for (const it of eligible) {
    try {
      await runAction(it.id, batchAction.value, {
        locationId: batchLocationId.value,
        reason: batchReason.value.trim() || undefined,
      });
      ok += 1;
    } catch {
      fail += 1;
    }
  }
  batchActing.value = false;
  batchModalOpen.value = false;
  selectedRowKeys.value = [];
  if (fail === 0) {
    message.success(`批量${ACTION_META[batchAction.value].label}成功，共 ${ok} 台`);
  } else {
    message.warning(`成功 ${ok} 台，失败 ${fail} 台`);
  }
  await loadLedger(currentPage.value);
}

function triggerQrPrint() {
  window.print();
}

function handleExportCsv() {
  if (!items.value.length) {
    message.info('当前页无器材可导出');
    return;
  }
  downloadCsv(
    `器材台账_${new Date().toISOString().slice(0, 10)}.csv`,
    ['器材编号', '出厂序列号', '器材型号', '部署点位', '生命周期阶段', '下次检验', '合规风险'],
    items.value.map((it) => [
      it.equipmentNo,
      it.serialNo ?? '',
      it.modelName ?? '',
      it.locationName ?? '在库未绑定',
      EQUIPMENT_STATUS_META[it.status]?.label ?? String(it.status),
      it.nextInspectionAt ?? '',
      RISK_TAG_META[it.riskLevel]?.label ?? it.riskLevel,
    ]),
  );
}

let syncingRouteQuery = false;

function applyRouteQuery() {
  syncingRouteQuery = true;
  const q = route.query;
  filters.keyword = typeof q.keyword === 'string' ? q.keyword : '';
  filters.locationId = typeof q.locationId === 'string' && q.locationId ? Number(q.locationId) : undefined;
  filters.riskLevel =
    typeof q.riskLevel === 'string' && q.riskLevel in RISK_TAG_META
      ? (q.riskLevel as RiskLevel)
      : undefined;
  filters.dueWindow =
    typeof q.dueWindow === 'string' && q.dueWindow ? Number(q.dueWindow) : undefined;
  filters.status = typeof q.status === 'string' && q.status ? Number(q.status) : undefined;
  if (!lockedRegion.value) {
    filters.regionId =
      typeof q.regionId === 'string' && q.regionId ? Number(q.regionId) : undefined;
  }
  queueMicrotask(() => {
    syncingRouteQuery = false;
  });
}

async function loadMeta() {
  try {
    const [tree, modelList] = await Promise.all([fetchSpatialTree(false), fetchModelOptions()]);
    regions.value = tree;
    models.value = modelList;
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '加载基础选项失败';
  }
}

async function loadLedger(page = currentPage.value) {
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    const res = await fetchScopedLedger({
      building: filters.building ?? null,
      current: page,
      dueWindow: filters.dueWindow ?? null,
      floor: filters.floor ?? null,
      includeUnassigned: lockedRegion.value ? filters.includeUnassigned : undefined,
      keyword: filters.keyword.trim() || undefined,
      locationId: filters.locationId ?? null,
      modelId: filters.modelId ?? null,
      regionId: effectiveRegionId.value ?? null,
      riskLevel: filters.riskLevel ?? null,
      size: pageSize.value,
      status: filters.status ?? null,
    });
    if (seq !== loadSeq) return;
    items.value = res.records ?? [];
    total.value = res.total ?? 0;
    currentPage.value = res.current ?? page;
  } catch (cause) {
    if (seq !== loadSeq) return;
    error.value = cause instanceof Error ? cause.message : '加载器材台账失败';
    items.value = [];
    total.value = 0;
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

function handleSearch() {
  currentPage.value = 1;
  void loadLedger(1);
}

function handleReset() {
  filters.building = undefined;
  filters.dueWindow = undefined;
  filters.floor = undefined;
  filters.includeUnassigned = false;
  filters.keyword = '';
  filters.locationId = undefined;
  filters.modelId = undefined;
  if (!lockedRegion.value) {
    filters.regionId = undefined;
  }
  filters.riskLevel = undefined;
  filters.status = undefined;
  currentPage.value = 1;
  if (Object.keys(route.query).length > 0) {
    void router.replace({ path: route.path, query: {} });
    return;
  }
  void loadLedger(1);
}

function openDetail(item: EquipmentItemView) {
  activeItemId.value = item.id;
  drawerOpen.value = true;
}

function openActionModal(action: EquipmentAction, item: EquipmentItemView) {
  activeAction.value = action;
  activeItem.value = item;
  actionForm.locationId = undefined;
  actionForm.maintenanceType = 1;
  actionForm.vendor = '';
  actionForm.cost = undefined;
  actionForm.reason = '';
  actionModalOpen.value = true;
}

async function submitAction() {
  if (!activeItem.value) return;
  const act = activeAction.value;
  const payload: ActionPayload = {};

  if (act === 'enable' || act === 'transfer') {
    if (!actionForm.locationId) {
      message.warning('请选择目标点位');
      return;
    }
    payload.locationId = actionForm.locationId;
    if (actionForm.reason.trim()) payload.reason = actionForm.reason.trim();
  } else if (act === 'startMaintenance') {
    if (actionForm.reason.trim()) payload.reason = actionForm.reason.trim();
  } else if (act === 'finishMaintenance') {
    payload.maintenanceType = actionForm.maintenanceType;
    if (actionForm.vendor.trim()) payload.vendor = actionForm.vendor.trim();
    if (actionForm.cost != null) payload.cost = actionForm.cost;
    if (actionForm.reason.trim()) payload.reason = actionForm.reason.trim();
  } else if (act === 'pendingScrap' || act === 'scrap') {
    if (!actionForm.reason.trim()) {
      message.warning('请填写报废原因');
      return;
    }
    payload.reason = actionForm.reason.trim();
  }

  acting.value = true;
  try {
    await runAction(activeItem.value.id, act, payload);
    message.success(`${ACTION_META[act].label}成功`);
    actionModalOpen.value = false;
    await loadLedger(currentPage.value);
    if (drawerOpen.value && activeItemId.value === activeItem.value.id) {
      drawerRef.value?.reload();
    }
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '操作失败');
  } finally {
    acting.value = false;
  }
}

function quickFilterStatus(status?: number) {
  filters.status = status;
  filters.riskLevel = undefined;
  filters.dueWindow = undefined;
  handleSearch();
}

function quickFilterRisk(risk?: RiskLevel) {
  filters.status = undefined;
  filters.riskLevel = risk;
  filters.dueWindow = undefined;
  handleSearch();
}

watch(
  () => filters.regionId,
  () => {
    if (syncingRouteQuery) return;
    filters.building = undefined;
    filters.floor = undefined;
    filters.locationId = undefined;
  },
);

watch(
  () => filters.building,
  () => {
    filters.floor = undefined;
    filters.locationId = undefined;
  },
);

watch(
  () => filters.floor,
  () => {
    filters.locationId = undefined;
  },
);

watch(routeRegionCode, () => {
  filters.building = undefined;
  filters.floor = undefined;
  filters.locationId = undefined;
  filters.regionId = undefined;
  filters.includeUnassigned = false;
  currentPage.value = 1;
  void loadLedger(1);
});

watch(
  () => route.query,
  () => {
    applyRouteQuery();
    void loadLedger(1);
  },
);

onMounted(async () => {
  await loadMeta();
  applyRouteQuery();
  await loadLedger(1);
});
</script>

<template>
  <Page
    auto-content-height
    description="一物一码跟踪器材入库、启用、调拨、巡检、维保与报废全生命周期"
    title="器材台账"
  >
    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" @close="error = ''">
      <template #action>
        <a-button size="small" @click="loadLedger(currentPage)">重试</a-button>
      </template>
    </a-alert>

    <a-card class="mb-4" size="small">
      <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
        <a-space wrap>
          <a-tag v-if="lockedRegion" color="blue">当前片区：{{ lockedRegion.name }}</a-tag>
          <a-select
            v-else
            v-model:value="filters.regionId"
            allow-clear
            placeholder="全部片区"
            style="width: 150px"
          >
            <a-select-option v-for="r in regions" :key="r.id" :value="r.id">{{ r.name }}</a-select-option>
          </a-select>

          <a-select
            v-model:value="filters.building"
            allow-clear
            placeholder="全部楼栋"
            style="width: 140px"
          >
            <a-select-option v-for="b in buildingOptions" :key="b.value" :value="b.value">
              {{ b.label }}
            </a-select-option>
          </a-select>

          <a-select
            v-model:value="filters.floor"
            :disabled="!filters.building"
            allow-clear
            placeholder="全部楼层"
            style="width: 110px"
          >
            <a-select-option v-for="f in floorOptions" :key="f.value" :value="f.value">
              {{ f.label }}
            </a-select-option>
          </a-select>

          <a-select
            v-model:value="filters.locationId"
            allow-clear
            placeholder="全部点位"
            show-search
            option-filter-prop="label"
            style="width: 170px"
          >
            <a-select-option
              v-for="loc in scopedLocationOptions"
              :key="loc.id"
              :label="loc.name"
              :value="loc.id"
            >
              {{ loc.name }}
            </a-select-option>
          </a-select>
        </a-space>

        <a-space v-if="lockedRegion" size="small">
          <a-switch v-model:checked="filters.includeUnassigned" size="small" @change="handleSearch" />
          <span class="text-xs text-muted-foreground">含在库待启用</span>
        </a-space>
      </div>

      <div class="flex flex-wrap items-center justify-between gap-2">
        <a-space wrap>
          <a-input
            v-model:value="filters.keyword"
            allow-clear
            placeholder="器材编号 / 序列号"
            style="width: 180px"
            @press-enter="handleSearch"
          />
          <a-select
            v-model:value="filters.modelId"
            allow-clear
            placeholder="全部型号"
            show-search
            option-filter-prop="label"
            style="width: 180px"
          >
            <a-select-option v-for="m in models" :key="m.id" :label="m.name" :value="m.id">
              {{ m.name }}
            </a-select-option>
          </a-select>
          <a-select v-model:value="filters.status" allow-clear placeholder="生命周期阶段" style="width: 130px">
            <a-select-option v-for="(meta, code) in EQUIPMENT_STATUS_META" :key="code" :value="Number(code)">
              {{ meta.label }}
            </a-select-option>
          </a-select>
          <a-select v-model:value="filters.riskLevel" allow-clear placeholder="合规风险" style="width: 130px">
            <a-select-option v-for="(meta, code) in RISK_TAG_META" :key="code" :value="code">
              {{ meta.label }}
            </a-select-option>
          </a-select>
          <a-select v-model:value="filters.dueWindow" allow-clear placeholder="到期窗口" style="width: 120px">
            <a-select-option :value="7">7 天内</a-select-option>
            <a-select-option :value="15">15 天内</a-select-option>
            <a-select-option :value="30">30 天内</a-select-option>
          </a-select>
        </a-space>

        <a-space wrap>
          <a-button @click="handleReset">重置</a-button>
          <a-button :loading="loading" type="primary" @click="handleSearch">查询</a-button>
          <a-button @click="handleExportCsv">导出 CSV</a-button>
          <a-button v-if="can('masterdata.manage')" @click="router.push('/equipment-setup')">
            期初导入
          </a-button>
        </a-space>
      </div>
    </a-card>

    <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
      <div class="flex flex-wrap items-center gap-2">
        <a-checkable-tag :checked="filters.status == null && !filters.riskLevel" @change="quickFilterStatus(undefined)">
          全部
        </a-checkable-tag>
        <a-checkable-tag :checked="filters.status === 20" @change="quickFilterStatus(20)">在库待启用</a-checkable-tag>
        <a-checkable-tag :checked="filters.status === 30" @change="quickFilterStatus(30)">在用</a-checkable-tag>
        <a-checkable-tag :checked="filters.status === 40" @change="quickFilterStatus(40)">维保中</a-checkable-tag>
        <a-checkable-tag :checked="filters.status === 50" @change="quickFilterStatus(50)">待报废</a-checkable-tag>
        <a-checkable-tag :checked="filters.status === 60" @change="quickFilterStatus(60)">已报废</a-checkable-tag>
        <a-checkable-tag :checked="filters.riskLevel === 'over'" @change="quickFilterRisk('over')">已超期</a-checkable-tag>
        <a-checkable-tag :checked="filters.riskLevel === 'soon'" @change="quickFilterRisk('soon')">到期预警</a-checkable-tag>
      </div>

      <a-space v-if="selectedRowKeys.length" size="small">
        <span class="text-xs text-muted-foreground">已选 {{ selectedRowKeys.length }} 台</span>
        <a-button size="small" type="primary" @click="openBatchModal('enable')">批量启用</a-button>
        <a-button size="small" @click="openBatchModal('transfer')">批量调拨</a-button>
        <a-button v-if="can('inspection.view')" size="small" @click="qrPrintOpen = true">
          批量打印二维码
        </a-button>
        <a-button size="small" type="link" @click="selectedRowKeys = []">清空</a-button>
      </a-space>
    </div>

    <a-card>
      <a-table
        :columns="columns"
        :data-source="items"
        :loading="loading"
        :row-selection="{
          selectedRowKeys,
          onChange: (keys: Array<number | string>) => { selectedRowKeys = keys.map(Number); },
        }"
        :pagination="{
          current: currentPage,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (t: number) => `共 ${t} 台`,
        }"
        :row-class-name="(r: EquipmentItemView) => (isHighRiskLevel(r.riskLevel) ? 'border-l-4 border-l-red-500' : '')"
        :scroll="{ x: 1120 }"
        row-key="id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; loadLedger(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'equipmentNo'">
            <a class="font-medium text-primary hover:underline" @click="openDetail(record as EquipmentItemView)">
              {{ record.equipmentNo }}
            </a>
            <div v-if="record.serialNo" class="text-xs text-muted-foreground">
              {{ record.serialNo }}
            </div>
          </template>

          <template v-else-if="column.key === 'locationName'">
            <span v-if="record.locationName">{{ record.locationName }}</span>
            <a-tag v-else color="default">在库未绑定</a-tag>
          </template>

          <template v-else-if="column.key === 'status'">
            <a-tag :color="EQUIPMENT_STATUS_META[record.status]?.color || 'default'">
              {{ EQUIPMENT_STATUS_META[record.status]?.label || record.status }}
            </a-tag>
            <a-tag v-if="record.inspectionHold" color="warning">整改暂停</a-tag>
          </template>

          <template v-else-if="column.key === 'daysToDue'">
            <span
              :class="
                formatDaysToDue(record.daysToDue).danger
                  ? 'font-semibold text-red-500'
                  : 'text-muted-foreground'
              "
            >
              {{ formatDaysToDue(record.daysToDue).text }}
            </span>
          </template>

          <template v-else-if="column.key === 'riskLevel'">
            <a-tag :color="RISK_TAG_META[record.riskLevel as RiskLevel]?.color || 'default'">
              {{ RISK_TAG_META[record.riskLevel as RiskLevel]?.label || record.riskLevel }}
            </a-tag>
          </template>

          <template v-else-if="column.key === 'actions'">
            <a-space size="small">
              <a-button size="small" type="link" @click="openDetail(record as EquipmentItemView)">
                履历
              </a-button>
              <a-button
                v-for="act in getVisibleEquipmentActions(record as EquipmentItemView, canAt).slice(0, 2)"
                :key="act"
                :danger="ACTION_META[act].danger"
                size="small"
                type="link"
                @click="openActionModal(act, record as EquipmentItemView)"
              >
                {{ ACTION_META[act].label }}
              </a-button>
              <a-dropdown
                v-if="getVisibleEquipmentActions(record as EquipmentItemView, canAt).length > 2"
              >
                <a-button size="small" type="link">更多</a-button>
                <template #overlay>
                  <a-menu>
                    <a-menu-item
                      v-for="act in getVisibleEquipmentActions(record as EquipmentItemView, canAt).slice(2)"
                      :key="act"
                      :danger="ACTION_META[act].danger"
                      @click="openActionModal(act, record as EquipmentItemView)"
                    >
                      {{ ACTION_META[act].label }}
                    </a-menu-item>
                  </a-menu>
                </template>
              </a-dropdown>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <EquipmentDetailDrawer
      ref="drawerRef"
      v-model:open="drawerOpen"
      :equipment-id="activeItemId"
      :regions="regions"
      @action="(act, item) => openActionModal(act, item)"
    />

    <a-modal
      v-model:open="actionModalOpen"
      :confirm-loading="acting"
      :ok-button-props="{ danger: ACTION_META[activeAction]?.danger }"
      :title="activeItem ? `${ACTION_META[activeAction]?.label} · ${activeItem.equipmentNo}` : '器材处置'"
      @ok="submitAction"
    >
      <a-alert
        v-if="activeAction === 'scrap'"
        class="mb-4"
        message="确认报废后器材将永久退出管理，清除部署点位且不可撤销。"
        show-icon
        type="error"
      />
      <a-alert
        v-else-if="activeAction === 'pendingScrap'"
        class="mb-4"
        message="报批报废将同步关闭该器材现有的检验/维保待办。"
        show-icon
        type="warning"
      />

      <a-form layout="vertical">
        <a-form-item
          v-if="activeAction === 'enable' || activeAction === 'transfer'"
          label="目标部署点位"
          required
        >
          <a-select
            v-model:value="actionForm.locationId"
            placeholder="请选择授权点位"
            show-search
            option-filter-prop="label"
          >
            <a-select-option
              v-for="loc in destinationLocationOptions"
              :key="loc.id"
              :label="`${loc.building} · ${loc.name}`"
              :value="loc.id"
            >
              {{ loc.building }} · {{ loc.name }}
            </a-select-option>
          </a-select>
        </a-form-item>

        <template v-if="activeAction === 'finishMaintenance'">
          <a-form-item label="维保类型">
            <a-select v-model:value="actionForm.maintenanceType">
              <a-select-option :value="1">定期维保</a-select-option>
              <a-select-option :value="2">充装/换药</a-select-option>
              <a-select-option :value="3">水压试验</a-select-option>
              <a-select-option :value="4">部件更换</a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="执行单位">
            <a-input v-model:value="actionForm.vendor" placeholder="选填，例如：维保服务商" />
          </a-form-item>
          <a-form-item label="维保费用（元）">
            <a-input-number v-model:value="actionForm.cost" :min="0" :precision="2" style="width: 100%" />
          </a-form-item>
        </template>

        <a-form-item
          :label="activeAction === 'pendingScrap' || activeAction === 'scrap' ? '报废原因' : '备注说明'"
          :required="activeAction === 'pendingScrap' || activeAction === 'scrap'"
        >
          <a-textarea
            v-model:value="actionForm.reason"
            :maxlength="300"
            :rows="3"
            placeholder="请输入原因或处置说明"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal
      v-model:open="batchModalOpen"
      :confirm-loading="batchActing"
      :title="`批量${ACTION_META[batchAction]?.label}（已选 ${selectedRowKeys.length} 台）`"
      @ok="submitBatchAction"
    >
      <a-form layout="vertical">
        <a-form-item label="统一目标部署点位" required>
          <a-select
            v-model:value="batchLocationId"
            placeholder="请选择授权点位"
            show-search
            option-filter-prop="label"
          >
            <a-select-option
              v-for="loc in destinationLocationOptions"
              :key="loc.id"
              :label="`${loc.building} · ${loc.name}`"
              :value="loc.id"
            >
              {{ loc.building }} · {{ loc.name }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="统一备注说明">
          <a-textarea v-model:value="batchReason" :maxlength="300" :rows="2" placeholder="选填" />
        </a-form-item>
      </a-form>
    </a-modal>

    <a-modal
      v-model:open="qrPrintOpen"
      :footer="null"
      title="批量打印器材二维码标签"
      width="780"
    >
      <div class="mb-3 flex items-center justify-between">
        <span class="text-xs text-muted-foreground">共 {{ selectedItems.length }} 枚标签，建议使用 A4 纵向打印</span>
        <a-button type="primary" @click="triggerQrPrint">打印标签页</a-button>
      </div>
      <div class="grid grid-cols-2 gap-3 sm:grid-cols-3">
        <div
          v-for="it in selectedItems"
          :key="it.id"
          class="flex flex-col items-center rounded border border-border p-3 text-center"
        >
          <img
            :alt="it.equipmentNo"
            :src="`/api/mobile-inspection/label?equipmentNo=${encodeURIComponent(it.equipmentNo)}`"
            class="mb-2 h-28 w-28 bg-white p-1"
          />
          <div class="text-sm font-semibold">{{ it.equipmentNo }}</div>
          <div class="text-xs text-muted-foreground">{{ it.modelName || '—' }}</div>
          <div class="text-xs text-muted-foreground">{{ it.locationName || '在库待启用' }}</div>
        </div>
      </div>
    </a-modal>
  </Page>
</template>
