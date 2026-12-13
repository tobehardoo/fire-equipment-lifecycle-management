<script lang="ts" setup>
import { computed, ref, watch } from 'vue';
import { useRouter } from 'vue-router';

import { useRole } from '@legacy-admin/hooks/useRole';

import {
  fetchDetail,
  type EquipmentAction,
  type EquipmentDetail,
  type EquipmentItemView,
} from '#/api/firesafety/equipment';
import type { RegionNode } from '#/api/firesafety/spatial';
import { findRegionByLocationId } from '#/utils/spatial';
import {
  ACTION_META,
  EQUIPMENT_STATUS_META,
  formatDaysToDue,
  getVisibleEquipmentActions,
  RISK_TAG_META,
} from '#/views/firesafety/equipment/equipmentHelpers';

const props = withDefaults(
  defineProps<{
    allowActions?: boolean;
    equipmentId: null | number;
    open: boolean;
    regions?: RegionNode[];
    showGoToRegion?: boolean;
  }>(),
  {
    allowActions: true,
    regions: () => [],
    showGoToRegion: false,
  },
);

const emit = defineEmits<{
  action: [action: EquipmentAction, item: EquipmentItemView];
  'update:open': [value: boolean];
}>();

const router = useRouter();
const { can, canAt } = useRole();

const loading = ref(false);
const error = ref('');
const detail = ref<EquipmentDetail | null>(null);
const showQr = ref(false);
const qrFailed = ref(false);
let loadSeq = 0;

const EVENT_LABELS: Record<string, string> = {
  CREATED: '入库建档',
  ENABLED: '启用上岗',
  INSPECTED: '执行巡检',
  MAINTENANCE_FINISH: '完成维保',
  MAINTENANCE_START: '送往维保',
  PENDING_SCRAP: '报批报废',
  REMEDIATION_ASSIGNED: '分派整改',
  REMEDIATION_CLOSED: '整改复核通过',
  REMEDIATION_REFERRED_SCRAP: '整改转报批报废',
  REMEDIATION_REJECTED: '整改复核退回',
  REMEDIATION_REPORTED: '巡检异常登记整改',
  REMEDIATION_WORKED: '提交整改处置',
  SCRAPPED: '确认报废',
  TRANSFERRED: '调拨变更点位',
};

const resolvedRegion = computed(() => {
  const locId = detail.value?.item.locationId;
  return findRegionByLocationId(props.regions, locId);
});

const visibleActions = computed(() => {
  if (!props.allowActions || !detail.value) return [];
  return getVisibleEquipmentActions(detail.value.item, canAt);
});

const dueInfo = computed(() => formatDaysToDue(detail.value?.item.daysToDue));

