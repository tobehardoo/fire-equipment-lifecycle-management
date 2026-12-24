<script lang="ts" setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute } from 'vue-router';

import { Page } from '@vben/common-ui';
import { message } from 'ant-design-vue';

import { useRole } from '@legacy-admin/hooks/useRole';

import {
  fetchScopedLedger,
  runAction,
  type EquipmentItemView,
} from '#/api/firesafety/equipment';
import {
  fetchScopedTodoCount,
  fetchScopedTodos,
  type TodoView,
} from '#/api/firesafety/inspection';
import {
  fetchMaintenanceRecordsPage,
  fetchMaintenanceSummary,
  MAINTENANCE_TYPE_LABELS,
  type MaintenanceRecordView,
} from '#/api/firesafety/maintenance';
import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';
import EquipmentDetailDrawer from '#/components/EquipmentDetailDrawer.vue';
import { downloadCsv } from '#/utils/csvExport';
import { findRegionByCode, getBuildingOptions, getFloorOptions } from '#/utils/spatial';
import { PRIORITY_TAG_META } from '#/views/firesafety/inspection/inspectionHelpers';

defineOptions({ name: 'MaintenanceWorkbenchView' });

type MaintenanceTab = 'inProgress' | 'records' | 'todo';

const route = useRoute();
const { can, canAt } = useRole();

const loading = ref(false);
const saving = ref(false);
const error = ref('');
const activeTab = ref<MaintenanceTab>('todo');

const regions = ref<RegionNode[]>([]);
const selectedBuilding = ref<string | undefined>(undefined);
const selectedFloor = ref<string | undefined>(undefined);
const keyword = ref('');
const maintenanceTypeFilter = ref<number | undefined>(undefined);

const currentPage = ref(1);
const pageSize = ref(10);
const total = ref(0);
let loadSeq = 0;

const todos = ref<TodoView[]>([]);
const inProgressItems = ref<EquipmentItemView[]>([]);
const records = ref<MaintenanceRecordView[]>([]);

const counts = reactive({
  inProgress: 0,
  recordCount: 0,
  todo: 0,
  totalCost: 0,
});

const drawerOpen = ref(false);
const activeItemId = ref<null | number>(null);

const actionOpen = ref(false);
const actionMode = ref<'finish' | 'start'>('start');
const actionItemId = ref<null | number>(null);
const actionItemNo = ref('');
const actionForm = reactive({
  cost: undefined as number | undefined,
  maintenanceType: 1,
  reason: '',
  vendor: '',
});

const routeRegionCode = computed(() => (route.meta.regionCode as string | undefined) ?? '');
const currentRegion = computed(() => findRegionByCode(regions.value, routeRegionCode.value));
const activeRegionId = computed(() => currentRegion.value?.id ?? null);
const buildingOptions = computed(() => getBuildingOptions(regions.value, routeRegionCode.value));
const floorOptions = computed(() => getFloorOptions(buildingOptions.value, selectedBuilding.value));

const todoColumns = [
  { dataIndex: 'equipmentNo', key: 'equipmentNo', title: '器材编号', width: 140 },
  { dataIndex: 'modelName', key: 'modelName', title: '器材型号', width: 160 },
  { dataIndex: 'locationName', key: 'locationName', title: '部署点位', width: 160 },
  { dataIndex: 'dueDate', key: 'dueDate', title: '截止日期', width: 120 },
  { key: 'priority', title: '优先级', width: 110 },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 140 },
];

const inProgressColumns = [
  { dataIndex: 'equipmentNo', key: 'equipmentNo', title: '器材编号', width: 140 },
  { dataIndex: 'modelName', key: 'modelName', title: '器材型号', width: 160 },
  { dataIndex: 'locationName', key: 'locationName', title: '部署点位', width: 160 },
  { dataIndex: 'nextMaintenanceAt', key: 'nextMaintenanceAt', title: '下次维保', width: 120 },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 140 },
];

const recordColumns = [
  { dataIndex: 'equipmentNo', key: 'equipmentNo', title: '器材编号', width: 140 },
  { dataIndex: 'modelName', key: 'modelName', title: '器材型号', width: 150 },
  { dataIndex: 'locationName', key: 'locationName', title: '部署点位', width: 150 },
  { key: 'maintenanceType', title: '维保类型', width: 100 },
  { dataIndex: 'vendor', key: 'vendor', title: '执行单位', width: 150 },
  { align: 'right' as const, key: 'cost', title: '费用（元）', width: 110 },
  { dataIndex: 'performedAt', key: 'performedAt', title: '维保时间', width: 165 },
  { dataIndex: 'nextDueAt', key: 'nextDueAt', title: '下次到期', width: 115 },
];

