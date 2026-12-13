<script lang="ts" setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';

import { Page } from '@vben/common-ui';
import { message, Modal } from 'ant-design-vue';

import { useAuthStore } from '@legacy-admin/stores/auth';
import { useRole } from '@legacy-admin/hooks/useRole';
import { requestResult } from '@shared/src/http';
import { downloadCsv } from '#/utils/csvExport';

import {
  DISPOSITION_LABELS,
  encodeInspectionPhoto,
  extractInspectionDraft,
  fetchEvidenceObjectUrl,
  fetchScopedInspections,
  fetchScopedRemediations,
  fetchScopedTodoCount,
  fetchScopedTodos,
  getRemediation,
  getRemediationAssignees,
  REMEDIATION_EVENT_LABELS,
  remediationEvidenceUrl,
  submitInspection,
  submitRemediationAction,
  type InspectionDraft,
  type InspectionRecord,
  type InspectionResult,
  type RemediationAssignee,
  type RemediationDetail,
  type RemediationDisposition,
  type RemediationStatus,
  type RemediationSummary,
  type TodoView,
} from '#/api/firesafety/inspection';
import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';
import {
  findRegionByCode,
  getBuildingOptions,
  getFloorOptions,
} from '#/utils/spatial';

import {
  canExecuteRemediationWork,
  deriveRemediationStep,
  PRIORITY_TAG_META,
  REMEDIATION_STATUS_META,
  type InspectionStageKey,
} from './inspectionHelpers';

defineOptions({ name: 'InspectionRemediationPage' });

const route = useRoute();
const router = useRouter();
const authStore = useAuthStore();
const { can, canAt } = useRole();

const loading = ref(false);
const saving = ref(false);
const error = ref('');
const regions = ref<RegionNode[]>([]);

const activeStage = ref<InspectionStageKey>('todo');
const selectedBuilding = ref<string | undefined>(undefined);
const selectedFloor = ref<string | undefined>(undefined);
const todoStatus = ref<number | undefined>(0);
const todoPriority = ref<number | undefined>(undefined);
const recordResult = ref<number | undefined>(undefined);
const remediationStatusFilter = ref<RemediationStatus | undefined>(undefined);
const onlyOverdueRemediation = ref(false);
const scanningTodos = ref(false);

async function handleScanTodos() {
  scanningTodos.value = true;
  try {
    await requestResult('/api/todos/scan', { method: 'POST' });
    message.success('已完成到期提醒扫描');
    await loadStageData(1);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '触发到期扫描失败');
  } finally {
    scanningTodos.value = false;
  }
}

function handleExportInspectionCsv() {
  const dateStr = localToday();
  if (activeStage.value === 'todo') {
    downloadCsv(
      `待巡检待办_${dateStr}.csv`,
      ['器材编号', '器材型号', '部署点位', '截止日期', '优先级', '状态'],
      todos.value.map((t) => [
        t.equipmentNo ?? '',
        t.modelName ?? '',
        t.locationName ?? '',
        t.dueDate ?? '',
        PRIORITY_TAG_META[t.priority]?.label ?? String(t.priority),
        t.status === 0 ? '待处理' : '已处理',
      ]),
    );
  } else if (activeStage.value === 'records') {
    downloadCsv(
      `巡检记录_${dateStr}.csv`,
      ['记录ID', '器材ID', '巡检时间', '巡检结论', '异常说明'],
      records.value.map((r) => [
        r.id,
        r.itemId,
        r.inspectedAt ?? '',
        r.result === 1 ? '正常' : '异常',
        r.anomalyDesc ?? '',
      ]),
    );
  } else {
    downloadCsv(
      `巡检整改_${dateStr}.csv`,
      ['整改单ID', '器材编号', '部署点位', '处置方式', '责任人', '整改期限', '状态', '异常描述'],
      remediations.value.map((rem) => [
        rem.id,
        rem.equipmentNo,
        rem.locationName ?? '',
        rem.disposition ?? '',
        rem.assigneeName ?? '',
        rem.dueDate ?? '',
        REMEDIATION_STATUS_META[rem.status]?.label ?? rem.status,
        rem.anomalyDescription ?? '',
      ]),
    );
  }
}

const currentPage = ref(1);
const pageSize = ref(10);
const total = ref(0);
let loadSeq = 0;

const stageCounts = reactive<Record<InspectionStageKey, number>>({
  records: 0,
  remediation: 0,
  review: 0,
  todo: 0,
});

const todos = ref<TodoView[]>([]);
const records = ref<InspectionRecord[]>([]);
const remediations = ref<RemediationSummary[]>([]);

// 巡检提交弹窗
const inspectOpen = ref(false);
const activeTodo = ref<TodoView | null>(null);
const inspectResult = ref<InspectionResult>(1);
const inspectNote = ref('');
const inspectPhotoFile = ref<File | null>(null);
const draftFile = ref<File | null>(null);
const extracting = ref(false);
const draftResult = ref<InspectionDraft | null>(null);
const draftSource = ref<'AGENT_DRAFT' | undefined>(undefined);
let draftAbort: AbortController | undefined;

