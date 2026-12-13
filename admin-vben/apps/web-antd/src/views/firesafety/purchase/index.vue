<script lang="ts" setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';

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
  fetchScopedOrders,
  fetchScopedRequests,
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
import {
  findRegionByCode,
  getBuildingOptions,
  getFloorOptions,
  getScopedLocationOptions,
} from '#/utils/spatial';

import {
  buildReceiptBatches,
  derivePurchaseStage,
  formatMoney,
  type LineReceiptDraft,
  type PurchaseStageKey,
  type RowStage,
} from './purchaseHelpers';

defineOptions({ name: 'PurchaseWorkflowView' });

const route = useRoute();
const router = useRouter();
const { can, canAt } = useRole();

const loading = ref(false);
const saving = ref(false);
const error = ref('');
const activeStage = ref<PurchaseStageKey>('all');
const keyword = ref('');
const selectedBuilding = ref<string | undefined>(undefined);
const selectedFloor = ref<string | undefined>(undefined);
const currentPage = ref(1);
const pageSize = ref(10);
const total = ref(0);
let loadSeq = 0;

const stageCounts = reactive<Record<PurchaseStageKey, number>>({
  all: 0,
  approved: 0,
  pending: 0,
  purchasing: 0,
  received: 0,
  rejected: 0,
});

const regions = ref<RegionNode[]>([]);
const models = ref<Option[]>([]);
const locations = ref<Option[]>([]);
const suppliers = ref<Supplier[]>([]);

const requests = ref<PurchaseRequestView[]>([]);
const orders = ref<PurchaseOrder[]>([]);

const formOpen = ref(false);
const editingRequestId = ref<null | number>(null);
const formDraft = reactive({
  modelId: undefined as number | undefined,
  quantity: 1,
  reason: 1,
  remark: '',
  targetLocationId: undefined as number | undefined,
});

const drawerOpen = ref(false);
const activeRowId = ref<null | number>(null);
const activeRowSnapshot = ref<UnifiedRow | null>(null);
const activeOrderLines = ref<OrderLine[]>([]);
const activeReceipts = ref<OrderReceiptRecord[]>([]);
const rejectReason = ref('');
const supplierDraftId = ref<number | undefined>(undefined);
const lineDrafts = reactive<Record<number, LineReceiptDraft>>({});

const currentRegionCode = computed(() => (route.meta.regionCode as string | undefined) ?? '');
const currentRegion = computed(() => findRegionByCode(regions.value, currentRegionCode.value));
const activeRegionId = computed(() => currentRegion.value?.id ?? null);

const buildingOptions = computed(() => getBuildingOptions(regions.value, currentRegionCode.value));
const floorOptions = computed(() => getFloorOptions(buildingOptions.value, selectedBuilding.value));