async function refreshSummary() {
  const spatial = {
    building: selectedBuilding.value ?? null,
    floor: selectedFloor.value ?? null,
    regionId: activeRegionId.value,
  };
  const [todoRes, inProgRes, recSummary] = await Promise.all([
    can('todo.view') ? fetchScopedTodoCount({ ...spatial, todoType: 'MAINTENANCE' }).catch(() => 0) : Promise.resolve(0),
    can('equipment.view')
      ? fetchScopedLedger({ ...spatial, current: 1, size: 1, status: 40 }).then((r) => r.total ?? 0).catch(() => 0)
      : Promise.resolve(0),
    can('equipment.view')
      ? fetchMaintenanceSummary({
          ...spatial,
          keyword: keyword.value.trim() || undefined,
          maintenanceType: maintenanceTypeFilter.value ?? null,
        }).catch(() => ({ recordCount: 0, totalCost: 0 }))
      : Promise.resolve({ recordCount: 0, totalCost: 0 }),
  ]);
  counts.todo = todoRes;
  counts.inProgress = inProgRes;
  counts.recordCount = recSummary.recordCount ?? 0;
  counts.totalCost = Number(recSummary.totalCost ?? 0);
}

async function loadTab(page = currentPage.value) {
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    if (!regions.value.length) {
      regions.value = await fetchSpatialTree(false).catch(() => [] as RegionNode[]);
    }
    const spatial = {
      building: selectedBuilding.value ?? null,
      floor: selectedFloor.value ?? null,
      regionId: activeRegionId.value,
    };

    if (activeTab.value === 'todo' && can('todo.view')) {
      const res = await fetchScopedTodos({
        ...spatial,
        current: page,
        size: pageSize.value,
        status: 0,
        todoType: 'MAINTENANCE',
      });
      if (seq !== loadSeq) return;
      todos.value = res.records ?? [];
      total.value = res.total ?? 0;
      currentPage.value = res.current ?? page;
    } else if (activeTab.value === 'inProgress' && can('equipment.view')) {
      const res = await fetchScopedLedger({
        ...spatial,
        current: page,
        keyword: keyword.value.trim() || undefined,
        size: pageSize.value,
        status: 40,
      });
      if (seq !== loadSeq) return;
      inProgressItems.value = res.records ?? [];
      total.value = res.total ?? 0;
      currentPage.value = res.current ?? page;
    } else if (activeTab.value === 'records' && can('equipment.view')) {
      const res = await fetchMaintenanceRecordsPage({
        ...spatial,
        current: page,
        keyword: keyword.value.trim() || undefined,
        maintenanceType: maintenanceTypeFilter.value ?? null,
        size: pageSize.value,
      });
      if (seq !== loadSeq) return;
      records.value = res.records ?? [];
      total.value = res.total ?? 0;
      currentPage.value = res.current ?? page;
    } else {
      total.value = 0;
    }
    await refreshSummary();
  } catch (cause) {
    if (seq === loadSeq) {
      error.value = cause instanceof Error ? cause.message : '加载维保数据失败';
    }
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

function switchTab(tab: MaintenanceTab) {
  activeTab.value = tab;
  currentPage.value = 1;
  void loadTab(1);
}

function openStartModal(todo: TodoView) {
  actionMode.value = 'start';
  actionItemId.value = todo.itemId;
  actionItemNo.value = todo.equipmentNo || `#${todo.itemId}`;
  actionForm.reason = '';
  actionOpen.value = true;
}

function openFinishModal(item: EquipmentItemView) {
  actionMode.value = 'finish';
  actionItemId.value = item.id;
  actionItemNo.value = item.equipmentNo;
  actionForm.maintenanceType = 1;
  actionForm.vendor = '';
  actionForm.cost = undefined;
  actionForm.reason = '';
  actionOpen.value = true;
}

async function submitMaintenanceAction() {
  if (!actionItemId.value) return;
  saving.value = true;
  try {
    if (actionMode.value === 'start') {
      await runAction(actionItemId.value, 'startMaintenance', {
        reason: actionForm.reason.trim() || undefined,
      });
      message.success('已送往维保');
    } else {
      await runAction(actionItemId.value, 'finishMaintenance', {
        cost: actionForm.cost,
        maintenanceType: actionForm.maintenanceType,
        vendor: actionForm.vendor.trim() || undefined,
      });
      message.success('已完成维保并恢复可用');
    }
    actionOpen.value = false;
    await loadTab(currentPage.value);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '操作失败');
  } finally {
    saving.value = false;
  }
}