// 右侧整改全流程抽屉
const drawerOpen = ref(false);
const detailLoading = ref(false);
const activeRemediationId = ref<null | number>(null);
const remediationDetail = ref<RemediationDetail | null>(null);
const assignees = ref<RemediationAssignee[]>([]);
const evidenceUrls = ref<Record<number, string>>({});

function localToday(): string {
  const d = new Date();
  const y = d.getFullYear();
  const m = String(d.getMonth() + 1).padStart(2, '0');
  const day = String(d.getDate()).padStart(2, '0');
  return `${y}-${m}-${day}`;
}

const fileInputKey = ref(0);
const showReassignForm = ref(false);

const assignForm = reactive({
  assigneeId: undefined as number | undefined,
  disposition: 'ONSITE' as RemediationDisposition,
  dueDate: localToday(),
  note: '',
});
const workForm = reactive({
  cost: undefined as number | undefined,
  maintenanceType: 1,
  note: '',
  photoFile: null as File | null,
  vendor: '',
});
const scrapForm = reactive({
  note: '',
});
const reviewForm = reactive({
  note: '',
  photoFile: null as File | null,
});

const lastRectifierId = computed<null | number>(() => {
  const events = remediationDetail.value?.events ?? [];
  for (let i = events.length - 1; i >= 0; i--) {
    const ev = events[i];
    if (ev?.eventType === 'REMEDIATION_RECTIFIED' && ev.operatorId != null) {
      return ev.operatorId;
    }
  }
  return null;
});

const isSelfRectified = computed(
  () =>
    lastRectifierId.value != null &&
    currentBusinessUserId.value != null &&
    lastRectifierId.value === currentBusinessUserId.value,
);

const routeRegionCode = computed(() => (route.meta.regionCode as string | undefined) ?? '');
const currentRegion = computed(() => findRegionByCode(regions.value, routeRegionCode.value));
const activeRegionId = computed(() => currentRegion.value?.id ?? null);

const buildingOptions = computed(() => getBuildingOptions(regions.value, routeRegionCode.value));
const floorOptions = computed(() => getFloorOptions(buildingOptions.value, selectedBuilding.value));

const currentBusinessUserId = computed(() => authStore.user?.businessUserId ?? null);

const todoColumns = [
  { dataIndex: 'equipmentNo', key: 'equipmentNo', title: '器材编号', width: 140 },
  { dataIndex: 'modelName', key: 'modelName', title: '器材型号', width: 160 },
  { dataIndex: 'locationName', key: 'locationName', title: '部署点位', width: 160 },
  { dataIndex: 'dueDate', key: 'dueDate', title: '截止日期', width: 120 },
  { key: 'priority', title: '优先级', width: 120 },
  { key: 'status', title: '状态', width: 100 },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 130 },
];

const recordColumns = [
  { dataIndex: 'id', key: 'id', title: '记录 ID', width: 90 },
  { dataIndex: 'itemId', key: 'itemId', title: '器材 ID', width: 95 },
  { dataIndex: 'inspectedAt', key: 'inspectedAt', title: '巡检时间', width: 170 },
  { key: 'result', title: '巡检结论', width: 110 },
  { dataIndex: 'anomalyDesc', key: 'anomalyDesc', title: '异常说明', ellipsis: true },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 130 },
];

const remediationColumns = [
  { dataIndex: 'id', key: 'id', title: '整改单', width: 90 },
  { dataIndex: 'equipmentNo', key: 'equipmentNo', title: '器材编号', width: 140 },
  { dataIndex: 'locationName', key: 'locationName', title: '部署点位', width: 150 },
  { dataIndex: 'anomalyDescription', key: 'anomalyDescription', title: '异常描述', ellipsis: true },
  { key: 'disposition', title: '处置方式', width: 110 },
  { dataIndex: 'assigneeName', key: 'assigneeName', title: '责任人', width: 110 },
  { dataIndex: 'dueDate', key: 'dueDate', title: '期限', width: 115 },
  { key: 'status', title: '状态', width: 120 },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 120 },
];

function clearEvidenceUrls() {
  for (const url of Object.values(evidenceUrls.value)) {
    URL.revokeObjectURL(url);
  }
  evidenceUrls.value = {};
}

async function refreshStageCounts() {
  const spatial = {
    building: selectedBuilding.value ?? null,
    floor: selectedFloor.value ?? null,
    regionId: activeRegionId.value,
  };
  const [todoCnt, recRes, remRes, revRes] = await Promise.all([
    can('todo.view')
      ? fetchScopedTodoCount({ ...spatial, todoType: 'INSPECTION' }).catch(() => 0)
      : Promise.resolve(0),
    can('inspection.view')
      ? fetchScopedInspections({ ...spatial, current: 1, size: 1 }).catch(() => ({ total: 0 }))
      : Promise.resolve({ total: 0 }),
    can('remediation.view')
      ? fetchScopedRemediations({ ...spatial, current: 1, open: true, size: 1 }).catch(() => ({
          total: 0,
        }))
      : Promise.resolve({ total: 0 }),
    can('remediation.view')
      ? fetchScopedRemediations({ ...spatial, current: 1, size: 1, status: 'REVIEW' }).catch(
          () => ({ total: 0 }),
        )
      : Promise.resolve({ total: 0 }),
  ]);
  stageCounts.todo = todoCnt;
  stageCounts.records = recRes.total ?? 0;
  stageCounts.remediation = remRes.total ?? 0;
  stageCounts.review = revRes.total ?? 0;
}

