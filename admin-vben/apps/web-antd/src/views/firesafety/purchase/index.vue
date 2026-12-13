<script lang="ts" setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute } from 'vue-router';

import { Page } from '@vben/common-ui';
import { message, Modal } from 'ant-design-vue';

import { loadOptions, type Option } from '@legacy-admin/api/equipment';
import { useRole } from '@legacy-admin/hooks/useRole';

import {
  approveRequest,
  cancelPurchaseOrder,
  convertRequest,
  createRequest,
  deletePurchaseRequest,
  fetchOrderLines,
  fetchOrderReceipts,
  fetchOrders,
  fetchRequests,
  fetchSuppliers,
  receiveOrder,
  rejectRequest,
  REQUEST_REASON_LABELS,
  updateOrderSupplier,
  updatePurchaseRequest,
  withdrawPurchaseRequest,
  type OrderLine,
  type OrderReceiptRecord,
  type PurchaseOrder,
  type PurchaseRequestView,
  type Supplier,
} from '#/api/firesafety/purchase';
import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';

defineOptions({ name: 'PurchaseWorkflowView' });

type StageKey = 'all' | 'pending' | 'approved' | 'purchasing' | 'received';

const route = useRoute();
const { can, canAt } = useRole();

const loading = ref(false);
const saving = ref(false);
const activeStage = ref<StageKey>('all');
const keyword = ref('');
const selectedBuilding = ref<string | undefined>(undefined);
const selectedFloor = ref<string | undefined>(undefined);

const regions = ref<RegionNode[]>([]);
const models = ref<Option[]>([]);
const locations = ref<Option[]>([]);
const suppliers = ref<Supplier[]>([]);

const requests = ref<PurchaseRequestView[]>([]);
const orders = ref<PurchaseOrder[]>([]);

// 新建/编辑申请弹窗
const formOpen = ref(false);
const editingRequestId = ref<null | number>(null);
const formDraft = reactive({
  modelId: undefined as number | undefined,
  quantity: 1,
  reason: 1,
  remark: '',
  targetLocationId: undefined as number | undefined,
});

// 右侧全链路抽屉
const drawerOpen = ref(false);
const activeRowId = ref<null | number>(null);
const activeOrderLines = ref<OrderLine[]>([]);
const activeReceipts = ref<OrderReceiptRecord[]>([]);
const rejectReason = ref('');
const supplierDraftId = ref<number | undefined>(undefined);
const receiveDraft = reactive({
  acceptedQuantity: 1,
  producedAt: new Date().toISOString().slice(0, 10),
  rejectedQuantity: 0,
  rejectionReason: '',
});

const currentRegionCode = computed(() => (route.meta.regionCode as string | undefined) ?? '');
const currentRegion = computed(() =>
  regions.value.find((r) => r.code === currentRegionCode.value),
);

const buildingOptions = computed(() => {
  const list = currentRegion.value
    ? currentRegion.value.buildings
    : regions.value.flatMap((r) => r.buildings);
  return list.map((b) => ({ floors: b.floors, label: b.name, locations: b.locations, value: b.name }));
});

const floorOptions = computed(() => {
  if (!selectedBuilding.value) return [];
  const b = buildingOptions.value.find((item) => item.value === selectedBuilding.value);
  return (b?.floors ?? []).map((f) => ({ label: f, value: f }));
});

const scopedLocationIds = computed<null | Set<number>>(() => {
  if (!currentRegion.value && !selectedBuilding.value && !selectedFloor.value) return null;
  const bList = currentRegion.value
    ? currentRegion.value.buildings
    : regions.value.flatMap((r) => r.buildings);
  const ids = new Set<number>();
  for (const b of bList) {
    if (selectedBuilding.value && b.name !== selectedBuilding.value) continue;
    for (const loc of b.locations) {
      if (selectedFloor.value && loc.floor !== selectedFloor.value) continue;
      ids.add(loc.id);
    }
  }
  return ids;
});

const orderByRequestId = computed(() => {
  const map = new Map<number, PurchaseOrder>();
  for (const o of orders.value) {
    if (o.requestId != null && o.status !== 50) {
      map.set(o.requestId, o);
    }
  }
  return map;
});