function openDetail(itemId: number) {
  activeItemId.value = itemId;
  drawerOpen.value = true;
}

function exportRecordsCsv() {
  if (!records.value.length) {
    message.info('当前页无维保记录可导出');
    return;
  }
  downloadCsv(
    `维保记录_${new Date().toISOString().slice(0, 10)}.csv`,
    ['器材编号', '型号', '部署点位', '维保类型', '执行单位', '费用(元)', '维保时间', '下次到期'],
    records.value.map((r) => [
      r.equipmentNo,
      r.modelName ?? '',
      r.locationName ?? '',
      MAINTENANCE_TYPE_LABELS[r.maintenanceType] ?? String(r.maintenanceType),
      r.vendor ?? '',
      r.cost != null ? Number(r.cost).toFixed(2) : '',
      r.performedAt?.replace('T', ' ').slice(0, 16) ?? '',
      r.nextDueAt ?? '',
    ]),
  );
}

watch(selectedBuilding, () => {
  selectedFloor.value = undefined;
  void loadTab(1);
});

watch(selectedFloor, () => {
  void loadTab(1);
});

watch(routeRegionCode, () => {
  selectedBuilding.value = undefined;
  selectedFloor.value = undefined;
  void loadTab(1);
});

onMounted(() => {
  if (!can('todo.view') && can('equipment.view')) {
    activeTab.value = 'inProgress';
  }
  void loadTab(1);
});
</script>