async function loadStageData(page = currentPage.value) {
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

    if (activeStage.value === 'todo' && can('todo.view')) {
      const res = await fetchScopedTodos({
        ...spatial,
        current: page,
        priority: todoPriority.value ?? null,
        size: pageSize.value,
        status: todoStatus.value ?? null,
        todoType: 'INSPECTION',
      });
      if (seq !== loadSeq) return;
      todos.value = res.records ?? [];
      total.value = res.total ?? 0;
      currentPage.value = res.current ?? page;
    } else if (activeStage.value === 'records' && can('inspection.view')) {
      const itemId = typeof route.query.itemId === 'string' && route.query.itemId
        ? Number(route.query.itemId)
        : null;
      const res = await fetchScopedInspections({
        ...spatial,
        current: page,
        itemId,
        result: recordResult.value ?? null,
        size: pageSize.value,
      });
      if (seq !== loadSeq) return;
      records.value = res.records ?? [];
      total.value = res.total ?? 0;
      currentPage.value = res.current ?? page;
    } else if (can('remediation.view')) {
      const itemId = typeof route.query.itemId === 'string' && route.query.itemId
        ? Number(route.query.itemId)
        : null;
      const statusParam =
        activeStage.value === 'review' ? 'REVIEW' : remediationStatusFilter.value;
      const res = await fetchScopedRemediations({
        ...spatial,
        current: page,
        itemId,
        overdue: activeStage.value === 'remediation' && onlyOverdueRemediation.value ? true : undefined,
        open: activeStage.value === 'remediation' && !statusParam ? true : undefined,
        size: pageSize.value,
        status: statusParam,
      });
      if (seq !== loadSeq) return;
      remediations.value = res.records ?? [];
      total.value = res.total ?? 0;
      currentPage.value = res.current ?? page;
    }

    await refreshStageCounts();
  } catch (cause) {
    if (seq === loadSeq) {
      error.value = cause instanceof Error ? cause.message : '加载巡检与整改数据失败';
    }
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

function switchStage(stage: InspectionStageKey) {
  activeStage.value = stage;
  currentPage.value = 1;
  void loadStageData(1);
}

function openInspectModal(todo: TodoView) {
  activeTodo.value = todo;
  inspectResult.value = 1;
  inspectNote.value = '';
  inspectPhotoFile.value = null;
  draftFile.value = null;
  draftResult.value = null;
  draftSource.value = undefined;
  inspectOpen.value = true;
}

async function handleExtractDraft() {
  if (!activeTodo.value?.equipmentNo || !draftFile.value) {
    message.warning('请先选择检验报告文件');
    return;
  }
  draftAbort?.abort();
  draftAbort = new AbortController();
  extracting.value = true;
  try {
    const res = await extractInspectionDraft(
      activeTodo.value.equipmentNo,
      draftFile.value,
      draftAbort.signal,
    );
    draftResult.value = res;
    if (res.message) message.info(res.message);
  } catch (cause) {
    if (!draftAbort.signal.aborted) {
      message.error(cause instanceof Error ? cause.message : '报告提取失败');
    }
  } finally {
    extracting.value = false;
  }
}

function applyDraft() {
  if (!draftResult.value) return;
  if (draftResult.value.result === 1 || draftResult.value.result === 2) {
    inspectResult.value = draftResult.value.result;
  }
  if (draftResult.value.anomaly_desc) {
    inspectNote.value = draftResult.value.anomaly_desc;
  }
  draftSource.value = 'AGENT_DRAFT';
  message.success('已预填报告草稿，请核对后提交');
}

async function submitInspectModal() {
  if (!activeTodo.value) return;
  if (inspectResult.value === 2 && !inspectNote.value.trim()) {
    message.warning('巡检异常时必须填写异常说明');
    return;
  }
  saving.value = true;
  try {
    const photoBase64 = await encodeInspectionPhoto(inspectPhotoFile.value);
    const created = await submitInspection({
      anomalyDesc: inspectResult.value === 2 ? inspectNote.value.trim() : undefined,
      itemId: activeTodo.value.itemId,
      photoBase64,
      result: inspectResult.value,
      source: draftSource.value,
      todoId: activeTodo.value.id,
    });
    message.success(
      created.remediationId
        ? `巡检异常已登记并生成整改单 #${created.remediationId}`
        : '巡检已提交，待办已关闭',
    );
    inspectOpen.value = false;
    await loadStageData(currentPage.value);
    if (created.remediationId) {
      await openRemediationDrawer(created.remediationId);
    }
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '提交巡检失败');
  } finally {
    saving.value = false;
  }
}