const supplierNameMap = computed(() => new Map(suppliers.value.map((s) => [s.id, s.name])));

interface UnifiedRow {
  locationName: string;
  modelName: string;
  order?: PurchaseOrder;
  request: PurchaseRequestView;
  stage: Exclude<StageKey, 'all'> | 'rejected';
  stepIndex: number;
}

const allRows = computed<UnifiedRow[]>(() => {
  return requests.value
    .filter((req) => {
      if (scopedLocationIds.value && req.targetLocationId != null) {
        if (!scopedLocationIds.value.has(req.targetLocationId)) return false;
      }
      return true;
    })
    .map((req) => {
      const order = orderByRequestId.value.get(req.id);
      let stage: UnifiedRow['stage'] = 'pending';
      let stepIndex = 0;
      if (req.status === 30) {
        stage = 'rejected';
        stepIndex = 1;
      } else if (req.status === 20) {
        stage = 'approved';
        stepIndex = 2;
      } else if (req.status === 40 && order?.status === 40) {
        stage = 'received';
        stepIndex = 3;
      } else if (req.status === 40) {
        stage = 'purchasing';
        stepIndex = 2;
      }
      return {
        locationName: req.locationName || '未指定点位',
        modelName: req.modelName || `型号#${req.modelId}`,
        order,
        request: req,
        stage,
        stepIndex,
      };
    });
});

const stageCounts = computed(() => ({
  all: allRows.value.length,
  approved: allRows.value.filter((r) => r.stage === 'approved').length,
  pending: allRows.value.filter((r) => r.stage === 'pending' || r.stage === 'rejected').length,
  purchasing: allRows.value.filter((r) => r.stage === 'purchasing').length,
  received: allRows.value.filter((r) => r.stage === 'received').length,
}));

const filteredRows = computed(() => {
  const q = keyword.value.trim().toLowerCase();
  return allRows.value.filter((row) => {
    if (activeStage.value === 'pending' && row.stage !== 'pending' && row.stage !== 'rejected') return false;
    if (activeStage.value === 'approved' && row.stage !== 'approved') return false;
    if (activeStage.value === 'purchasing' && row.stage !== 'purchasing') return false;
    if (activeStage.value === 'received' && row.stage !== 'received') return false;
    if (q) {
      const hay = `${row.request.requestNo} ${row.order?.orderNumber ?? ''} ${row.modelName} ${row.locationName}`.toLowerCase();
      if (!hay.includes(q)) return false;
    }
    return true;
  });
});

const activeRow = computed(() =>
  activeRowId.value == null ? null : allRows.value.find((r) => r.request.id === activeRowId.value) ?? null,
);

const totalInbound = computed(() =>
  activeOrderLines.value.reduce((sum, l) => sum + (l.inboundQuantity ?? 0), 0),
);
const totalOrdered = computed(() =>
  activeOrderLines.value.reduce((sum, l) => sum + l.quantity, 0),
);
const remainingToReceive = computed(() => Math.max(0, totalOrdered.value - totalInbound.value));

const columns = [
  { key: 'requestNo', title: '申请单号 / 采购单号', width: 200 },
  { key: 'model', title: '器材型号与数量', width: 200 },
  { dataIndex: 'locationName', key: 'location', title: '目标点位', width: 160 },
  { key: 'stage', title: '流程进度', width: 140 },
  { key: 'applicant', title: '申请人 / 创建时间', width: 170 },
  { key: 'actions', title: '操作', width: 200 },
];

const stageTagMeta: Record<UnifiedRow['stage'], { color: string; text: string }> = {
  approved: { color: 'blue', text: '② 已批准待转单' },
  pending: { color: 'gold', text: '① 待审批' },
  purchasing: { color: 'cyan', text: '③ 采购中待入库' },
  received: { color: 'green', text: '④ 已全部入库' },
  rejected: { color: 'red', text: '已驳回（可修改重提）' },
};