<template>
  <Page
    :description="
      currentRegion
        ? `${currentRegion.name} · 维保待办、维保中器材与历史维保费用台账`
        : '维保待办、维保中器材与历史维保费用台账'
    "
    auto-content-height
    title="维保管理"
  >
    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" @close="error = ''" />

    <div class="mb-4 grid grid-cols-1 gap-3 md:grid-cols-3">
      <a-card
        :class="{ 'border-primary': activeTab === 'todo' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchTab('todo')"
      >
        <div class="text-xs text-muted-foreground">① 待维保待办</div>
        <div class="mt-1 text-2xl font-semibold text-amber-500">{{ counts.todo }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeTab === 'inProgress' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchTab('inProgress')"
      >
        <div class="text-xs text-muted-foreground">② 维保中器材</div>
        <div class="mt-1 text-2xl font-semibold text-blue-500">{{ counts.inProgress }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeTab === 'records' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchTab('records')"
      >
        <div class="text-xs text-muted-foreground">③ 历史维保记录与费用</div>
        <div class="mt-1 flex items-baseline gap-2">
          <span class="text-2xl font-semibold text-emerald-500">{{ counts.recordCount }} 次</span>
          <span class="text-xs text-muted-foreground">累计 ¥{{ counts.totalCost.toFixed(2) }}</span>
        </div>
      </a-card>
    </div>

    <a-card class="mb-4" size="small">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <a-space wrap>
          <a-tag v-if="currentRegion" color="blue">片区：{{ currentRegion.name }}</a-tag>
          <a-select v-model:value="selectedBuilding" allow-clear placeholder="筛选楼栋" style="width: 140px">
            <a-select-option v-for="b in buildingOptions" :key="b.value" :value="b.value">{{ b.label }}</a-select-option>
          </a-select>
          <a-select
            v-model:value="selectedFloor"
            :disabled="!selectedBuilding"
            allow-clear
            placeholder="筛选楼层"
            style="width: 120px"
          >
            <a-select-option v-for="f in floorOptions" :key="f.value" :value="f.value">{{ f.label }}</a-select-option>
          </a-select>
          <template v-if="activeTab !== 'todo'">
            <a-input
              v-model:value="keyword"
              allow-clear
              placeholder="器材编号 / 型号 / 执行方"
              style="width: 200px"
              @press-enter="loadTab(1)"
            />
          </template>
          <template v-if="activeTab === 'records'">
            <a-select
              v-model:value="maintenanceTypeFilter"
              allow-clear
              placeholder="维保类型"
              style="width: 120px"
              @change="loadTab(1)"
            >
              <a-select-option v-for="(label, val) in MAINTENANCE_TYPE_LABELS" :key="val" :value="Number(val)">
                {{ label }}
              </a-select-option>
            </a-select>
          </template>
        </a-space>
        <a-space>
          <a-button v-if="activeTab === 'records'" @click="exportRecordsCsv">导出 CSV</a-button>
          <a-button :loading="loading" type="primary" @click="loadTab(1)">查询</a-button>
        </a-space>
      </div>
    </a-card>

    <a-card>
      <a-table
        v-if="activeTab === 'todo'"
        :columns="todoColumns"
        :data-source="todos"
        :loading="loading"
        :pagination="{ current: currentPage, pageSize, total, showSizeChanger: true }"
        row-key="id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; loadTab(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'equipmentNo'">
            <a-button size="small" type="link" @click="openDetail(record.itemId)">{{ record.equipmentNo }}</a-button>
          </template>
          <template v-else-if="column.key === 'priority'">
            <a-tag :color="PRIORITY_TAG_META[record.priority]?.color || 'default'">
              {{ PRIORITY_TAG_META[record.priority]?.label || record.priority }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-button
              v-if="canAt('equipment.dispose', record.locationId ?? null)"
              size="small"
              type="primary"
              @click="openStartModal(record as TodoView)"
            >
              送维保
            </a-button>
          </template>
        </template>
      </a-table>

      <a-table
        v-else-if="activeTab === 'inProgress'"
        :columns="inProgressColumns"
        :data-source="inProgressItems"
        :loading="loading"
        :pagination="{ current: currentPage, pageSize, total, showSizeChanger: true }"
        row-key="id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; loadTab(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'equipmentNo'">
            <a-button size="small" type="link" @click="openDetail(record.id)">{{ record.equipmentNo }}</a-button>
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-button
              v-if="canAt('equipment.dispose', record.locationId ?? null)"
              size="small"
              type="primary"
              @click="openFinishModal(record as EquipmentItemView)"
            >
              维保完工
            </a-button>
          </template>
        </template>
      </a-table>

      <a-table
        v-else
        :columns="recordColumns"
        :data-source="records"
        :loading="loading"
        :pagination="{ current: currentPage, pageSize, total, showSizeChanger: true }"
        :scroll="{ x: 1000 }"
        row-key="id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; loadTab(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'equipmentNo'">
            <a-button size="small" type="link" @click="openDetail(record.itemId)">{{ record.equipmentNo }}</a-button>
          </template>
          <template v-else-if="column.key === 'maintenanceType'">
            <a-tag color="blue">{{ MAINTENANCE_TYPE_LABELS[record.maintenanceType] || record.maintenanceType }}</a-tag>
          </template>
          <template v-else-if="column.key === 'cost'">
            {{ record.cost != null ? `¥${Number(record.cost).toFixed(2)}` : '—' }}
          </template>
          <template v-else-if="column.key === 'performedAt'">
            {{ record.performedAt?.replace('T', ' ').slice(0, 16) || '—' }}
          </template>
        </template>
      </a-table>
    </a-card>

    <EquipmentDetailDrawer v-model:open="drawerOpen" :equipment-id="activeItemId" :regions="regions" />

    <a-modal
      v-model:open="actionOpen"
      :confirm-loading="saving"
      :title="`${actionMode === 'start' ? '送往维保' : '登记维保完工'} · ${actionItemNo}`"
      @ok="submitMaintenanceAction"
    >
      <a-form layout="vertical">
        <template v-if="actionMode === 'finish'">
          <a-form-item label="维保类型" required>
            <a-select v-model:value="actionForm.maintenanceType">
              <a-select-option v-for="(label, val) in MAINTENANCE_TYPE_LABELS" :key="val" :value="Number(val)">
                {{ label }}
              </a-select-option>
            </a-select>
          </a-form-item>
          <a-form-item label="执行单位">
            <a-input v-model:value="actionForm.vendor" :maxlength="100" placeholder="例如：安盾消防维保公司" />
          </a-form-item>
          <a-form-item label="维保费用（元）">
            <a-input-number v-model:value="actionForm.cost" :min="0" :precision="2" style="width: 100%" />
          </a-form-item>
        </template>
        <a-form-item v-if="actionMode === 'start'" label="备注说明">
          <a-textarea v-model:value="actionForm.reason" :maxlength="300" :rows="3" placeholder="请输入送维保原因" />
        </a-form-item>
      </a-form>
    </a-modal>
  </Page>
</template>