async function openRemediationDrawer(id: number) {
  activeRemediationId.value = id;
  drawerOpen.value = true;
  detailLoading.value = true;
  clearEvidenceUrls();
  assignees.value = [];
  showReassignForm.value = false;
  assignForm.dueDate = localToday();
  assignForm.note = '';
  workForm.note = '';
  workForm.photoFile = null;
  workForm.maintenanceType = 1;
  workForm.vendor = '';
  workForm.cost = undefined;
  scrapForm.note = '';
  reviewForm.note = '';
  reviewForm.photoFile = null;
  fileInputKey.value += 1;
  try {
    const detail = await getRemediation(id);
    remediationDetail.value = detail;
    const rem = detail.remediation;
    if (
      (rem.status === 'REPORTED' || rem.status === 'ASSIGNED') &&
      canAt('remediation.assign', rem.locationId ?? null)
    ) {
      assignees.value = await getRemediationAssignees(id).catch(() => []);
      assignForm.assigneeId = rem.assigneeId ?? assignees.value[0]?.id;
      if (rem.disposition) assignForm.disposition = rem.disposition;
      if (rem.dueDate) assignForm.dueDate = rem.dueDate;
    }
    for (const ev of detail.events) {
      if (ev.evidenceId != null) {
        fetchEvidenceObjectUrl(remediationEvidenceUrl(id, ev.evidenceId))
          .then((url) => {
            evidenceUrls.value[ev.evidenceId!] = url;
          })
          .catch(() => undefined);
      }
    }
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '加载整改详情失败');
    remediationDetail.value = null;
  } finally {
    detailLoading.value = false;
  }
}

async function openRemediationByInspection(inspectionId: number) {
  try {
    const res = await fetchScopedRemediations({ current: 1, inspectionId, size: 1 });
    const target = res.records?.[0];
    if (target) {
      await openRemediationDrawer(target.id);
    } else {
      message.info('该巡检记录未关联整改单');
    }
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '查询关联整改单失败');
  }
}

async function handleAssign() {
  if (!remediationDetail.value) return;
  if (!assignForm.assigneeId) {
    message.warning('请选择整改责任人');
    return;
  }
  if (!assignForm.note.trim()) {
    message.warning('请填写分派处置说明');
    return;
  }
  saving.value = true;
  try {
    await submitRemediationAction(remediationDetail.value.remediation.id, 'assign', {
      assigneeId: assignForm.assigneeId,
      disposition: assignForm.disposition,
      dueDate: assignForm.dueDate,
      note: assignForm.note.trim(),
    });
    message.success('已分派整改责任人');
    await openRemediationDrawer(remediationDetail.value.remediation.id);
    await loadStageData(currentPage.value);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '分派失败');
  } finally {
    saving.value = false;
  }
}

async function handleWorkSubmit() {
  if (!remediationDetail.value) return;
  if (!workForm.note.trim()) {
    message.warning('请填写整改处置说明');
    return;
  }
  const isMaintenance = remediationDetail.value.remediation.disposition === 'MAINTENANCE';
  if (isMaintenance && !workForm.vendor.trim()) {
    message.warning('送维保整改提交复验时必须填写维保执行方');
    return;
  }
  saving.value = true;
  try {
    const photoBase64 = await encodeInspectionPhoto(workForm.photoFile);
    await submitRemediationAction(remediationDetail.value.remediation.id, 'work', {
      note: workForm.note.trim(),
      photoBase64,
      ...(isMaintenance
        ? {
            cost: workForm.cost ?? undefined,
            maintenanceType: workForm.maintenanceType,
            vendor: workForm.vendor.trim(),
          }
        : {}),
    });
    message.success('整改结果已提交，进入待复验');
    await openRemediationDrawer(remediationDetail.value.remediation.id);
    await loadStageData(currentPage.value);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '提交整改失败');
  } finally {
    saving.value = false;
  }
}

function handleReferScrap() {
  if (!remediationDetail.value) return;
  const id = remediationDetail.value.remediation.id;
  Modal.confirm({
    content: '确认将该异常器材由整改转入「报批报废」流程吗？转出后器材将进入待报废阶段。',
    okType: 'danger',
    title: '确认转报批报废',
    async onOk() {
      saving.value = true;
      try {
        await submitRemediationAction(id, 'refer-scrap', {
          note: scrapForm.note.trim() || '整改评估不可修复，转报批报废',
        });
        message.success('已转入报批报废流程');
        await openRemediationDrawer(id);
        await loadStageData(currentPage.value);
      } catch (cause) {
        message.error(cause instanceof Error ? cause.message : '转报废失败');
      } finally {
        saving.value = false;
      }
    },
  });
}

async function handleReview(passed: boolean) {
  if (!remediationDetail.value) return;
  if (!passed && !reviewForm.note.trim()) {
    message.warning('复核退回时必须填写退回原因');
    return;
  }
  const run = async () => {
    saving.value = true;
    try {
      const photoBase64 = await encodeInspectionPhoto(reviewForm.photoFile);
      await submitRemediationAction(remediationDetail.value!.remediation.id, 'review', {
        note: reviewForm.note.trim() || (passed ? '复核通过，恢复可用' : ''),
        passed,
        photoBase64,
      });
      message.success(passed ? '复核通过，器材已恢复可用' : '已退回责任人重新整改');
      await openRemediationDrawer(remediationDetail.value!.remediation.id);
      await loadStageData(currentPage.value);
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : '复核操作失败');
    } finally {
      saving.value = false;
    }
  };

  if (!passed) {
    Modal.confirm({
      content: `确定退回整改单 #${remediationDetail.value.remediation.id} 重新处置吗？`,
      okType: 'danger',
      title: '确认退回整改',
      onOk: run,
    });
  } else {
    await run();
  }
}