async function refresh() {
  loading.value = true;
  try {
    const [tree, opts, sups, reqPage, orderPage] = await Promise.all([
      fetchSpatialTree(false).catch(() => [] as RegionNode[]),
      loadOptions().catch(() => ({ locations: [], models: [] })),
      fetchSuppliers().catch(() => ({ records: [] as Supplier[] })),
      can('request.view') ? fetchRequests({ current: 1, size: 100 }) : Promise.resolve({ records: [] }),
      can('order.view') ? fetchOrders({ current: 1, size: 100, status: null }) : Promise.resolve({ records: [] }),
    ]);
    regions.value = tree;
    models.value = opts.models;
    locations.value = opts.locations;
    suppliers.value = sups.records;
    requests.value = reqPage.records;
    orders.value = orderPage.records;
    if (activeRow.value?.order) {
      await loadOrderDetail(activeRow.value.order.id);
    }
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '加载采购流程数据失败');
  } finally {
    loading.value = false;
  }
}

async function loadOrderDetail(orderId: number) {
  try {
    const [lines, receipts] = await Promise.all([
      fetchOrderLines(orderId),
      fetchOrderReceipts(orderId, 1),
    ]);
    activeOrderLines.value = lines;
    activeReceipts.value = receipts.records;
    const remain = lines.reduce((sum, l) => sum + Math.max(0, l.quantity - (l.inboundQuantity ?? 0)), 0);
    receiveDraft.acceptedQuantity = Math.max(1, remain);
  } catch {
    activeOrderLines.value = [];
    activeReceipts.value = [];
  }
}

async function openDetail(row: UnifiedRow) {
  activeRowId.value = row.request.id;
  rejectReason.value = '';
  supplierDraftId.value = row.order?.supplierId ?? suppliers.value[0]?.id;
  activeOrderLines.value = [];
  activeReceipts.value = [];
  drawerOpen.value = true;
  if (row.order) {
    await loadOrderDetail(row.order.id);
  }
}

function openCreateModal() {
  editingRequestId.value = null;
  const firstScopedLoc = scopedLocationIds.value
    ? locations.value.find((l) => scopedLocationIds.value!.has(l.id))
    : locations.value[0];
  Object.assign(formDraft, {
    modelId: models.value[0]?.id,
    quantity: 2,
    reason: 1,
    remark: '',
    targetLocationId: firstScopedLoc?.id ?? locations.value[0]?.id,
  });
  formOpen.value = true;
}

function openEditModal(req: PurchaseRequestView) {
  editingRequestId.value = req.id;
  Object.assign(formDraft, {
    modelId: req.modelId,
    quantity: req.quantity,
    reason: req.reason ?? 1,
    remark: req.remark ?? '',
    targetLocationId: req.targetLocationId ?? undefined,
  });
  formOpen.value = true;
}

async function submitForm() {
  if (!formDraft.modelId || !formDraft.targetLocationId) {
    message.warning('请选择器材型号和目标点位');
    return;
  }
  saving.value = true;
  try {
    const payload = {
      modelId: formDraft.modelId,
      quantity: formDraft.quantity,
      reason: formDraft.reason,
      remark: formDraft.remark.trim() || undefined,
      targetLocationId: formDraft.targetLocationId,
    };
    if (editingRequestId.value == null) {
      await createRequest(payload);
      message.success('采购申请已发起，进入待审批');
    } else {
      await updatePurchaseRequest(editingRequestId.value, payload);
      message.success('采购申请已更新（已驳回单据自动重提为待审批）');
    }
    formOpen.value = false;
    await refresh();
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '提交失败');
  } finally {
    saving.value = false;
  }
}

async function handleApprove(req: PurchaseRequestView) {
  saving.value = true;
  try {
    await approveRequest(req.id);
    message.success('已批准，请继续选择供应商转采购单');
    await refresh();
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '批准失败');
  } finally {
    saving.value = false;
  }
}

async function handleReject(req: PurchaseRequestView) {
  if (!rejectReason.value.trim()) {
    message.warning('请填写驳回原因');
    return;
  }
  saving.value = true;
  try {
    await rejectRequest(req.id, rejectReason.value.trim());
    message.success('已驳回申请，申请人可修改后重新提交');
    rejectReason.value = '';
    await refresh();
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '驳回失败');
  } finally {
    saving.value = false;
  }
}