const createLocationOptions = computed(() => {
  const scoped = currentRegionCode.value
    ? getScopedLocationOptions(regions.value, currentRegionCode.value)
    : locations.value.map((l) => ({ building: '', id: l.id, name: l.name }));
  return scoped.filter((loc) => canAt('request.create', loc.id));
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
  stage: RowStage;
  stepIndex: number;
}

const rows = computed<UnifiedRow[]>(() => {
  if (
    (activeStage.value === 'purchasing' || activeStage.value === 'received') &&
    !can('request.view')
  ) {
    return orders.value.map((order) => {
      const stage: RowStage = order.status === 40 ? 'received' : 'purchasing';
      const stepIndex = stage === 'received' ? 3 : 2;
      const syntheticReq: PurchaseRequestView = {
        id: order.requestId ?? -order.id,
        locationName: '—',
        modelId: 0,
        modelName: '采购单',
        quantity: 0,
        reason: 1,
        requestNo: order.orderNumber,
        status: 40,
        targetLocationId: null,
      };
      return {
        locationName: '—',
        modelName: `采购单 ${order.orderNumber}`,
        order,
        request: syntheticReq,
        stage,
        stepIndex,
      };
    });
  }
  return requests.value.map((req) => {
    const order = orderByRequestId.value.get(req.id);
    const { stage, stepIndex } = derivePurchaseStage(req, order);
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

const activeRow = computed(() => {
  if (activeRowId.value == null) return null;
  const matched = rows.value.find((r) => r.request.id === activeRowId.value);
  if (matched) return matched;
  return activeRowSnapshot.value?.request.id === activeRowId.value ? activeRowSnapshot.value : null;
});

const totalInbound = computed(() =>
  activeOrderLines.value.reduce((sum, l) => sum + (l.inboundQuantity ?? 0), 0),
);
const totalOrdered = computed(() =>
  activeOrderLines.value.reduce((sum, l) => sum + l.quantity, 0),
);
const remainingToReceive = computed(() => Math.max(0, totalOrdered.value - totalInbound.value));

const columns = [
  { key: 'requestNo', title: '申请单号 / 采购单号', width: 200 },
  { key: 'model', title: '器材型号与数量', width: 210 },
  { dataIndex: 'locationName', key: 'location', title: '目标点位', width: 150 },
  { key: 'amount', title: '金额 / 交期', width: 150 },
  { key: 'stage', title: '流程进度', width: 145 },
  { key: 'applicant', title: '申请人 / 创建时间', width: 165 },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 185 },
];

const stageTagMeta: Record<RowStage, { color: string; text: string }> = {
  approved: { color: 'blue', text: '② 已批准待转单' },
  pending: { color: 'gold', text: '① 待审批' },
  purchasing: { color: 'cyan', text: '③ 采购中待入库' },
  received: { color: 'green', text: '④ 已全部入库' },
  rejected: { color: 'red', text: '已驳回（可修改重提）' },
};

async function refreshStageCounts() {
  const base = {
    building: selectedBuilding.value ?? null,
    current: 1,
    floor: selectedFloor.value ?? null,
    regionId: activeRegionId.value,
    size: 1,
  };
  const [allRes, pendingRes, approvedRes, purchasingRes, receivedRes, rejectedRes] = await Promise.all([
    can('request.view')
      ? fetchScopedRequests({ ...base, status: null }).catch(() => ({ total: 0 }))
      : Promise.resolve({ total: 0 }),
    can('request.view')
      ? fetchScopedRequests({ ...base, status: 10 }).catch(() => ({ total: 0 }))
      : Promise.resolve({ total: 0 }),
    can('request.view')
      ? fetchScopedRequests({ ...base, status: 20 }).catch(() => ({ total: 0 }))
      : Promise.resolve({ total: 0 }),
    can('order.view')
      ? fetchScopedOrders({ ...base, status: 30 }).catch(() => ({ total: 0 }))
      : Promise.resolve({ total: 0 }),
    can('order.view')
      ? fetchScopedOrders({ ...base, status: 40 }).catch(() => ({ total: 0 }))
      : Promise.resolve({ total: 0 }),
    can('request.view')
      ? fetchScopedRequests({ ...base, status: 30 }).catch(() => ({ total: 0 }))
      : Promise.resolve({ total: 0 }),
  ]);
  stageCounts.all = allRes.total ?? 0;
  stageCounts.pending = pendingRes.total ?? 0;
  stageCounts.approved = approvedRes.total ?? 0;
  stageCounts.purchasing = purchasingRes.total ?? 0;
  stageCounts.received = receivedRes.total ?? 0;
  stageCounts.rejected = rejectedRes.total ?? 0;
}

async function refresh(page = currentPage.value) {
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    if (!regions.value.length) {
      const [tree, opts, sups] = await Promise.all([
        fetchSpatialTree(false).catch(() => [] as RegionNode[]),
        loadOptions().catch(() => ({ locations: [], models: [] })),
        fetchSuppliers().catch(() => ({ records: [] as Supplier[] })),
      ]);
      if (seq !== loadSeq) return;
      regions.value = tree;
      models.value = opts.models;
      locations.value = opts.locations;
      suppliers.value = sups.records;
    }

    const spatial = {
      building: selectedBuilding.value ?? null,
      floor: selectedFloor.value ?? null,
      regionId: activeRegionId.value,
    };

    if ((activeStage.value === 'purchasing' || activeStage.value === 'received') && can('order.view')) {
      const orderStatus = activeStage.value === 'purchasing' ? 30 : 40;
      const orderPage = await fetchScopedOrders({
        ...spatial,
        current: page,
        keyword: keyword.value.trim() || undefined,
        size: pageSize.value,
        status: orderStatus,
      });
      if (seq !== loadSeq) return;
      const list = orderPage.records ?? [];
      orders.value = list;
      total.value = orderPage.total ?? 0;
      currentPage.value = orderPage.current ?? page;

      if (can('request.view') && list.length) {
        const reqList = await Promise.all(
          list
            .filter((o) => o.requestId != null)
            .map((o) =>
              fetchScopedRequests({
                current: 1,
                requestId: o.requestId!,
                size: 1,
              })
                .then((r) => r.records?.[0])
                .catch(() => undefined),
            ),
        );
        if (seq !== loadSeq) return;
        requests.value = reqList.filter((r): r is PurchaseRequestView => Boolean(r));
      } else {
        requests.value = [];
      }
    } else if (can('request.view')) {
      const statusMap: Record<'all' | 'approved' | 'pending' | 'rejected', null | number> = {
        all: null,
        approved: 20,
        pending: 10,
        rejected: 30,
      };
      const reqStatus =
        activeStage.value === 'pending' ||
        activeStage.value === 'approved' ||
        activeStage.value === 'rejected'
          ? statusMap[activeStage.value]
          : null;
      const [reqPage, orderPage] = await Promise.all([
        fetchScopedRequests({
          ...spatial,
          current: page,
          keyword: keyword.value.trim() || undefined,
          size: pageSize.value,
          status: reqStatus,
        }),
        can('order.view')
          ? fetchScopedOrders({ ...spatial, current: 1, size: 100, status: null })
          : Promise.resolve({ records: [] as PurchaseOrder[] }),
      ]);
      if (seq !== loadSeq) return;
      const pageRequests = reqPage.records ?? [];
      const mergedOrders = [...(orderPage.records ?? [])];
      if (can('order.view')) {
        const knownReqIds = new Set(
          mergedOrders.filter((o) => o.requestId != null && o.status !== 50).map((o) => o.requestId!),
        );
        const missingOrderReqIds = pageRequests
          .filter((r) => r.status === 40 && !knownReqIds.has(r.id))
          .map((r) => r.id);
        if (missingOrderReqIds.length) {
          const fetched = await Promise.all(
            missingOrderReqIds.map((rid) =>
              fetchScopedOrders({ current: 1, requestId: rid, size: 5, status: null })
                .then((p) => p.records ?? [])
                .catch(() => [] as PurchaseOrder[]),
            ),
          );
          if (seq !== loadSeq) return;
          for (const extra of fetched.flat()) mergedOrders.push(extra);
        }
      }
      requests.value = pageRequests;
      total.value = reqPage.total ?? 0;
      currentPage.value = reqPage.current ?? page;
      orders.value = mergedOrders;
    }

    await refreshStageCounts();
    if (drawerOpen.value && activeRowId.value != null) {
      const inCurrent = rows.value.find((r) => r.request.id === activeRowId.value);
      if (inCurrent) {
        activeRowSnapshot.value = inCurrent;
      } else if (activeRowId.value > 0 && can('request.view')) {
        const [singleReq, singleOrders] = await Promise.all([
          fetchScopedRequests({ current: 1, requestId: activeRowId.value, size: 1 })
            .then((r) => r.records?.[0])
            .catch(() => undefined),
          can('order.view')
            ? fetchScopedOrders({ current: 1, requestId: activeRowId.value, size: 5, status: null })
                .then((p) => p.records ?? [])
                .catch(() => [] as PurchaseOrder[])
            : Promise.resolve([] as PurchaseOrder[]),
        ]);
        if (singleReq) {
          const activeOrder = singleOrders.find((o) => o.status !== 50);
          const { stage, stepIndex } = derivePurchaseStage(singleReq, activeOrder);
          activeRowSnapshot.value = {
            locationName: singleReq.locationName || '未指定点位',
            modelName: singleReq.modelName || `型号#${singleReq.modelId}`,
            order: activeOrder,
            request: singleReq,
            stage,
            stepIndex,
          };
        }
      }
    }
    if (activeRow.value?.order) {
      await loadOrderDetail(activeRow.value.order.id);
    }
  } catch (cause) {
    if (seq === loadSeq) {
      error.value = cause instanceof Error ? cause.message : '加载采购流程数据失败';
    }
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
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
    const today = new Date().toISOString().slice(0, 10);
    for (const key of Object.keys(lineDrafts)) {
      delete lineDrafts[Number(key)];
    }
    for (const line of lines) {
      const rem = Math.max(0, line.quantity - (line.inboundQuantity ?? 0));
      lineDrafts[line.id] = {
        acceptedQuantity: rem,
        lineId: line.id,
        producedAt: today,
        rejectedQuantity: 0,
        rejectionReason: '',
      };
    }
  } catch {
    activeOrderLines.value = [];
    activeReceipts.value = [];
    message.warning('加载采购明细失败');
  }
}

async function openDetail(row: UnifiedRow) {
  activeRowId.value = row.request.id;
  activeRowSnapshot.value = row;
  rejectReason.value = '';
  supplierDraftId.value = row.order?.supplierId ?? suppliers.value[0]?.id;
  activeOrderLines.value = [];
  activeReceipts.value = [];
  drawerOpen.value = true;
  if (row.order) {
    await loadOrderDetail(row.order.id);
  }
}

function openCreateModal(prefill?: { locationId?: number; modelId?: number; quantity?: number }) {
  editingRequestId.value = null;
  const firstLoc = createLocationOptions.value[0];
  Object.assign(formDraft, {
    modelId: prefill?.modelId ?? models.value[0]?.id,
    quantity: prefill?.quantity && prefill.quantity > 0 ? prefill.quantity : 2,
    reason: 1,
    remark: prefill?.locationId ? '由点位配备缺口发起补库申请' : '',
    targetLocationId: prefill?.locationId ?? firstLoc?.id,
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
    await refresh(1);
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
    await refresh(currentPage.value);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '批准失败');
  } finally {
    saving.value = false;
  }
}

function handleReject(req: PurchaseRequestView) {
  if (!rejectReason.value.trim()) {
    message.warning('请填写驳回原因');
    return;
  }
  Modal.confirm({
    content: `确定驳回采购申请 ${req.requestNo} 吗？驳回原因：${rejectReason.value.trim()}`,
    okType: 'danger',
    title: '确认驳回申请',
    async onOk() {
      saving.value = true;
      try {
        await rejectRequest(req.id, rejectReason.value.trim());
        message.success('已驳回申请，申请人可修改后重新提交');
        rejectReason.value = '';
        await refresh(currentPage.value);
      } catch (cause) {
        message.error(cause instanceof Error ? cause.message : '驳回失败');
      } finally {
        saving.value = false;
      }
    },
  });
}

function handleWithdraw(req: PurchaseRequestView) {
  Modal.confirm({
    content: `确定撤回申请单 ${req.requestNo} 的批准状态吗？将退回待审批阶段。`,
    title: '确认撤回批准',
    async onOk() {
      saving.value = true;
      try {
        await withdrawPurchaseRequest(req.id);
        message.success('已撤回批准，退回待审批状态');
        await refresh(currentPage.value);
      } catch (cause) {
        message.error(cause instanceof Error ? cause.message : '撤回失败');
      } finally {
        saving.value = false;
      }
    },
  });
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
        await refresh(currentPage.value);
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
    await refresh(currentPage.value);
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
    await refresh(currentPage.value);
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
        await refresh(currentPage.value);
      } catch (cause) {
        message.error(cause instanceof Error ? cause.message : '取消失败');
      }
    },
  });
}