function applyRouteDeepLink() {
  const q = route.query;
  if (
    typeof q.stage === 'string' &&
    ['records', 'remediation', 'review', 'todo'].includes(q.stage)
  ) {
    activeStage.value = q.stage as InspectionStageKey;
  }
  if (typeof q.caseId === 'string' && q.caseId) {
    const cid = Number(q.caseId);
    if (!Number.isNaN(cid) && cid > 0) {
      activeStage.value = 'remediation';
      void openRemediationDrawer(cid);
    }
  }
}

watch(selectedBuilding, () => {
  selectedFloor.value = undefined;
  currentPage.value = 1;
  void loadStageData(1);
});

watch(selectedFloor, () => {
  currentPage.value = 1;
  void loadStageData(1);
});

watch(routeRegionCode, () => {
  selectedBuilding.value = undefined;
  selectedFloor.value = undefined;
  currentPage.value = 1;
  void loadStageData(1);
});

watch(
  () => route.query,
  () => {
    applyRouteDeepLink();
    void loadStageData(1);
  },
);

onMounted(async () => {
  applyRouteDeepLink();
  await loadStageData(1);
});

onBeforeUnmount(() => {
  draftAbort?.abort();
  clearEvidenceUrls();
});
</script>

<template>
  <Page
    :description="
      currentRegion
        ? `${currentRegion.name} · 待巡检待办 → 巡检记录 → 异常整改 → 复核闭合全流程`
        : '待巡检待办 → 巡检记录 → 异常整改 → 复核闭合全流程'
    "
    auto-content-height
    title="巡检与整改"
  >
    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" @close="error = ''">
      <template #action>
        <a-button size="small" @click="loadStageData(currentPage)">重试</a-button>
      </template>
    </a-alert>

    <!-- 4 阶段汇总卡片 -->
    <div class="mb-4 grid grid-cols-2 gap-3 md:grid-cols-4">
      <a-card
        :class="{ 'border-primary': activeStage === 'todo' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('todo')"
      >
        <div class="text-xs text-muted-foreground">① 待巡检待办</div>
        <div class="mt-1 text-2xl font-semibold text-amber-500">{{ stageCounts.todo }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeStage === 'records' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('records')"
      >
        <div class="text-xs text-muted-foreground">② 巡检记录</div>
        <div class="mt-1 text-2xl font-semibold text-blue-500">{{ stageCounts.records }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeStage === 'remediation' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('remediation')"
      >
        <div class="text-xs text-muted-foreground">③ 巡检整改中</div>
        <div class="mt-1 text-2xl font-semibold text-red-500">{{ stageCounts.remediation }}</div>
      </a-card>
      <a-card
        :class="{ 'border-primary': activeStage === 'review' }"
        class="cursor-pointer"
        hoverable
        size="small"
        @click="switchStage('review')"
      >
        <div class="text-xs text-muted-foreground">④ 待复核确认</div>
        <div class="mt-1 text-2xl font-semibold text-cyan-500">{{ stageCounts.review }}</div>
      </a-card>
    </div>

    <!-- 筛选栏 -->
    <a-card class="mb-4" size="small">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <a-space wrap>
          <a-tag v-if="currentRegion" color="blue">片区：{{ currentRegion.name }}</a-tag>
          <a-select v-model:value="selectedBuilding" allow-clear placeholder="筛选楼栋" style="width: 140px">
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

          <template v-if="activeStage === 'todo'">
            <a-select v-model:value="todoStatus" allow-clear placeholder="待办状态" style="width: 115px" @change="loadStageData(1)">
              <a-select-option :value="0">待处理</a-select-option>
              <a-select-option :value="1">已处理</a-select-option>
            </a-select>
            <a-select v-model:value="todoPriority" allow-clear placeholder="优先级" style="width: 125px" @change="loadStageData(1)">
              <a-select-option v-for="(meta, p) in PRIORITY_TAG_META" :key="p" :value="Number(p)">
                {{ meta.label }}
              </a-select-option>
            </a-select>
          </template>

          <template v-else-if="activeStage === 'records'">
            <a-select v-model:value="recordResult" allow-clear placeholder="巡检结论" style="width: 120px" @change="loadStageData(1)">
              <a-select-option :value="1">正常</a-select-option>
              <a-select-option :value="2">异常</a-select-option>
            </a-select>
          </template>

          <template v-else-if="activeStage === 'remediation'">
            <a-select
              v-model:value="remediationStatusFilter"
              allow-clear
              placeholder="整改状态"
              style="width: 140px"
              @change="loadStageData(1)"
            >
              <a-select-option v-for="(meta, st) in REMEDIATION_STATUS_META" :key="st" :value="st">
                {{ meta.label }}
              </a-select-option>
            </a-select>
            <a-checkbox
              v-model:checked="onlyOverdueRemediation"
              @change="loadStageData(1)"
            >
              仅看超期
            </a-checkbox>
          </template>

          <a-button :loading="loading" @click="loadStageData(1)">刷新</a-button>
          <a-button @click="handleExportInspectionCsv">导出 CSV</a-button>
          <a-button
            v-if="can('masterdata.manage')"
            :loading="scanningTodos"
            @click="handleScanTodos"
          >
            扫描到期提醒
          </a-button>
        </a-space>

        <a-button v-if="can('inspection.view')" type="primary" @click="router.push('/mobile-inspection')">
          前往扫码巡检
        </a-button>
      </div>
    </a-card>

    <!-- 各阶段分页表格 -->
    <a-card>
      <a-table
        v-if="activeStage === 'todo'"
        :columns="todoColumns"
        :data-source="todos"
        :loading="loading"
        :pagination="{ current: currentPage, pageSize, total, showSizeChanger: true }"
        :scroll="{ x: 960 }"
        row-key="id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; loadStageData(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'priority'">
            <a-tag :color="PRIORITY_TAG_META[record.priority]?.color || 'default'">
              {{ PRIORITY_TAG_META[record.priority]?.label || `P${record.priority}` }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="record.status === 0 ? 'warning' : 'success'">
              {{ record.status === 0 ? '待处理' : '已处理' }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-button
              v-if="record.status === 0 && canAt('inspection.submit', record.locationId ?? null)"
              size="small"
              type="primary"
              @click="openInspectModal(record as TodoView)"
            >
              记录巡检
            </a-button>
          </template>
        </template>
      </a-table>

      <a-table
        v-else-if="activeStage === 'records'"
        :columns="recordColumns"
        :data-source="records"
        :loading="loading"
        :pagination="{ current: currentPage, pageSize, total, showSizeChanger: true }"
        :scroll="{ x: 860 }"
        row-key="id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; loadStageData(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'inspectedAt'">
            {{ record.inspectedAt?.replace('T', ' ').slice(0, 16) || '—' }}
          </template>
          <template v-else-if="column.key === 'result'">
            <a-tag :color="record.result === 1 ? 'success' : 'error'">
              {{ record.result === 1 ? '正常' : '异常' }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-button
              v-if="record.result === 2 && can('remediation.view')"
              size="small"
              type="link"
              @click="openRemediationByInspection(record.id)"
            >
              查看整改
            </a-button>
            <span v-else class="text-xs text-muted-foreground">正常已留痕</span>
          </template>
        </template>
      </a-table>

      <a-table
        v-else
        :columns="remediationColumns"
        :data-source="remediations"
        :loading="loading"
        :pagination="{ current: currentPage, pageSize, total, showSizeChanger: true }"
        :scroll="{ x: 1080 }"
        row-key="id"
        size="middle"
        @change="(p: any) => { pageSize = p.pageSize || 10; loadStageData(p.current || 1); }"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'disposition'">
            {{ record.disposition ? DISPOSITION_LABELS[record.disposition as RemediationDisposition] : '待指定' }}
          </template>
          <template v-else-if="column.key === 'status'">
            <a-tag :color="REMEDIATION_STATUS_META[record.status as RemediationStatus]?.color || 'default'">
              {{ REMEDIATION_STATUS_META[record.status as RemediationStatus]?.label || record.status }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-button size="small" type="link" @click="openRemediationDrawer(record.id)">处理与详情</a-button>
          </template>
        </template>
      </a-table>
    </a-card>

    <!-- 记录巡检弹窗 -->
    <a-modal
      v-model:open="inspectOpen"
      :confirm-loading="saving"
      :title="activeTodo ? `记录巡检 · ${activeTodo.equipmentNo || ''}` : '记录巡检'"
      width="560"
      @ok="submitInspectModal"
    >
      <div class="mb-4 rounded-lg border border-border p-3">
        <div class="mb-2 text-xs font-medium text-muted-foreground">可选：上传检验报告由 AI 提取草稿（仅预填，不自动提交）</div>
        <div class="flex flex-wrap items-center gap-2">
          <input
            accept=".txt,.pdf"
            type="file"
            @change="(e: Event) => { draftFile = (e.target as HTMLInputElement).files?.[0] ?? null; }"
          />
          <a-button :disabled="!draftFile" :loading="extracting" size="small" @click="handleExtractDraft">
            提取报告
          </a-button>
          <a-button v-if="draftResult" size="small" type="primary" ghost @click="applyDraft">
            采用草稿
          </a-button>
        </div>
        <div v-if="draftResult?.evidence" class="mt-2 text-xs text-muted-foreground">
          依据：{{ draftResult.evidence }}
        </div>
      </div>

      <a-form layout="vertical">
        <a-form-item label="外观与指示检查结论" required>
          <a-radio-group v-model:value="inspectResult">
            <a-radio :value="1">正常（顺延下次检验周期）</a-radio>
            <a-radio :value="2">异常（自动登记整改并暂停可用）</a-radio>
          </a-radio-group>
        </a-form-item>
        <a-form-item v-if="inspectResult === 2" label="异常情况说明" required>
          <a-textarea
            v-model:value="inspectNote"
            :maxlength="500"
            :rows="3"
            placeholder="请描述外观破损、压力异常或配件缺失情况"
          />
        </a-form-item>
        <a-form-item label="现场照片（JPEG/PNG，≤ 2 MB，选填）">
          <input
            accept="image/jpeg,image/png"
            type="file"
            @change="(e: Event) => { inspectPhotoFile = (e.target as HTMLInputElement).files?.[0] ?? null; }"
          />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 右侧整改闭环抽屉 -->
    <a-drawer
      v-model:open="drawerOpen"
      :title="remediationDetail ? `巡检整改 #${remediationDetail.remediation.id}` : '整改详情'"
      width="640"
    >
      <a-spin :spinning="detailLoading">
        <template v-if="remediationDetail">
          <a-steps
            :current="deriveRemediationStep(remediationDetail.remediation.status)"
            :status="
              remediationDetail.remediation.status === 'RESOLVED' ||
              remediationDetail.remediation.status === 'REFERRED_SCRAP'
                ? 'finish'
                : 'process'
            "
            class="mb-5"
            size="small"
          >
            <a-step title="异常登记" />
            <a-step title="分派整改" />
            <a-step title="提交复验" />
            <a-step title="复核闭合" />
          </a-steps>

          <a-descriptions :column="2" bordered class="mb-4" size="small">
            <a-descriptions-item label="器材编号">{{ remediationDetail.remediation.equipmentNo }}</a-descriptions-item>
            <a-descriptions-item label="当前状态">
              <a-tag :color="REMEDIATION_STATUS_META[remediationDetail.remediation.status]?.color || 'default'">
                {{ REMEDIATION_STATUS_META[remediationDetail.remediation.status]?.label }}
              </a-tag>
            </a-descriptions-item>
            <a-descriptions-item label="部署点位">{{ remediationDetail.remediation.locationName || '—' }}</a-descriptions-item>
            <a-descriptions-item label="处置方式">
              {{
                remediationDetail.remediation.disposition
                  ? DISPOSITION_LABELS[remediationDetail.remediation.disposition]
                  : '待安全员指定'
              }}
            </a-descriptions-item>
            <a-descriptions-item label="责任人">{{ remediationDetail.remediation.assigneeName || '—' }}</a-descriptions-item>
            <a-descriptions-item label="整改期限">{{ remediationDetail.remediation.dueDate || '—' }}</a-descriptions-item>
            <a-descriptions-item :span="2" label="异常描述">
              {{ remediationDetail.remediation.anomalyDescription }}
            </a-descriptions-item>
          </a-descriptions>

          <!-- 状态 1：待分派（或已分派状态支持改派/变更处置方式） -->
          <a-card
            v-if="
              (remediationDetail.remediation.status === 'REPORTED' || showReassignForm) &&
              canAt('remediation.assign', remediationDetail.remediation.locationId ?? null)
            "
            class="mb-4"
            size="small"
            :title="remediationDetail.remediation.status === 'REPORTED' ? '分派整改处置' : '重新分派 / 变更处置方式'"
          >
            <a-form layout="vertical">
              <div class="grid grid-cols-1 gap-3 md:grid-cols-3">
                <a-form-item label="处置方式" required>
                  <a-select v-model:value="assignForm.disposition">
                    <a-select-option value="ONSITE">现场整改</a-select-option>
                    <a-select-option value="MAINTENANCE">送维保</a-select-option>
                    <a-select-option value="SCRAP">报批报废</a-select-option>
                  </a-select>
                </a-form-item>
                <a-form-item label="责任人" required>
                  <a-select v-model:value="assignForm.assigneeId" placeholder="选择责任人">
                    <a-select-option v-for="a in assignees" :key="a.id" :value="a.id">{{ a.name }}</a-select-option>
                  </a-select>
                </a-form-item>
                <a-form-item label="截止日期" required>
                  <a-input v-model:value="assignForm.dueDate" type="date" />
                </a-form-item>
              </div>
              <a-form-item label="分派与处置说明" required>
                <a-textarea
                  v-model:value="assignForm.note"
                  :maxlength="500"
                  :rows="2"
                  placeholder="请说明整改要求、更换部件或处置注意事项"
                />
              </a-form-item>
              <a-space>
                <a-button :loading="saving" type="primary" @click="handleAssign">确认分派</a-button>
                <a-button v-if="showReassignForm" @click="showReassignForm = false">取消</a-button>
              </a-space>
            </a-form>
          </a-card>

          <div
            v-if="
              remediationDetail.remediation.status === 'ASSIGNED' &&
              !showReassignForm &&
              canAt('remediation.assign', remediationDetail.remediation.locationId ?? null)
            "
            class="mb-3 flex justify-end"
          >
            <a-button size="small" @click="showReassignForm = true">改派责任人 / 变更处置方式</a-button>
          </div>

          <!-- 状态 2A：安全员确认转入报批报废（与责任人权限解耦，解除死锁） -->
          <a-card
            v-if="
              remediationDetail.remediation.status === 'ASSIGNED' &&
              remediationDetail.remediation.disposition === 'SCRAP' &&
              canAt('remediation.review', remediationDetail.remediation.locationId ?? null)
            "
            class="mb-4"
            size="small"
            title="安全员确认转入报批报废"
          >
            <a-form layout="vertical">
              <a-form-item label="转报废评估说明">
                <a-textarea
                  v-model:value="scrapForm.note"
                  :maxlength="500"
                  :rows="2"
                  placeholder="选填，默认记录为「整改评估不可修复，转报批报废」"
                />
              </a-form-item>
              <a-button :loading="saving" danger @click="handleReferScrap">转入报批报废</a-button>
            </a-form>
          </a-card>

          <!-- 状态 2B：待整改（现场整改 / 送维保） -->
          <a-card
            v-if="
              remediationDetail.remediation.disposition !== 'SCRAP' &&
              canExecuteRemediationWork(
                remediationDetail.remediation,
                currentBusinessUserId,
                canAt,
              )
            "
            class="mb-4"
            size="small"
            title="提交整改处置"
          >
            <a-form layout="vertical">
              <template v-if="remediationDetail.remediation.disposition === 'MAINTENANCE'">
                <div class="grid grid-cols-1 gap-3 md:grid-cols-3">
                  <a-form-item label="维保类型" required>
                    <a-select v-model:value="workForm.maintenanceType">
                      <a-select-option :value="1">定期维保</a-select-option>
                      <a-select-option :value="2">充装/换药</a-select-option>
                      <a-select-option :value="3">水压试验</a-select-option>
                      <a-select-option :value="4">部件更换</a-select-option>
                    </a-select>
                  </a-form-item>
                  <a-form-item label="维保执行方" required>
                    <a-input v-model:value="workForm.vendor" :maxlength="100" placeholder="填写维保服务商名称" />
                  </a-form-item>
                  <a-form-item label="维保费用（元）">
                    <a-input-number
                      v-model:value="workForm.cost"
                      :min="0"
                      :precision="2"
                      style="width: 100%"
                    />
                  </a-form-item>
                </div>
              </template>
              <a-form-item label="处置结果说明" required>
                <a-textarea v-model:value="workForm.note" :maxlength="500" :rows="3" placeholder="填写已完成的修复/换件/送维保情况" />
              </a-form-item>
              <a-form-item label="整改后证据照片（≤ 2 MB，选填）">
                <input
                  :key="`work-${fileInputKey}`"
                  accept="image/jpeg,image/png"
                  type="file"
                  @change="(e: Event) => { workForm.photoFile = (e.target as HTMLInputElement).files?.[0] ?? null; }"
                />
              </a-form-item>
              <a-button :loading="saving" type="primary" @click="handleWorkSubmit">
                提交复验
              </a-button>
            </a-form>
          </a-card>

          <!-- 状态 3：待复验（含职责分离 SoD 校验 + 证据上传） -->
          <a-card
            v-if="
              remediationDetail.remediation.status === 'REVIEW' &&
              canAt('remediation.review', remediationDetail.remediation.locationId ?? null)
            "
            class="mb-4"
            size="small"
            title="复核确认"
          >
            <a-alert
              v-if="isSelfRectified"
              message="职责分离限制：您是本次整改结果的提交人，复核确认须由其他具备复核权限的人员执行。"
              show-icon
              type="warning"
            />
            <a-form v-else layout="vertical">
              <a-form-item label="复核意见（退回时必填）">
                <a-textarea v-model:value="reviewForm.note" :maxlength="500" :rows="2" placeholder="填写复核结论或退回原因" />
              </a-form-item>
              <a-form-item label="复核现场照片（≤ 2 MB，选填）">
                <input
                  :key="`review-${fileInputKey}`"
                  accept="image/jpeg,image/png"
                  type="file"
                  @change="(e: Event) => { reviewForm.photoFile = (e.target as HTMLInputElement).files?.[0] ?? null; }"
                />
              </a-form-item>
              <a-space>
                <a-button :loading="saving" type="primary" @click="handleReview(true)">
                  复核通过并恢复可用
                </a-button>
                <a-button :loading="saving" danger @click="handleReview(false)">
                  退回重新整改
                </a-button>
              </a-space>
            </a-form>
          </a-card>

          <div class="mb-2 text-sm font-medium">处置履历（{{ remediationDetail.events.length }}）</div>
          <a-timeline class="mt-3">
            <a-timeline-item v-for="ev in remediationDetail.events" :key="ev.id">
              <div class="flex items-center justify-between text-sm">
                <span class="font-medium">{{ REMEDIATION_EVENT_LABELS[ev.eventType] || ev.eventType }}</span>
                <span class="text-xs text-muted-foreground">
                  {{ ev.operatorName || '系统' }} · {{ ev.occurredAt?.replace('T', ' ').slice(0, 16) }}
                </span>
              </div>
              <div v-if="ev.detail" class="mt-1 text-xs text-muted-foreground">{{ ev.detail }}</div>
              <img
                v-if="ev.evidenceId != null && evidenceUrls[ev.evidenceId]"
                :src="evidenceUrls[ev.evidenceId]"
                alt="整改证据"
                class="mt-2 max-h-40 rounded border border-border object-contain"
              />
            </a-timeline-item>
          </a-timeline>
        </template>
      </a-spin>
    </a-drawer>
  </Page>
</template>