async function handleWithdraw(req: PurchaseRequestView) {
  saving.value = true;
  try {
    await withdrawPurchaseRequest(req.id);
    message.success('已撤回批准，退回待审批状态');
    await refresh();
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '撤回失败');
  } finally {
    saving.value = false;
  }
}

function handleDelete(req: PurchaseRequestView) {
  Modal.confirm({
    content: `确定作废并删除申请单 ${req.requestNo} 吗？`,
    okType: 'danger',
    title: '确认作废申请',
    async onOk() {
      try {
        await deletePurchaseRequest(req.id);
        message.success('采购申请已作废');
        if (activeRowId.value === req.id) drawerOpen.value = false;
        await refresh();
      } catch (cause) {
        message.error(cause instanceof Error ? cause.message : '作废失败');
      }
    },
  });
}

async function handleConvert(req: PurchaseRequestView) {
  if (!supplierDraftId.value) {
    message.warning('请先选择供应商');
    return;
  }
  saving.value = true;
  try {
    await convertRequest(req.id, supplierDraftId.value);
    message.success('已转为采购单，进入待入库阶段');
    await refresh();
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '转单失败');
  } finally {
    saving.value = false;
  }
}

async function handleChangeSupplier(order: PurchaseOrder) {
  if (!supplierDraftId.value) {
    message.warning('请选择新供应商');
    return;
  }
  saving.value = true;
  try {
    await updateOrderSupplier(order.id, supplierDraftId.value);
    message.success('采购单供应商已更新');
    await refresh();
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '修改供应商失败');
  } finally {
    saving.value = false;
  }
}

function handleCancelOrder(order: PurchaseOrder) {
  Modal.confirm({
    content: `确定取消采购单 ${order.orderNumber} 吗？原申请将退回「已批准」状态。`,
    okType: 'danger',
    title: '确认取消采购单',
    async onOk() {
      try {
        await cancelPurchaseOrder(order.id);
        message.success('采购单已取消，原申请已退回待转单');
        await refresh();
      } catch (cause) {
        message.error(cause instanceof Error ? cause.message : '取消失败');
      }
    },
  });
}

async function handleReceive(order: PurchaseOrder) {
  const line = activeOrderLines.value[0];
  if (!line) return;
  saving.value = true;
  try {
    const key = `rcpt-${order.id}-${Date.now()}`;
    const res = await receiveOrder(order.id, key, [
      {
        acceptedQuantity: receiveDraft.acceptedQuantity,
        lineId: line.id,
        producedAt: receiveDraft.producedAt,
        rejectedQuantity: receiveDraft.rejectedQuantity,
        rejectionReason: receiveDraft.rejectionReason || undefined,
      },
    ]);
    message.success(`本次成功入库 ${res.generated} 台，生成编号：${res.equipmentNumbers.join('、')}`);
    await refresh();
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '入库失败');
  } finally {
    saving.value = false;
  }
}

watch(selectedBuilding, () => {
  selectedFloor.value = undefined;
});

onMounted(() => {
  void refresh();
});
</script>