async function handleReceive(order: PurchaseOrder) {
  const { batches, error: valError } = buildReceiptBatches(activeOrderLines.value, lineDrafts);
  if (valError) {
    message.warning(valError);
    return;
  }
  saving.value = true;
  try {
    const key = `rcpt-${order.id}-${Date.now()}`;
    const res = await receiveOrder(order.id, key, batches);
    message.success(
      `本次入库 ${res.generated} 台${res.rejected ? `，拒收 ${res.rejected} 台` : ''}；编号：${res.equipmentNumbers.join('、') || '—'}`,
    );
    await refresh(currentPage.value);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '入库失败');
  } finally {
    saving.value = false;
  }
}

function switchStage(stage: PurchaseStageKey) {
  activeStage.value = stage;
  currentPage.value = 1;
  void refresh(1);
}

function applyRouteStageAndDraft() {
  const q = route.query;
  if (
    typeof q.stage === 'string' &&
    ['all', 'approved', 'pending', 'purchasing', 'received', 'rejected'].includes(q.stage)
  ) {
    activeStage.value = q.stage as PurchaseStageKey;
  }
  if (typeof q.coverageLocationId === 'string' && q.coverageLocationId && can('request.create')) {
    openCreateModal({
      locationId: Number(q.coverageLocationId),
      modelId: typeof q.modelId === 'string' && q.modelId ? Number(q.modelId) : undefined,
      quantity: typeof q.quantity === 'string' && q.quantity ? Number(q.quantity) : undefined,
    });
    void router.replace({ path: route.path, query: {} });
  }
}