async function loadDetail(id: number) {
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    const res = await fetchDetail(id);
    if (seq !== loadSeq) return;
    detail.value = res;
  } catch (cause) {
    if (seq !== loadSeq) return;
    error.value = cause instanceof Error ? cause.message : '加载器材详情失败';
    detail.value = null;
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

watch(
  () => [props.open, props.equipmentId] as const,
  ([isOpen, id]) => {
    if (isOpen && id != null) {
      showQr.value = false;
      qrFailed.value = false;
      void loadDetail(id);
    } else if (!isOpen) {
      detail.value = null;
      error.value = '';
    }
  },
  { immediate: true },
);

function reload() {
  if (props.equipmentId != null) {
    void loadDetail(props.equipmentId);
  }
}

defineExpose({ reload });

function closeDrawer() {
  emit('update:open', false);
}

function goMobileInspection() {
  if (!detail.value) return;
  closeDrawer();
  void router.push({
    path: '/mobile-inspection',
    query: { equipmentNo: detail.value.item.equipmentNo },
  });
}

function goInspectionWorkbench() {
  if (!detail.value) return;
  const region = resolvedRegion.value;
  const path = region ? `/region/${region.code}/inspection` : '/inspection-workbench';
  closeDrawer();
  void router.push({
    path,
    query: { itemId: String(detail.value.item.id), stage: 'remediation' },
  });
}

function goRegionLedger() {
  if (!detail.value) return;
  closeDrawer();
  void router.push({
    path: resolvedRegion.value ? `/region/${resolvedRegion.value.code}/equipment` : '/equipment',
    query: { keyword: detail.value.item.equipmentNo },
  });
}

function formatDateTime(value?: null | string): string {
  if (!value) return '—';
  return value.replace('T', ' ').slice(0, 16);
}
</script>

<template>
  <a-drawer
    :open="open"
    :title="detail ? `${detail.item.equipmentNo} · 器材履历` : '器材详情与履历'"
    width="560"
    @close="closeDrawer"
  >
    <a-spin :spinning="loading">
      <a-alert v-if="error" :message="error" class="mb-4" show-icon type="error">
        <template #action>
          <a-button size="small" @click="equipmentId != null && loadDetail(equipmentId)">
            重试
          </a-button>
        </template>
      </a-alert>

      <template v-if="detail">
        <a-alert
          v-if="detail.item.inspectionHold"
          class="mb-4"
          message="存在未闭环巡检整改，该器材当前暂停计入可用台数"
          show-icon
          type="warning"
        >
          <template #action>
            <a-button
              v-if="can('remediation.view')"
              size="small"
              type="link"
              @click="goInspectionWorkbench"
            >
              前往整改
            </a-button>
          </template>
        </a-alert>

        <div class="mb-4 flex flex-wrap items-center justify-between gap-2">
          <a-space wrap>
            <a-tag :color="EQUIPMENT_STATUS_META[detail.item.status]?.color || 'default'">
              {{ EQUIPMENT_STATUS_META[detail.item.status]?.label || detail.item.status }}
            </a-tag>
            <a-tag :color="RISK_TAG_META[detail.item.riskLevel]?.color || 'default'">
              {{ RISK_TAG_META[detail.item.riskLevel]?.label || detail.item.riskLevel }}
            </a-tag>
            <span class="text-xs" :class="dueInfo.danger ? 'font-semibold text-red-500' : 'text-muted-foreground'">
              {{ dueInfo.text }}
            </span>
          </a-space>
          <a-space size="small">
            <a-button v-if="can('inspection.view')" size="small" @click="showQr = !showQr; qrFailed = false">
              {{ showQr ? '收起二维码' : '查看二维码' }}
            </a-button>
            <a-button
              v-if="can('inspection.view') || can('inspection.submit')"
              size="small"
              @click="goMobileInspection"
            >
              扫码巡检
            </a-button>
            <a-button
              v-if="showGoToRegion"
              size="small"
              type="primary"
              @click="goRegionLedger"
            >
              {{ resolvedRegion ? `前往${resolvedRegion.name}台账` : '前往全局台账' }}
            </a-button>
          </a-space>
        </div>

        <div v-if="showQr && can('inspection.view')" class="mb-4 flex items-center gap-4 rounded-lg border border-border p-3">
          <img
            v-if="!qrFailed"
            :alt="detail.item.equipmentNo"
            :src="`/api/mobile-inspection/label?equipmentNo=${encodeURIComponent(detail.item.equipmentNo)}`"
            class="h-24 w-24 rounded bg-white p-1"
            @error="qrFailed = true"
          />
          <div v-else class="flex h-24 w-24 items-center justify-center rounded border border-dashed border-border text-xs text-muted-foreground">
            标签加载失败
          </div>
          <div class="text-xs text-muted-foreground">
            <div class="mb-1 font-medium text-foreground">器材标签二维码</div>
            <div>编号：{{ detail.item.equipmentNo }}</div>
            <a
              v-if="!qrFailed"
              :download="`${detail.item.equipmentNo}.png`"
              :href="`/api/mobile-inspection/label?equipmentNo=${encodeURIComponent(detail.item.equipmentNo)}`"
              class="text-primary underline"
            >
              下载 PNG 标签
            </a>
          </div>
        </div>

        <a-descriptions :column="2" bordered class="mb-4" size="small">
          <a-descriptions-item label="器材编号">{{ detail.item.equipmentNo }}</a-descriptions-item>
          <a-descriptions-item label="出厂序列号">{{ detail.item.serialNo || '—' }}</a-descriptions-item>
          <a-descriptions-item label="器材型号">
            {{ detail.model?.name || detail.item.modelName || '—' }}
          </a-descriptions-item>
          <a-descriptions-item label="规格型号">
            {{ detail.model?.specification || '—' }}
          </a-descriptions-item>
          <a-descriptions-item label="所属片区">
            {{ resolvedRegion?.name || '未归属片区' }}
          </a-descriptions-item>
          <a-descriptions-item label="周期与年限">
            检 {{ detail.model?.inspectionCycleDays ?? '—' }} 天 / 维 {{ detail.model?.maintenanceCycleDays ?? '—' }} 天 / {{ detail.model?.serviceLifeYears ?? '—' }} 年
          </a-descriptions-item>
          <a-descriptions-item :span="2" label="部署点位">
            {{
              detail.location
                ? `${detail.location.building ? detail.location.building + ' · ' : ''}${detail.location.name}`
                : detail.item.locationName || '在库未绑定点位'
            }}
          </a-descriptions-item>
          <a-descriptions-item label="生产日期">{{ detail.item.producedAt || '—' }}</a-descriptions-item>
          <a-descriptions-item label="启用日期">{{ detail.item.enabledAt || '—' }}</a-descriptions-item>
          <a-descriptions-item label="上次检验">{{ formatDateTime(detail.item.lastInspectionAt) }}</a-descriptions-item>
          <a-descriptions-item label="下次检验">{{ detail.item.nextInspectionAt || '—' }}</a-descriptions-item>
          <a-descriptions-item label="上次维保">{{ formatDateTime(detail.item.lastMaintenanceAt) }}</a-descriptions-item>
          <a-descriptions-item label="下次维保">{{ detail.item.nextMaintenanceAt || '—' }}</a-descriptions-item>
          <a-descriptions-item :span="2" label="报废到期">{{ detail.item.expireAt || '—' }}</a-descriptions-item>
          <a-descriptions-item v-if="detail.item.remark" :span="2" label="备注">
            {{ detail.item.remark }}
          </a-descriptions-item>
        </a-descriptions>

        <div v-if="visibleActions.length" class="mb-5 rounded-lg border border-border p-3">
          <div class="mb-2 text-xs font-medium text-muted-foreground">可执行生命周期处置</div>
          <a-space wrap>
            <a-button
              v-for="act in visibleActions"
              :key="act"
              :danger="ACTION_META[act].danger"
              :type="act === 'enable' ? 'primary' : 'default'"
              size="small"
              @click="emit('action', act, detail.item)"
            >
              {{ ACTION_META[act].label }}
            </a-button>
          </a-space>
        </div>

        <div class="mb-2 text-sm font-medium">生命周期履历（{{ detail.events.length }}）</div>
        <a-empty v-if="!detail.events.length" description="暂无履历事件" />
        <a-timeline v-else class="mt-3">
          <a-timeline-item v-for="ev in detail.events" :key="ev.id">
            <div class="flex items-center justify-between gap-2 text-sm">
              <span class="font-medium">{{ EVENT_LABELS[ev.eventType] || ev.eventType }}</span>
              <span class="text-xs text-muted-foreground">{{ formatDateTime(ev.occurredAt) }}</span>
            </div>
            <div v-if="ev.detail" class="mt-0.5 text-xs text-muted-foreground">
              {{ ev.detail }}
            </div>
          </a-timeline-item>
        </a-timeline>
      </template>
    </a-spin>
  </a-drawer>
</template>