<template>
  <Page
    :description="currentRegion ? `${currentRegion.name} · 申请 → 审批 → 转采购单 → 到货入库全流程管理` : '申请 → 审批 → 转采购单 → 到货入库全流程管理'"
    :title="currentRegion ? `${currentRegion.name} · 采购流程` : '采购流程'"
  >
    <!-- 顶部 4 步流程卡片导航 -->
    <div class="mb-4 grid grid-cols-2 gap-3 md:grid-cols-5">
      <a-card
        v-for="item in [
          { key: 'all', title: '全部单据', count: stageCounts.all, sub: '全流程总览' },
          { key: 'pending', title: '① 申请与审批', count: stageCounts.pending, sub: '待审批 / 已驳回' },
          { key: 'approved', title: '② 待转采购单', count: stageCounts.approved, sub: '已批准待选供应商' },
          { key: 'purchasing', title: '③ 采购与收货', count: stageCounts.purchasing, sub: '采购中待分批入库' },
          { key: 'received', title: '④ 已全部入库', count: stageCounts.received, sub: '已生成台账资产' },
        ]"
        :key="item.key"
        :class="['cursor-pointer transition-all', activeStage === item.key ? 'border-blue-500 ring-2 ring-blue-500/20' : '']"
        size="small"
        @click="activeStage = item.key as StageKey"
      >
        <div class="text-xs text-gray-500">{{ item.title }}</div>
        <div class="my-1 text-2xl font-semibold">{{ item.count }}</div>
        <div class="text-xs text-gray-400">{{ item.sub }}</div>
      </a-card>
    </div>

    <!-- 筛选与工具栏 -->
    <a-card>
      <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div class="flex flex-wrap items-center gap-2">
          <a-input-search
            v-model:value="keyword"
            allow-clear
            placeholder="搜索单号 / 型号 / 点位"
            style="width: 220px"
          />
          <a-select
            v-model:value="selectedBuilding"
            allow-clear
            placeholder="按楼栋筛选"
            style="width: 140px"
            :options="buildingOptions"
          />
          <a-select
            v-model:value="selectedFloor"
            allow-clear
            :disabled="!selectedBuilding"
            placeholder="按楼层筛选"
            style="width: 120px"
            :options="floorOptions"
          />
        </div>
        <a-space>
          <a-button :loading="loading" @click="refresh">刷新</a-button>
          <a-button v-if="can('request.create')" type="primary" @click="openCreateModal">
            发起采购申请
          </a-button>
        </a-space>
      </div>

      <a-table
        :columns="columns"
        :data-source="filteredRows"
        :loading="loading"
        :pagination="{ pageSize: 10 }"
        row-key="request.id"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'requestNo'">
            <div class="font-medium">{{ record.request.requestNo }}</div>
            <div v-if="record.order" class="text-xs text-gray-400">{{ record.order.orderNumber }}</div>
          </template>

          <template v-else-if="column.key === 'model'">
            <div>{{ record.modelName }}</div>
            <div class="text-xs text-gray-400">
              数量 {{ record.request.quantity }} 台 · {{ REQUEST_REASON_LABELS[record.request.reason] ?? '采购' }}
            </div>
          </template>

          <template v-else-if="column.key === 'stage'">
            <a-tag :color="stageTagMeta[(record as UnifiedRow).stage].color">
              {{ stageTagMeta[(record as UnifiedRow).stage].text }}
            </a-tag>
          </template>

          <template v-else-if="column.key === 'applicant'">
            <div>{{ record.request.applicantName || '—' }}</div>
            <div class="text-xs text-gray-400">{{ record.request.createTime?.slice(0, 16) || '—' }}</div>
          </template>

          <template v-else-if="column.key === 'actions'">
            <a-space size="small">
              <a-button size="small" type="link" @click="openDetail(record)">流程与处理</a-button>
              <a-button
                v-if="(record.stage === 'pending' || record.stage === 'rejected') && canAt('request.create', record.request.targetLocationId ?? null)"
                size="small"
                type="link"
                @click="openEditModal(record.request)"
              >
                编辑
              </a-button>
              <a-button
                v-if="(record.stage === 'pending' || record.stage === 'rejected' || record.stage === 'approved') && canAt('request.create', record.request.targetLocationId ?? null)"
                danger
                size="small"
                type="link"
                @click="handleDelete(record.request)"
              >
                作废
              </a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 新建/编辑采购申请弹窗 -->
    <a-modal
      v-model:open="formOpen"
      :confirm-loading="saving"
      :title="editingRequestId == null ? '发起采购申请' : '编辑采购申请（已驳回将自动重提）'"
      @ok="submitForm"
    >
      <a-form layout="vertical">
        <a-form-item label="器材型号" required>
          <a-select v-model:value="formDraft.modelId" placeholder="请选择器材型号">
            <a-select-option v-for="m in models" :key="m.id" :value="m.id">{{ m.name }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="申请数量（台）" required>
          <a-input-number v-model:value="formDraft.quantity" :min="1" :max="999" style="width: 100%" />
        </a-form-item>
        <a-form-item label="目标点位" required>
          <a-select v-model:value="formDraft.targetLocationId" placeholder="请选择目标点位">
            <a-select-option v-for="l in locations" :key="l.id" :value="l.id">{{ l.name }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="采购原因">
          <a-radio-group v-model:value="formDraft.reason">
            <a-radio :value="1">补库</a-radio>
            <a-radio :value="2">新增点位</a-radio>
            <a-radio :value="3">报废替换</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item label="备注说明">
          <a-textarea v-model:value="formDraft.remark" :rows="2" placeholder="可选填写紧急原因或规格说明" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 右侧全链路时间轴抽屉 -->
    <a-drawer
      v-model:open="drawerOpen"
      :title="activeRow ? `采购单全链路 · ${activeRow.request.requestNo}` : '采购详情'"
      width="620"
    >
      <template v-if="activeRow">
        <a-steps
          :current="activeRow.stepIndex"
          :status="activeRow.stage === 'rejected' ? 'error' : activeRow.stage === 'received' ? 'finish' : 'process'"
          class="mb-6"
          size="small"
        >
          <a-step title="发起申请" />
          <a-step :title="activeRow.stage === 'rejected' ? '审批驳回' : '安全审批'" />
          <a-step title="转采购单" />
          <a-step title="到货入库" />
        </a-steps>

        <a-descriptions :column="2" bordered class="mb-5" size="small">
          <a-descriptions-item label="申请单号">{{ activeRow.request.requestNo }}</a-descriptions-item>
          <a-descriptions-item label="当前状态">
            <a-tag :color="stageTagMeta[activeRow.stage].color">{{ stageTagMeta[activeRow.stage].text }}</a-tag>
          </a-descriptions-item>
          <a-descriptions-item label="器材型号">{{ activeRow.modelName }}</a-descriptions-item>
          <a-descriptions-item label="申请数量">{{ activeRow.request.quantity }} 台</a-descriptions-item>
          <a-descriptions-item label="目标点位">{{ activeRow.locationName }}</a-descriptions-item>
          <a-descriptions-item label="申请人">{{ activeRow.request.applicantName || '—' }}</a-descriptions-item>
          <a-descriptions-item v-if="activeRow.request.remark" :span="2" label="备注">
            {{ activeRow.request.remark }}
          </a-descriptions-item>
          <a-descriptions-item v-if="activeRow.request.rejectReason" :span="2" label="驳回原因">
            <span class="text-red-500">{{ activeRow.request.rejectReason }}</span>
          </a-descriptions-item>
        </a-descriptions>

        <!-- 阶段 ① 待审批 / 已驳回 -->
        <a-card v-if="activeRow.stage === 'pending' || activeRow.stage === 'rejected'" size="small" title="当前阶段操作">
          <div class="flex flex-col gap-3">
            <a-space wrap>
              <a-button
                v-if="canAt('request.create', activeRow.request.targetLocationId ?? null)"
                @click="openEditModal(activeRow.request)"
              >
                {{ activeRow.stage === 'rejected' ? '修改并重新提交' : '编辑申请' }}
              </a-button>
              <a-button
                v-if="activeRow.stage === 'pending' && canAt('request.approve', activeRow.request.targetLocationId ?? null)"
                :loading="saving"
                type="primary"
                @click="handleApprove(activeRow.request)"
              >
                批准申请
              </a-button>
              <a-button
                v-if="canAt('request.create', activeRow.request.targetLocationId ?? null)"
                danger
                @click="handleDelete(activeRow.request)"
              >
                作废删除
              </a-button>
            </a-space>

            <div
              v-if="activeRow.stage === 'pending' && canAt('request.approve', activeRow.request.targetLocationId ?? null)"
              class="flex gap-2"
            >
              <a-input v-model:value="rejectReason" placeholder="若需驳回，请填写驳回原因" />
              <a-button :loading="saving" danger @click="handleReject(activeRow.request)">驳回</a-button>
            </div>
          </div>
        </a-card>

        <!-- 阶段 ② 已批准待转单 -->
        <a-card v-else-if="activeRow.stage === 'approved'" size="small" title="第二步：选择供应商转采购单">
          <div class="flex flex-col gap-3">
            <div class="flex gap-2">
              <a-select v-model:value="supplierDraftId" placeholder="请选择供应商" style="flex: 1">
                <a-select-option v-for="s in suppliers" :key="s.id" :value="s.id">{{ s.name }}</a-select-option>
              </a-select>
              <a-button
                v-if="canAt('request.convert', activeRow.request.targetLocationId ?? null)"
                :loading="saving"
                type="primary"
                @click="handleConvert(activeRow.request)"
              >
                确认转采购单
              </a-button>
            </div>
            <a-space>
              <a-button
                v-if="canAt('request.approve', activeRow.request.targetLocationId ?? null)"
                :loading="saving"
                @click="handleWithdraw(activeRow.request)"
              >
                撤回重审（退回待审批）
              </a-button>
              <a-button
                v-if="canAt('request.create', activeRow.request.targetLocationId ?? null)"
                danger
                @click="handleDelete(activeRow.request)"
              >
                作废申请
              </a-button>
            </a-space>
          </div>
        </a-card>

        <!-- 阶段 ③④ 采购中 / 已入库 -->
        <template v-else-if="activeRow.order">
          <a-card class="mb-4" size="small" :title="`采购单 ${activeRow.order.orderNumber}`">
            <div class="mb-3 flex flex-wrap items-center justify-between gap-2 text-sm">
              <span>供应商：<strong>{{ supplierNameMap.get(activeRow.order.supplierId ?? 0) || '—' }}</strong></span>
              <span>入库进度：<strong>{{ totalInbound }} / {{ totalOrdered }} 台</strong></span>
            </div>

            <template v-if="activeRow.stage === 'purchasing' && totalInbound === 0">
              <div class="mb-3 flex gap-2">
                <a-select v-model:value="supplierDraftId" placeholder="更换供应商" style="flex: 1">
                  <a-select-option v-for="s in suppliers" :key="s.id" :value="s.id">{{ s.name }}</a-select-option>
                </a-select>
                <a-button :loading="saving" @click="handleChangeSupplier(activeRow.order)">改供应商</a-button>
                <a-button danger @click="handleCancelOrder(activeRow.order)">取消采购单</a-button>
              </div>
            </template>
            <a-alert
              v-else-if="totalInbound > 0"
              class="mb-3"
              message="已有实物器材入库生成台账编号，禁止修改供应商或取消采购单。"
              show-icon
              type="info"
            />

            <template v-if="activeRow.stage === 'purchasing' && remainingToReceive > 0 && canAt('order.receive', activeRow.request.targetLocationId ?? null)">
              <a-divider orientation="left">登记到货批次入库（待收 {{ remainingToReceive }} 台）</a-divider>
              <a-form layout="vertical">
                <div class="grid grid-cols-2 gap-3">
                  <a-form-item label="实际生产日期">
                    <a-input v-model:value="receiveDraft.producedAt" type="date" />
                  </a-form-item>
                  <a-form-item label="本次合格入库台数">
                    <a-input-number v-model:value="receiveDraft.acceptedQuantity" :max="remainingToReceive" :min="1" style="width: 100%" />
                  </a-form-item>
                </div>
                <a-button :loading="saving" type="primary" @click="handleReceive(activeRow.order)">
                  确认入库并生成器材编号
                </a-button>
              </a-form>
            </template>
          </a-card>

          <a-card v-if="activeReceipts.length" size="small" title="历史入库批次记录">
            <a-list :data-source="activeReceipts" size="small">
              <template #renderItem="{ item }">
                <a-list-item>
                  <div class="w-full text-xs">
                    <div class="flex justify-between font-medium">
                      <span>批次 #{{ item.id }}</span>
                      <span class="text-gray-400">{{ item.receivedAt?.replace('T', ' ').slice(0, 16) }}</span>
                    </div>
                    <div v-for="(b, i) in item.batches" :key="i" class="mt-1 text-gray-500">
                      入库 {{ b.acceptedQuantity }} 台 · 编号：{{ b.equipmentNumbers.join('、') || '—' }}
                    </div>
                  </div>
                </a-list-item>
              </template>
            </a-list>
          </a-card>
        </template>
      </template>
    </a-drawer>
  </Page>
</template>