watch(selectedBuilding, () => {
  selectedFloor.value = undefined;
  currentPage.value = 1;
  void refresh(1);
});

watch(selectedFloor, () => {
  currentPage.value = 1;
  void refresh(1);
});

watch(currentRegionCode, () => {
  selectedBuilding.value = undefined;
  selectedFloor.value = undefined;
  currentPage.value = 1;
  void refresh(1);
});

onMounted(async () => {
  applyRouteStageAndDraft();
  await refresh(1);
});
</script>

<template>
  <Page
    :description="
      currentRegion
        ? `${currentRegion.name} · 申请 → 审批 → 转采购单 → 采购入库全流程管理`
        : '申请 → 审批 → 转采购单 → 采购入库全流程管理'
    "
    auto-content-height
    title="采购流程"
  >
    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" @close="error = ''">
      <template #action>
        <a-button size="small" @click="refresh(currentPage)">重试</a-button>
      </template>
    </a-alert>

    <!-- 流程阶段汇总导航卡片 -->
    <div class="mb-4 grid grid-cols-2 gap-3 md:grid-cols-6">
      <a-card
        :class="{ 'border-primary': activeStage === 'all' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('all')"
      >
        <div class="text-xs text-muted-foreground">全部单据</div>
        <div class="mt-1 text-2xl font-semibold">{{ stageCounts.all }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeStage === 'pending' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('pending')"
      >
        <div class="text-xs text-muted-foreground">① 待审批</div>
        <div class="mt-1 text-2xl font-semibold text-amber-500">{{ stageCounts.pending }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeStage === 'approved' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('approved')"
      >
        <div class="text-xs text-muted-foreground">② 待转采购单</div>
        <div class="mt-1 text-2xl font-semibold text-blue-500">{{ stageCounts.approved }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeStage === 'purchasing' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('purchasing')"
      >
        <div class="text-xs text-muted-foreground">③ 采购与入库</div>
        <div class="mt-1 text-2xl font-semibold text-cyan-500">{{ stageCounts.purchasing }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeStage === 'received' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('received')"
      >
        <div class="text-xs text-muted-foreground">④ 已全部入库</div>
        <div class="mt-1 text-2xl font-semibold text-emerald-500">{{ stageCounts.received }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeStage === 'rejected' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('rejected')"
      >
        <div class="text-xs text-muted-foreground">已驳回</div>
        <div class="mt-1 text-2xl font-semibold text-red-500">{{ stageCounts.rejected }}</div>
      </a-card>
    </div>

    <!-- 工具栏：楼栋/楼层/搜索 + 新建 -->
    <a-card class="mb-4" size="small">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <a-space wrap>
          <a-tag v-if="currentRegion" color="blue">片区：{{ currentRegion.name }}</a-tag>
          <a-input
            v-model:value="keyword"
            allow-clear
            placeholder="搜索申请单号 / 型号 / 点位"
            style="width: 220px"
            @press-enter="refresh(1)"
          />
          <a-select
            v-model:value="selectedBuilding"
            allow-clear
            placeholder="筛选楼栋"
            style="width: 140px"
          >
            <a-select-option v-for="b in buildingOptions" :key="b.value" :value="b.value">
              {{ b.label }}
            </a-select-option>
          </a-select>
          <a-select
            v-model:value="selectedFloor"
            :disabled="!selectedBuilding"
            allow-clear
            placeholder="筛选楼层"
            style="width: 120px"
          >
            <a-select-option v-for="f in floorOptions" :key="f.value" :value="f.value">
              {{ f.label }}
            </a-select-option>
          </a-select>
          <a-button :loading="loading" @click="refresh(1)">查询</a-button>
        </a-space>

        <a-button v-if="can('request.create')" type="primary" @click="openCreateModal()">
          发起采购申请
        </a-button>
      </div>
    </a-card>

    <!-- 主表格（服务端分页） -->
    <a-card>
      <a-table
        :columns="columns"
        :data-source="rows"
        :loading="loading"
        :pagination="{
          current: currentPage,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (t: number) => `共 ${t} 条`,
        }"
        :scroll="{ x: 1120 }"
        :row-key="(r: UnifiedRow) => r.request.id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; refresh(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'requestNo'">
            <div class="font-medium">{{ record.request.requestNo }}</div>
            <div v-if="record.order" class="text-xs text-muted-foreground">{{ record.order.orderNumber }}</div>
          </template>

          <template v-else-if="column.key === 'model'">
            <div>{{ record.modelName }}</div>
            <div class="text-xs text-muted-foreground">
              数量 {{ record.request.quantity }} 台 · {{ REQUEST_REASON_LABELS[record.request.reason] ?? '采购' }}
            </div>
          </template>

          <template v-else-if="column.key === 'amount'">
            <div>{{ formatMoney(record.order?.totalAmount) }}</div>
            <div class="text-xs text-muted-foreground">
              {{ record.order?.expectedDeliveryDate ? `交期 ${record.order.expectedDeliveryDate}` : '—' }}
            </div>
          </template>

          <template v-else-if="column.key === 'stage'">
            <a-tag :color="stageTagMeta[(record as UnifiedRow).stage].color">
              {{ stageTagMeta[(record as UnifiedRow).stage].text }}
            </a-tag>
          </template>

          <template v-else-if="column.key === 'applicant'">
            <div>{{ record.request.applicantName || '—' }}</div>
            <div class="text-xs text-muted-foreground">{{ record.request.createTime?.slice(0, 16) || '—' }}</div>
          </template>

          <template v-else-if="column.key === 'actions'">
            <a-space size="small">
              <a-button size="small" type="link" @click="openDetail(record as UnifiedRow)">流程与处理</a-button>
              <a-button
                v-if="(record.stage === 'pending' || record.stage === 'rejected') && canAt('request.create', record.request.targetLocationId ?? null)"
                size="small"
                type="link"
                @click="openEditModal(record.request)"
              >
                编辑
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
      :title="editingRequestId == null ? '发起采购申请' : '修改采购申请'"
      @ok="submitForm"
    >
      <a-form layout="vertical">
        <a-form-item label="器材型号" required>
          <a-select v-model:value="formDraft.modelId" placeholder="请选择器材型号" show-search option-filter-prop="label">
            <a-select-option v-for="m in models" :key="m.id" :label="m.name" :value="m.id">{{ m.name }}</a-select-option>
          </a-select>
        </a-form-item>
        <div class="grid grid-cols-2 gap-3">
          <a-form-item label="申请数量（台）" required>
            <a-input-number v-model:value="formDraft.quantity" :max="999" :min="1" style="width: 100%" />
          </a-form-item>
          <a-form-item label="申请原因">
            <a-select v-model:value="formDraft.reason">
              <a-select-option v-for="(label, val) in REQUEST_REASON_LABELS" :key="val" :value="Number(val)">
                {{ label }}
              </a-select-option>
            </a-select>
          </a-form-item>
        </div>
        <a-form-item label="目标部署点位" required>
          <a-select
            v-model:value="formDraft.targetLocationId"
            placeholder="请选择授权点位"
            show-search
            option-filter-prop="label"
          >
            <a-select-option
              v-for="l in createLocationOptions"
              :key="l.id"
              :label="l.name"
              :value="l.id"
            >
              {{ l.name }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="补充说明">
          <a-textarea v-model:value="formDraft.remark" :maxlength="300" :rows="2" placeholder="可选填写紧急原因或规格说明" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 右侧全链路抽屉 -->
    <a-drawer
      v-model:open="drawerOpen"
      :title="activeRow ? `采购全链路 · ${activeRow.request.requestNo}` : '采购详情'"
      width="640"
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
          <a-step title="采购入库" />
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
          <template v-if="activeRow.order">
            <a-descriptions-item label="采购单总金额">{{ formatMoney(activeRow.order.totalAmount) }}</a-descriptions-item>
            <a-descriptions-item label="预计交期">{{ activeRow.order.expectedDeliveryDate || '—' }}</a-descriptions-item>
          </template>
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
              <span>入库进度：<strong>{{ totalInbound }} / {{ totalOrdered }} 台</strong>（待入库 {{ remainingToReceive }} 台）</span>
            </div>

            <template
              v-if="
                activeRow.stage === 'purchasing' &&
                totalInbound === 0 &&
                canAt('request.convert', activeRow.request.targetLocationId ?? null)
              "
            >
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

            <template
              v-if="
                activeRow.stage === 'purchasing' &&
                remainingToReceive > 0 &&
                canAt('order.receive', activeRow.request.targetLocationId ?? null)
              "
            >
              <a-divider orientation="left">登记到货批次入库（待入库 {{ remainingToReceive }} 台）</a-divider>
              <div class="flex flex-col gap-3">
                <div
                  v-for="(line, idx) in activeOrderLines"
                  :key="line.id"
                  class="rounded border border-border p-3"
                >
                  <div class="mb-2 flex items-center justify-between text-xs">
                    <span class="font-medium">明细 #{{ idx + 1 }} · 单价 {{ formatMoney(line.unitPrice) }}</span>
                    <span class="text-muted-foreground">
                      已入 {{ line.inboundQuantity ?? 0 }} / {{ line.quantity }} 台
                    </span>
                  </div>
                  <div
                    v-if="line.quantity - (line.inboundQuantity ?? 0) > 0 && lineDrafts[line.id]"
                    class="grid grid-cols-1 gap-2 md:grid-cols-3"
                  >
                    <div>
                      <div class="mb-1 text-xs text-muted-foreground">生产日期</div>
                      <a-input v-model:value="lineDrafts[line.id]!.producedAt" type="date" />
                    </div>
                    <div>
                      <div class="mb-1 text-xs text-muted-foreground">合格入库</div>
                      <a-input-number
                        v-model:value="lineDrafts[line.id]!.acceptedQuantity"
                        :max="Math.max(0, line.quantity - (line.inboundQuantity ?? 0) - (lineDrafts[line.id]?.rejectedQuantity ?? 0))"
                        :min="0"
                        :precision="0"
                        style="width: 100%"
                      />
                    </div>
                    <div>
                      <div class="mb-1 text-xs text-muted-foreground">拒收台数</div>
                      <a-input-number
                        v-model:value="lineDrafts[line.id]!.rejectedQuantity"
                        :max="Math.max(0, line.quantity - (line.inboundQuantity ?? 0) - (lineDrafts[line.id]?.acceptedQuantity ?? 0))"
                        :min="0"
                        :precision="0"
                        style="width: 100%"
                      />
                    </div>
                    <div v-if="(lineDrafts[line.id]?.rejectedQuantity ?? 0) > 0" class="md:col-span-3">
                      <a-input
                        v-model:value="lineDrafts[line.id]!.rejectionReason"
                        placeholder="请填写拒收原因（必填）"
                      />
                    </div>
                  </div>
                </div>
                <div>
                  <a-button :loading="saving" type="primary" @click="handleReceive(activeRow.order)">
                    确认入库并生成器材编号
                  </a-button>
                </div>
              </div>
            </template>
          </a-card>

          <a-card v-if="activeReceipts.length" size="small" title="历史入库批次记录">
            <template #extra>
              <a-button
                v-if="can('equipment.view')"
                size="small"
                type="link"
                @click="
                  router.push({
                    path: currentRegion ? `/region/${currentRegion.code}/equipment` : '/equipment',
                    query: { status: '20' },
                  })
                "
              >
                前往台账批量启用
              </a-button>
            </template>
            <a-list :data-source="activeReceipts" size="small">
              <template #renderItem="{ item }">
                <a-list-item>
                  <div class="w-full text-xs">
                    <div class="flex justify-between font-medium">
                      <span>批次 #{{ item.id }}</span>
                      <span class="text-muted-foreground">{{ item.receivedAt?.replace('T', ' ').slice(0, 16) }}</span>
                    </div>
                    <div v-for="(b, i) in item.batches" :key="i" class="mt-1 text-muted-foreground">
                      入库 {{ b.acceptedQuantity }} 台
                      <template v-if="b.rejectedQuantity"> · 拒收 {{ b.rejectedQuantity }} 台（{{ b.rejectionReason || '—' }}）</template>
                      <template v-if="b.equipmentNumbers?.length">
                        · 编号：
                        <a
                          v-for="eqNo in b.equipmentNumbers"
                          :key="eqNo"
                          class="mr-1.5 text-primary underline"
                          @click.prevent="
                            router.push({
                              path: currentRegion ? `/region/${currentRegion.code}/equipment` : '/equipment',
                              query: { keyword: eqNo },
                            })
                          "
                        >
                          {{ eqNo }}
                        </a>
                      </template>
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
