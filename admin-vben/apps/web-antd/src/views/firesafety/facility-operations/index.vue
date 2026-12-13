<script lang="ts" setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute } from 'vue-router';

import { Page } from '@vben/common-ui';
import { message, Modal } from 'ant-design-vue';

import { useAuthStore } from '@legacy-admin/stores/auth';
import { useRole } from '@legacy-admin/hooks/useRole';

import {
  createFacilityCase,
  downloadProtectedFile,
  facilityAttachmentUrl,
  facilityCaseKindLabels,
  facilityCaseSourceLabels,
  facilityEntryLabels,
  facilityEvidenceUrl,
  facilityTime,
  fetchFacilityStageCounts,
  fetchScopedFacilityBoard,
  fetchScopedFacilityCases,
  fetchScopedFacilityCatalog,
  getFacility,
  getFacilityAssignees,
  getFacilityCase,
  submitFacilityCaseAction,
  type FacilityAssignee,
  type FacilityBoardArea,
  type FacilityCaseAction,
  type FacilityCaseDetails,
  type FacilityCaseEntry,
  type FacilityCaseKind,
  type FacilityCaseStage,
  type FacilityCaseSummary,
  type FacilityCoverage,
  type FacilityDetails,
  type FacilitySystem,
} from '#/api/firesafety/facility';
import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';
import { findRegionByCode, getBuildingOptions } from '#/utils/spatial';

import {
  FACILITY_ACTION_LABELS,
  FACILITY_APPROVAL_TAG,
  FACILITY_CASE_STATUS_TAG,
  FACILITY_IMPACT_TAG,
  getImpactChoicesForAction,
  getVisibleFacilityActions,
} from './facilityHelpers';

defineOptions({ name: 'FacilityOperationsPage' });

const route = useRoute();
const authStore = useAuthStore();
const { can, canAt } = useRole();

const loading = ref(false);
const saving = ref(false);
const error = ref('');
const regions = ref<RegionNode[]>([]);
const systems = ref<FacilitySystem[]>([]);

const activeTab = ref<'board' | 'cases'>('cases');
const selectedBuilding = ref<string | undefined>(undefined);
const selectedKind = ref<FacilityCaseKind | undefined>(undefined);
const activeStage = ref<FacilityCaseStage | undefined>(undefined);
const onlyAffectedAreas = ref(false);

const currentPage = ref(1);
const pageSize = ref(20);
const total = ref(0);
const cases = ref<FacilityCaseSummary[]>([]);
const boardAreas = ref<FacilityBoardArea[]>([]);
const stageCounts = reactive<Record<FacilityCaseStage, number>>({
  INTAKE: 0,
  PLAN: 0,
  RESTORE: 0,
  WORK: 0,
});
let loadSeq = 0;

// 新建事项弹窗
const createOpen = ref(false);
const createEntry = ref<FacilityCaseEntry>('faults');
const createLoading = ref(false);
const createTopology = ref<FacilityDetails | null>(null);
const createAssignees = ref<FacilityAssignee[]>([]);
const createForm = reactive({
  assigneeId: undefined as number | undefined,
  circuitIds: [] as number[],
  dueAt: '',
  eventKey: '',
  facilityId: undefined as number | undefined,
  measures: '',
  occurredAt: '',
  summary: '',
  windowEnd: '',
  windowStart: '',
});

// 右侧详情与处置抽屉
const drawerOpen = ref(false);
const detailLoading = ref(false);
const activeCase = ref<FacilityCaseDetails | null>(null);
const activeAction = ref<FacilityCaseAction | null>(null);
const actionAssignees = ref<FacilityAssignee[]>([]);
const selectedPairs = ref<string[]>([]);
const selectedImpacts = ref<number[]>([]);
const workAttachment = ref<File | null>(null);
const actionDraft = reactive({
  approved: undefined as boolean | undefined,
  assigneeId: undefined as number | undefined,
  confirmed: false,
  dueAt: '',
  measures: '',
  note: '',
  passed: undefined as boolean | undefined,
  windowEnd: '',
  windowStart: '',
});

const routeRegionCode = computed(() => (route.meta.regionCode as string | undefined) ?? '');
const currentRegion = computed(() => findRegionByCode(regions.value, routeRegionCode.value));
const activeRegionId = computed(() => currentRegion.value?.id ?? null);
const currentBusinessUserId = computed(() => authStore.user?.businessUserId ?? null);

const buildingOptions = computed(() => {
  const fromSpatial = getBuildingOptions(regions.value, routeRegionCode.value).map((b) => b.value);
  if (fromSpatial.length) return fromSpatial;
  return [...new Set(systems.value.map((s) => s.building).filter(Boolean))];
});

const visibleBoardAreas = computed(() =>
  onlyAffectedAreas.value
    ? boardAreas.value.filter((a) => a.status === 'AFFECTED')
    : boardAreas.value,
);

const affectedAreaCount = computed(
  () => boardAreas.value.filter((a) => a.status === 'AFFECTED').length,
);
const totalOpenImpacts = computed(() =>
  boardAreas.value.reduce((sum, a) => sum + (a.openCount ?? 0), 0),
);

const matchedAreaCount = computed(() => {
  if (!createTopology.value) return 0;
  return new Set(
    createTopology.value.coverage
      .filter((pair) => createForm.circuitIds.includes(pair.circuitId))
      .map((pair) => pair.areaId),
  ).size;
});

const FACILITY_EVENT_LABELS: Record<string, string> = {
  ACTIVATED: '进入停用执行',
  CANCELLED: '取消停用事项',
  CLOSED: '结案归档',
  PLAN_APPROVED: '停用方案批准',
  PLAN_REJECTED: '停用方案驳回',
  PLAN_SUBMITTED: '提交停用方案',
  REPORTED: '上报故障/停用',
  RESTORED: '确认分区恢复',
  VERIFIED: '现场影响核实',
  WORK_RECORDED: '登记现场复验',
};

function localDateTimeInput(): string {
  const d = new Date();
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

const availableActions = computed(() => {
  if (!activeCase.value) return [];
  const locId = (activeCase.value.summary as { locationId?: null | number }).locationId ?? null;
  return getVisibleFacilityActions(activeCase.value.allowedActions, (p) =>
    locId != null ? canAt(p, locId) : can(p),
  );
});

const restoreBlockedBySod = computed(() => {
  if (activeAction.value !== 'RESTORE' || !activeCase.value) return false;
  if (actionImpactChoices.value.length > 0) return false;
  return activeCase.value.impacts.some(
    (imp) => imp.status === 'REINSPECTION_PASSED' && imp.testedBy === currentBusinessUserId.value,
  );
});

const actionPairChoices = computed<FacilityCoverage[]>(() => {
  if (!activeCase.value) return [];
  if (activeAction.value === 'PLAN' && activeCase.value.summary.kind === 'FAULT') {
    return activeCase.value.impacts;
  }
  return activeCase.value.candidates;
});

const actionImpactChoices = computed(() => {
  if (!activeCase.value || !activeAction.value) return [];
  return getImpactChoicesForAction(
    activeCase.value.impacts,
    activeAction.value,
    currentBusinessUserId.value,
  );
});

const caseColumns = [
  { dataIndex: 'id', key: 'id', title: '事项', width: 90 },
  { key: 'kind', title: '类型 / 来源', width: 145 },
  { dataIndex: 'summary', key: 'summary', title: '故障描述 / 停用原因', ellipsis: true },
  { dataIndex: 'building', key: 'building', title: '楼栋', width: 120 },
  { key: 'status', title: '现场状态', width: 120 },
  { key: 'approvalStatus', title: '停用审批', width: 115 },
  { dataIndex: 'assigneeName', key: 'assigneeName', title: '责任人', width: 105 },
  { key: 'openImpactCount', title: '未解除', width: 85 },
  { fixed: 'right' as const, key: 'actions', title: '操作', width: 110 },
];

const boardColumns = [
  { key: 'area', title: '保护区域', width: 180 },
  { key: 'location', title: '楼栋 / 楼层', width: 140 },
  { key: 'status', title: '现场状态', width: 130 },
  { dataIndex: 'openCount', key: 'openCount', title: '未解除影响', width: 105 },
  { key: 'sources', title: '影响来源与关联事项' },
];

function pairKey(pair: FacilityCoverage): string {
  return `${pair.circuitId}:${pair.areaId}`;
}

async function refreshAll(page = currentPage.value) {
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    if (!regions.value.length) {
      regions.value = await fetchSpatialTree(false).catch(() => [] as RegionNode[]);
    }
    const spatial = {
      building: selectedBuilding.value,
      regionId: activeRegionId.value,
    };
    const [catalog, pageRes, countsRes, boardRes] = await Promise.all([
      fetchScopedFacilityCatalog({ regionId: activeRegionId.value }),
      fetchScopedFacilityCases({
        ...spatial,
        current: page,
        kind: selectedKind.value,
        size: pageSize.value,
        stage: activeStage.value,
      }),
      fetchFacilityStageCounts({ ...spatial, kind: selectedKind.value }),
      fetchScopedFacilityBoard(spatial),
    ]);
    if (seq !== loadSeq) return;
    systems.value = catalog.systems ?? [];
    cases.value = pageRes.records ?? [];
    total.value = pageRes.total ?? 0;
    currentPage.value = pageRes.current ?? page;
    stageCounts.INTAKE = countsRes.INTAKE ?? 0;
    stageCounts.PLAN = countsRes.PLAN ?? 0;
    stageCounts.WORK = countsRes.WORK ?? 0;
    stageCounts.RESTORE = countsRes.RESTORE ?? 0;
    boardAreas.value = boardRes ?? [];
  } catch (cause) {
    if (seq === loadSeq) {
      error.value = cause instanceof Error ? cause.message : '加载设施运行与停用数据失败';
    }
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

function toggleStage(stage?: FacilityCaseStage) {
  activeStage.value = activeStage.value === stage ? undefined : stage;
  currentPage.value = 1;
  void refreshAll(1);
}

function openCreate(entry: FacilityCaseEntry) {
  createEntry.value = entry;
  createTopology.value = null;
  createAssignees.value = [];
  Object.assign(createForm, {
    assigneeId: undefined,
    circuitIds: [],
    dueAt: '',
    eventKey: '',
    facilityId: undefined,
    measures: '',
    occurredAt: localDateTimeInput(),
    summary: '',
    windowEnd: '',
    windowStart: '',
  });
  createOpen.value = true;
}

watch(
  () => createForm.facilityId,
  async (id) => {
    createForm.circuitIds = [];
    createForm.assigneeId = undefined;
    createTopology.value = null;
    createAssignees.value = [];
    if (id == null) return;
    createLoading.value = true;
    try {
      const [detail, people] = await Promise.all([
        getFacility(id),
        createEntry.value === 'planned' ? getFacilityAssignees(id) : Promise.resolve([]),
      ]);
      createTopology.value = detail;
      createAssignees.value = people;
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : '加载设施拓扑失败');
    } finally {
      createLoading.value = false;
    }
  },
);

async function submitCreate() {
  if (!createForm.facilityId || !createForm.circuitIds.length || !createForm.summary.trim()) {
    message.warning('请选择设施系统、至少一个回路并填写描述');
    return;
  }
  const base = {
    circuitIds: createForm.circuitIds,
    facilityId: createForm.facilityId,
    summary: createForm.summary.trim(),
  };
  let payload: unknown;
  if (createEntry.value === 'planned') {
    if (
      !createForm.windowStart ||
      !createForm.windowEnd ||
      createForm.windowEnd <= createForm.windowStart ||
      !createForm.assigneeId ||
      !createForm.measures.trim() ||
      !createForm.dueAt
    ) {
      message.warning('请填写完整计划时间窗（结束须晚于开始）、责任人、临时措施和期限');
      return;
    }
    payload = {
      ...base,
      assigneeId: createForm.assigneeId,
      dueAt: createForm.dueAt,
      measures: createForm.measures.trim(),
      windowEnd: createForm.windowEnd,
      windowStart: createForm.windowStart,
    };
  } else {
    if (!createForm.occurredAt) {
      message.warning('请填写故障发生时间');
      return;
    }
    if (createEntry.value === 'replay' && !createForm.eventKey.trim()) {
      message.warning('请填写模拟事件编号');
      return;
    }
    payload = {
      ...base,
      occurredAt: createForm.occurredAt,
      ...(createEntry.value === 'replay' ? { eventKey: createForm.eventKey.trim() } : {}),
    };
  }

  saving.value = true;
  try {
    const created = await createFacilityCase(createEntry.value, payload);
    message.success(`${facilityEntryLabels[createEntry.value]}已登记`);
    createOpen.value = false;
    await refreshAll(1);
    activeCase.value = created;
    activeAction.value = null;
    drawerOpen.value = true;
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '创建事项失败');
  } finally {
    saving.value = false;
  }
}

async function openCaseDrawer(id: number) {
  drawerOpen.value = true;
  detailLoading.value = true;
  activeAction.value = null;
  try {
    activeCase.value = await getFacilityCase(id);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '加载事项详情失败');
    activeCase.value = null;
  } finally {
    detailLoading.value = false;
  }
}

async function beginAction(action: FacilityCaseAction) {
  if (!activeCase.value) return;
  activeAction.value = action;
  workAttachment.value = null;
  selectedImpacts.value = [];
  actionAssignees.value = [];

  const newest = activeCase.value.versions.find(
    (v) => v.version === activeCase.value!.summary.latestVersion,
  );
  const previousKeys = new Set((newest?.impacts ?? activeCase.value.impacts).map(pairKey));
  selectedPairs.value =
    action === 'PLAN'
      ? actionPairChoices.value.map(pairKey).filter((k) => previousKeys.has(k))
      : [];

  Object.assign(actionDraft, {
    approved: undefined,
    assigneeId: newest?.assigneeId ?? activeCase.value.summary.assigneeId ?? undefined,
    confirmed: false,
    dueAt:
      newest?.dueAt?.slice(0, 16) ?? activeCase.value.summary.dueAt?.slice(0, 16) ?? '',
    measures: newest?.measures ?? '',
    note: '',
    passed: undefined,
    windowEnd: newest?.windowEnd?.slice(0, 16) ?? '',
    windowStart: newest?.windowStart?.slice(0, 16) ?? '',
  });

  if (action === 'PLAN') {
    try {
      actionAssignees.value = await getFacilityAssignees(activeCase.value.summary.facilityId);
      if (!actionAssignees.value.some((p) => p.id === actionDraft.assigneeId)) {
        actionDraft.assigneeId = undefined;
      }
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : '加载责任人失败');
    }
  }
}

function readAttachmentBase64(
  file: File,
): Promise<{ attachmentBase64: string; attachmentName: string; contentType: string }> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const encoded = typeof reader.result === 'string' ? reader.result.split(',', 2)[1] : undefined;
      if (encoded) {
        resolve({ attachmentBase64: encoded, attachmentName: file.name, contentType: file.type });
      } else {
        reject(new Error('无法读取附件内容'));
      }
    };
    reader.onerror = () => reject(new Error('无法读取附件内容'));
    reader.readAsDataURL(file);
  });
}

async function submitAction() {
  if (!activeCase.value || !activeAction.value) return;
  const action = activeAction.value;
  const note = actionDraft.note.trim() || null;
  let payload: unknown;

  if (action === 'VERIFY' || action === 'PLAN') {
    const impacts = actionPairChoices.value
      .filter((pair) => selectedPairs.value.includes(pairKey(pair)))
      .map(({ areaId, circuitId, coverageVersion }) => ({ areaId, circuitId, coverageVersion }));
    if (!impacts.length) {
      message.warning('请至少选择一项回路与保护区域的对应关系');
      return;
    }
    if (action === 'VERIFY') {
      payload = { impacts, note };
    } else {
      if (!actionDraft.assigneeId || !actionDraft.measures.trim() || !actionDraft.dueAt) {
        message.warning('请填写处置责任人、临时措施和处置期限');
        return;
      }
      if (
        activeCase.value.summary.kind === 'PLANNED' &&
        (!actionDraft.windowStart ||
          !actionDraft.windowEnd ||
          actionDraft.windowStart >= actionDraft.windowEnd)
      ) {
        message.warning('请填写有效的计划时间窗');
        return;
      }
      payload = {
        assigneeId: actionDraft.assigneeId,
        dueAt: actionDraft.dueAt,
        impacts,
        measures: actionDraft.measures.trim(),
        note,
        windowEnd: actionDraft.windowEnd || null,
        windowStart: actionDraft.windowStart || null,
      };
    }
  } else if (action === 'APPROVE') {
    if (actionDraft.approved == null) {
      message.warning('请选择审批结论');
      return;
    }
    if (!actionDraft.approved && !note) {
      message.warning('驳回时必须填写原因');
      return;
    }
    payload = {
      approved: actionDraft.approved,
      note,
      version: activeCase.value.summary.latestVersion,
    };
  } else if (action === 'EXECUTE' || action === 'CANCEL' || action === 'CLOSE') {
    if (!actionDraft.confirmed) {
      message.warning('请先勾选确认本次操作');
      return;
    }
    if (action === 'CANCEL' && !note) {
      message.warning('取消停用必须填写原因');
      return;
    }
    payload =
      action === 'EXECUTE'
        ? { note, version: activeCase.value.summary.latestVersion }
        : { note };
  } else {
    const impactIds = actionImpactChoices.value
      .filter((i) => selectedImpacts.value.includes(i.id))
      .map((i) => i.id);
    if (!impactIds.length) {
      message.warning('请选择要处理的影响来源');
      return;
    }
    if (action === 'RESTORE') {
      payload = { impactIds, note };
    } else {
      if (actionDraft.passed == null || !note) {
        message.warning('请选择复验结论并填写现场记录');
        return;
      }
      if (workAttachment.value && workAttachment.value.size > 2 * 1024 * 1024) {
        message.warning('附件大小不能超过 2 MB');
        return;
      }
      payload = {
        impactIds,
        note,
        passed: actionDraft.passed,
        ...(workAttachment.value ? await readAttachmentBase64(workAttachment.value) : {}),
      };
    }
  }

  const executeSubmit = async () => {
    saving.value = true;
    try {
      const updated = await submitFacilityCaseAction(
        activeCase.value!.summary.id,
        action,
        payload,
      );
      activeCase.value = updated;
      activeAction.value = null;
      message.success(`${FACILITY_ACTION_LABELS[action]}已保存`);
      await refreshAll(currentPage.value);
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : '操作失败');
    } finally {
      saving.value = false;
    }
  };

  if (action === 'CANCEL' || action === 'CLOSE') {
    Modal.confirm({
      content: `确定执行「${FACILITY_ACTION_LABELS[action]}」吗？`,
      okType: action === 'CANCEL' ? 'danger' : 'primary',
      title: `确认${FACILITY_ACTION_LABELS[action]}`,
      onOk: executeSubmit,
    });
  } else {
    await executeSubmit();
  }
}

async function handleDownload(url: string, name: string) {
  try {
    await downloadProtectedFile(url, name);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '下载失败');
  }
}

watch(selectedBuilding, () => {
  currentPage.value = 1;
  void refreshAll(1);
});

watch(selectedKind, () => {
  currentPage.value = 1;
  void refreshAll(1);
});

watch(routeRegionCode, () => {
  selectedBuilding.value = undefined;
  activeStage.value = undefined;
  currentPage.value = 1;
  void refreshAll(1);
});

watch(
  () => route.query.caseId,
  (val) => {
    if (typeof val === 'string' && val) {
      const id = Number(val);
      if (!Number.isNaN(id) && id > 0) void openCaseDrawer(id);
    }
  },
);

onMounted(async () => {
  await refreshAll(1);
  if (typeof route.query.caseId === 'string' && route.query.caseId) {
    const id = Number(route.query.caseId);
    if (!Number.isNaN(id) && id > 0) void openCaseDrawer(id);
  }
});
</script>

<template>
  <Page
    :description="
      currentRegion
        ? `${currentRegion.name} · 消防设施故障处置、计划停用审批、分区复验与结案证据归档`
        : '消防设施故障处置、计划停用审批、分区复验与结案证据归档'
    "
    auto-content-height
    title="设施运行与停用"
  >
    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" @close="error = ''">
      <template #action>
        <a-button size="small" @click="refreshAll(currentPage)">重试</a-button>
      </template>
    </a-alert>

    <!-- 共享顶部工具栏 -->
    <a-card class="mb-4" size="small">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <a-space wrap>
          <a-tag v-if="currentRegion" color="blue">片区：{{ currentRegion.name }}</a-tag>
          <a-select v-model:value="selectedBuilding" allow-clear placeholder="全部楼栋" style="width: 150px">
            <a-select-option v-for="b in buildingOptions" :key="b" :value="b">{{ b }}</a-select-option>
          </a-select>
          <a-button :loading="loading" @click="refreshAll(currentPage)">刷新现场</a-button>
        </a-space>

        <a-space wrap>
          <a-button v-if="can('facility.report')" @click="openCreate('faults')">上报故障</a-button>
          <a-button v-if="can('facility.plan')" type="primary" @click="openCreate('planned')">
            发起计划停用
          </a-button>
          <a-button v-if="can('facility.replay')" @click="openCreate('replay')">重放模拟事件</a-button>
        </a-space>
      </div>
    </a-card>

    <a-tabs v-model:activeKey="activeTab">
      <!-- Tab 1：停用与故障事项 -->
      <a-tab-pane key="cases" tab="停用与故障事项">
        <div class="mb-3 grid grid-cols-2 gap-3 md:grid-cols-4">
          <a-card
            :class="{ 'border-primary': activeStage === 'INTAKE' }"
            class="cursor-pointer"
            hoverable
            size="small"
            @click="toggleStage('INTAKE')"
          >
            <div class="text-xs text-muted-foreground">上报待核实</div>
            <div class="mt-1 text-2xl font-semibold text-amber-500">{{ stageCounts.INTAKE }}</div>
          </a-card>
          <a-card
            :class="{ 'border-primary': activeStage === 'PLAN' }"
            class="cursor-pointer"
            hoverable
            size="small"
            @click="toggleStage('PLAN')"
          >
            <div class="text-xs text-muted-foreground">影响核实与方案</div>
            <div class="mt-1 text-2xl font-semibold text-blue-500">{{ stageCounts.PLAN }}</div>
          </a-card>
          <a-card
            :class="{ 'border-primary': activeStage === 'WORK' }"
            class="cursor-pointer"
            hoverable
            size="small"
            @click="toggleStage('WORK')"
          >
            <div class="text-xs text-muted-foreground">处置复验</div>
            <div class="mt-1 text-2xl font-semibold text-red-500">{{ stageCounts.WORK }}</div>
          </a-card>
          <a-card
            :class="{ 'border-primary': activeStage === 'RESTORE' }"
            class="cursor-pointer"
            hoverable
            size="small"
            @click="toggleStage('RESTORE')"
          >
            <div class="text-xs text-muted-foreground">恢复与归档</div>
            <div class="mt-1 text-2xl font-semibold text-emerald-500">{{ stageCounts.RESTORE }}</div>
          </a-card>
        </div>

        <div class="mb-3 flex flex-wrap items-center justify-between gap-2">
          <span class="text-xs text-muted-foreground">提示：同一事项可同时处于多阶段，各阶段计数不可相加。</span>
          <a-select v-model:value="selectedKind" allow-clear placeholder="全部事项类型" style="width: 150px">
            <a-select-option value="FAULT">突发故障</a-select-option>
            <a-select-option value="PLANNED">计划停用</a-select-option>
          </a-select>
        </div>

        <a-card>
          <a-table
            :columns="caseColumns"
            :data-source="cases"
            :loading="loading"
            :pagination="{ current: currentPage, pageSize, total, showSizeChanger: true }"
            :scroll="{ x: 1050 }"
            row-key="id"
            size="middle"
            @change="(p: any) => { pageSize = p.pageSize || 20; refreshAll(p.current || 1); }"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'id'">#{{ record.id }}</template>
              <template v-else-if="column.key === 'kind'">
                <div>{{ facilityCaseKindLabels[record.kind as FacilityCaseKind] }}</div>
                <div class="text-xs text-muted-foreground">
                  {{ facilityCaseSourceLabels[record.source as keyof typeof facilityCaseSourceLabels] }}
                </div>
              </template>
              <template v-else-if="column.key === 'status'">
                <a-tag :color="FACILITY_CASE_STATUS_TAG[record.status as keyof typeof FACILITY_CASE_STATUS_TAG]?.color || 'default'">
                  {{ FACILITY_CASE_STATUS_TAG[record.status as keyof typeof FACILITY_CASE_STATUS_TAG]?.label || record.status }}
                </a-tag>
              </template>
              <template v-else-if="column.key === 'approvalStatus'">
                <a-tag :color="FACILITY_APPROVAL_TAG[record.approvalStatus as keyof typeof FACILITY_APPROVAL_TAG]?.color || 'default'">
                  {{ FACILITY_APPROVAL_TAG[record.approvalStatus as keyof typeof FACILITY_APPROVAL_TAG]?.label }} · v{{ record.latestVersion }}
                </a-tag>
              </template>
              <template v-else-if="column.key === 'openImpactCount'">
                <a-tag :color="record.openImpactCount > 0 ? 'error' : 'default'">
                  {{ record.openImpactCount }}
                </a-tag>
              </template>
              <template v-else-if="column.key === 'actions'">
                <a-button size="small" type="link" @click="openCaseDrawer(record.id)">处置与详情</a-button>
              </template>
            </template>
          </a-table>
        </a-card>
      </a-tab-pane>

      <!-- Tab 2：现场影响看板 -->
      <a-tab-pane key="board" tab="现场影响看板">
        <div class="mb-4 grid grid-cols-1 gap-3 md:grid-cols-3">
          <a-card size="small">
            <div class="text-xs text-muted-foreground">受影响保护区域</div>
            <div class="mt-1 text-2xl font-semibold text-red-500">{{ affectedAreaCount }}</div>
          </a-card>
          <a-card size="small">
            <div class="text-xs text-muted-foreground">未解除影响来源</div>
            <div class="mt-1 text-2xl font-semibold text-amber-500">{{ totalOpenImpacts }}</div>
          </a-card>
          <a-card size="small">
            <div class="text-xs text-muted-foreground">保护区域总数</div>
            <div class="mt-1 text-2xl font-semibold">{{ boardAreas.length }}</div>
          </a-card>
        </div>

        <a-card>
          <template #extra>
            <a-space size="small">
              <a-switch v-model:checked="onlyAffectedAreas" size="small" />
              <span class="text-xs text-muted-foreground">仅显示受影响区域</span>
            </a-space>
          </template>
          <a-table
            :columns="boardColumns"
            :data-source="visibleBoardAreas"
            :loading="loading"
            :pagination="false"
            row-key="areaId"
            size="middle"
          >
            <template #bodyCell="{ column, record }">
              <template v-if="column.key === 'area'">
                <div class="font-medium">{{ record.areaName }}</div>
                <div class="text-xs text-muted-foreground">{{ record.areaCode }}</div>
              </template>
              <template v-else-if="column.key === 'location'">
                {{ record.building }}{{ record.floor ? ` · ${record.floor}` : '' }}
              </template>
              <template v-else-if="column.key === 'status'">
                <a-tag :color="record.status === 'AFFECTED' ? 'error' : 'success'">
                  {{ record.status === 'AFFECTED' ? '受影响' : '无未解除影响' }}
                </a-tag>
              </template>
              <template v-else-if="column.key === 'sources'">
                <span v-if="!record.sources?.length" class="text-xs text-muted-foreground">暂无影响</span>
                <div v-else class="flex flex-col gap-1">
                  <div v-for="src in record.sources" :key="src.impactId" class="flex flex-wrap items-center gap-2 text-xs">
                    <a-tag :color="FACILITY_IMPACT_TAG[src.status as keyof typeof FACILITY_IMPACT_TAG]?.color || 'default'">
                      {{ src.circuitCode }} · {{ FACILITY_IMPACT_TAG[src.status as keyof typeof FACILITY_IMPACT_TAG]?.label }}
                    </a-tag>
                    <a class="text-primary hover:underline" @click="openCaseDrawer(src.caseId)">
                      #{{ src.caseId }} {{ src.summary }}
                    </a>
                  </div>
                </div>
              </template>
            </template>
          </a-table>
        </a-card>
      </a-tab-pane>
    </a-tabs>

    <!-- 新建事项弹窗 -->
    <a-modal
      v-model:open="createOpen"
      :confirm-loading="saving"
      :title="facilityEntryLabels[createEntry]"
      width="620"
      @ok="submitCreate"
    >
      <a-form layout="vertical">
        <a-form-item label="设施系统" required>
          <a-select v-model:value="createForm.facilityId" placeholder="请选择设施系统">
            <a-select-option v-for="s in systems" :key="s.id" :value="s.id">
              {{ s.building }} · {{ s.name }} ({{ s.code }})
            </a-select-option>
          </a-select>
        </a-form-item>

        <a-form-item v-if="createTopology" label="涉及回路" required>
          <a-spin :spinning="createLoading">
            <a-checkbox-group v-model:value="createForm.circuitIds" class="flex flex-col gap-1">
              <a-checkbox v-for="c in createTopology.circuits" :key="c.id" :value="c.id">
                {{ c.code }} · {{ c.name }}
              </a-checkbox>
            </a-checkbox-group>
            <div v-if="createForm.circuitIds.length" class="mt-1 text-xs text-muted-foreground">
              已登记覆盖 {{ matchedAreaCount }} 个保护区域，实际影响范围以核实为准。
            </div>
          </a-spin>
        </a-form-item>

        <a-form-item :label="createEntry === 'planned' ? '停用原因' : '故障描述'" required>
          <a-textarea v-model:value="createForm.summary" :maxlength="500" :rows="3" />
        </a-form-item>

        <template v-if="createEntry === 'planned'">
          <div class="grid grid-cols-1 gap-3 md:grid-cols-2">
            <a-form-item label="计划开始时间" required>
              <a-input v-model:value="createForm.windowStart" type="datetime-local" />
            </a-form-item>
            <a-form-item label="计划结束时间" required>
              <a-input v-model:value="createForm.windowEnd" type="datetime-local" />
            </a-form-item>
            <a-form-item label="处置责任人" required>
              <a-select v-model:value="createForm.assigneeId" placeholder="请选择责任人">
                <a-select-option v-for="a in createAssignees" :key="a.id" :value="a.id">{{ a.name }}</a-select-option>
              </a-select>
            </a-form-item>
            <a-form-item label="处置期限" required>
              <a-input v-model:value="createForm.dueAt" type="datetime-local" />
            </a-form-item>
          </div>
          <a-form-item label="临时安全措施" required>
            <a-textarea v-model:value="createForm.measures" :maxlength="2000" :rows="3" />
          </a-form-item>
        </template>

        <template v-else>
          <a-form-item label="故障发生时间" required>
            <a-input v-model:value="createForm.occurredAt" type="datetime-local" />
          </a-form-item>
          <a-form-item v-if="createEntry === 'replay'" label="模拟事件编号" required>
            <a-input v-model:value="createForm.eventKey" :maxlength="100" placeholder="例如：SIM-2026-001" />
          </a-form-item>
        </template>
      </a-form>
    </a-modal>

    <!-- 右侧事项详情与处置抽屉 -->
    <a-drawer
      v-model:open="drawerOpen"
      :title="activeCase ? `停用与故障事项 #${activeCase.summary.id}` : '事项详情'"
      width="700"
    >
      <a-spin :spinning="detailLoading">
        <template v-if="activeCase">
          <div class="mb-4 flex flex-wrap items-center justify-between gap-2">
            <a-space>
              <a-tag :color="FACILITY_CASE_STATUS_TAG[activeCase.summary.status]?.color">
                {{ FACILITY_CASE_STATUS_TAG[activeCase.summary.status]?.label }}
              </a-tag>
              <a-tag :color="FACILITY_APPROVAL_TAG[activeCase.summary.approvalStatus]?.color">
                审批：{{ FACILITY_APPROVAL_TAG[activeCase.summary.approvalStatus]?.label }} · v{{ activeCase.summary.latestVersion }}
              </a-tag>
            </a-space>
            <a-button
              v-if="activeCase.evidence"
              size="small"
              type="primary"
              @click="handleDownload(facilityEvidenceUrl(activeCase.summary.id), `facility-case-${activeCase.summary.id}.zip`)"
            >
              导出结案证据包 (ZIP)
            </a-button>
          </div>

          <a-descriptions :column="2" bordered class="mb-4" size="small">
            <a-descriptions-item label="设施系统">
              {{ activeCase.summary.building }} · {{ activeCase.summary.facilityName }}
            </a-descriptions-item>
            <a-descriptions-item label="类型 / 来源">
              {{ facilityCaseKindLabels[activeCase.summary.kind] }} ·
              {{ facilityCaseSourceLabels[activeCase.summary.source] }}
            </a-descriptions-item>
            <a-descriptions-item label="责任人">{{ activeCase.summary.assigneeName || '—' }}</a-descriptions-item>
            <a-descriptions-item label="处置期限">{{ facilityTime(activeCase.summary.dueAt) }}</a-descriptions-item>
            <a-descriptions-item label="上报人 / 时间">
              {{ activeCase.summary.reporterName || '—' }} · {{ facilityTime(activeCase.summary.reportedAt) }}
            </a-descriptions-item>
            <a-descriptions-item label="核实 / 开始时间">
              {{ facilityTime(activeCase.summary.verifiedAt || activeCase.summary.actualStartedAt) }}
            </a-descriptions-item>
            <a-descriptions-item :span="2" label="描述 / 原因">
              {{ activeCase.summary.summary }}
            </a-descriptions-item>
          </a-descriptions>

          <!-- 停用方案与审批版本（防止盲批） -->
          <a-card v-if="activeCase.versions?.length" class="mb-4" size="small" title="停用方案与审批记录">
            <div class="flex flex-col gap-2 text-xs">
              <div
                v-for="ver in activeCase.versions"
                :key="ver.version"
                class="rounded border border-border p-2.5"
              >
                <div class="mb-1 flex flex-wrap items-center justify-between gap-2">
                  <span class="font-medium">方案 v{{ ver.version }}</span>
                  <a-tag :color="FACILITY_APPROVAL_TAG[ver.status]?.color || 'default'">
                    {{ FACILITY_APPROVAL_TAG[ver.status]?.label || ver.status }}
                  </a-tag>
                </div>
                <div v-if="ver.windowStart || ver.windowEnd" class="text-muted-foreground">
                  计划时间窗：{{ facilityTime(ver.windowStart) }} ~ {{ facilityTime(ver.windowEnd) }}
                </div>
                <div v-if="ver.measures" class="mt-1">
                  <span class="text-muted-foreground">临时安全措施：</span>{{ ver.measures }}
                </div>
                <div v-if="ver.decisionNote || ver.approvedAt" class="mt-1 text-muted-foreground">
                  审批意见：{{ ver.decisionNote || '—' }}
                  <span v-if="ver.approvedAt"> · {{ facilityTime(ver.approvedAt) }}</span>
                </div>
              </div>
            </div>
          </a-card>

          <!-- 影响来源明细 -->
          <a-card class="mb-4" size="small" title="受影响保护区域与复验恢复状态">
            <a-empty v-if="!activeCase.impacts.length" description="尚未核实或激活影响范围" />
            <div v-else class="flex flex-col gap-2 text-xs">
              <div
                v-for="imp in activeCase.impacts"
                :key="imp.id"
                class="flex flex-wrap items-center justify-between gap-2 rounded border border-border p-2"
              >
                <div>
                  <span class="font-medium">{{ imp.circuitCode }} · {{ imp.areaName }}</span>
                  <span v-if="imp.floor" class="text-muted-foreground">（{{ imp.floor }}）</span>
                  <span class="ml-2 text-muted-foreground">版本 v{{ imp.coverageVersion }}</span>
                  <div v-if="imp.testedAt || imp.restoredAt" class="mt-0.5 text-muted-foreground">
                    <span v-if="imp.testedAt">复验：{{ facilityTime(imp.testedAt) }}</span>
                    <span v-if="imp.restoredAt" class="ml-2">恢复：{{ facilityTime(imp.restoredAt) }}</span>
                  </div>
                </div>
                <a-tag :color="FACILITY_IMPACT_TAG[imp.status]?.color">
                  {{ FACILITY_IMPACT_TAG[imp.status]?.label }}
                </a-tag>
              </div>
            </div>
          </a-card>

          <!-- 可用动作区 -->
          <a-card v-if="availableActions.length" class="mb-4" size="small" title="阶段处置操作">
            <div class="mb-3 flex flex-wrap gap-2">
              <a-button
                v-for="act in availableActions"
                :key="act"
                :danger="act === 'CANCEL'"
                :type="activeAction === act ? 'primary' : 'default'"
                size="small"
                @click="beginAction(act)"
              >
                {{ FACILITY_ACTION_LABELS[act] }}
              </a-button>
            </div>

            <div v-if="activeAction" class="rounded-lg border border-border p-3">
              <div class="mb-2 text-sm font-medium">{{ FACILITY_ACTION_LABELS[activeAction] }}</div>
              <a-form layout="vertical">
                <template v-if="activeAction === 'VERIFY' || activeAction === 'PLAN'">
                  <a-form-item label="勾选回路与保护区域" required>
                    <a-checkbox-group v-model:value="selectedPairs" class="flex flex-col gap-1">
                      <a-checkbox v-for="pair in actionPairChoices" :key="pairKey(pair)" :value="pairKey(pair)">
                        {{ pair.circuitCode }} · {{ pair.areaName }}
                        <span class="text-xs text-muted-foreground">(v{{ pair.coverageVersion }})</span>
                      </a-checkbox>
                    </a-checkbox-group>
                  </a-form-item>
                  <template v-if="activeAction === 'PLAN'">
                    <div
                      v-if="activeCase.summary.kind === 'PLANNED'"
                      class="grid grid-cols-1 gap-2 md:grid-cols-2"
                    >
                      <a-form-item label="计划开始" required>
                        <a-input v-model:value="actionDraft.windowStart" type="datetime-local" />
                      </a-form-item>
                      <a-form-item label="计划结束" required>
                        <a-input v-model:value="actionDraft.windowEnd" type="datetime-local" />
                      </a-form-item>
                    </div>
                    <div class="grid grid-cols-1 gap-2 md:grid-cols-2">
                      <a-form-item label="处置责任人" required>
                        <a-select v-model:value="actionDraft.assigneeId" placeholder="选择责任人">
                          <a-select-option v-for="p in actionAssignees" :key="p.id" :value="p.id">{{ p.name }}</a-select-option>
                        </a-select>
                      </a-form-item>
                      <a-form-item label="处置期限" required>
                        <a-input v-model:value="actionDraft.dueAt" type="datetime-local" />
                      </a-form-item>
                    </div>
                    <a-form-item label="临时安全措施" required>
                      <a-textarea v-model:value="actionDraft.measures" :maxlength="2000" :rows="2" />
                    </a-form-item>
                  </template>
                </template>

                <template v-else-if="activeAction === 'APPROVE'">
                  <a-form-item label="审批结论" required>
                    <a-radio-group v-model:value="actionDraft.approved">
                      <a-radio :value="true">批准方案</a-radio>
                      <a-radio :value="false">驳回方案</a-radio>
                    </a-radio-group>
                  </a-form-item>
                </template>

                <template v-else-if="activeAction === 'EXECUTE' || activeAction === 'CANCEL' || activeAction === 'CLOSE'">
                  <a-form-item>
                    <a-checkbox v-model:checked="actionDraft.confirmed">
                      确认执行「{{ FACILITY_ACTION_LABELS[activeAction] }}」
                    </a-checkbox>
                  </a-form-item>
                </template>

                <template v-else-if="activeAction === 'WORK' || activeAction === 'RESTORE'">
                  <a-form-item
                    :label="activeAction === 'RESTORE' ? '选择待确认恢复的区域（职责分离：不可自验自批）' : '选择影响来源'"
                    required
                  >
                    <a-alert
                      v-if="restoreBlockedBySod"
                      message="职责分离限制：已通过复验的区域由您本人提交复验，确认恢复须由其他人员执行。"
                      show-icon
                      type="warning"
                    />
                    <a-empty v-else-if="!actionImpactChoices.length" description="暂无满足条件的影响来源" />
                    <a-checkbox-group v-else v-model:value="selectedImpacts" class="flex flex-col gap-1">
                      <a-checkbox v-for="imp in actionImpactChoices" :key="imp.id" :value="imp.id">
                        {{ imp.circuitCode }} · {{ imp.areaName }}
                      </a-checkbox>
                    </a-checkbox-group>
                  </a-form-item>
                  <template v-if="activeAction === 'WORK'">
                    <a-form-item label="现场复验结论" required>
                      <a-radio-group v-model:value="actionDraft.passed">
                        <a-radio :value="true">复验通过</a-radio>
                        <a-radio :value="false">复验未通过</a-radio>
                      </a-radio-group>
                    </a-form-item>
                    <a-form-item label="复验附件（PDF/PNG/JPEG ≤ 2 MB，选填）">
                      <input
                        accept="application/pdf,image/png,image/jpeg"
                        type="file"
                        @change="(e: Event) => { workAttachment = (e.target as HTMLInputElement).files?.[0] ?? null; }"
                      />
                    </a-form-item>
                  </template>
                </template>

                <a-form-item
                  :label="activeAction === 'CANCEL' || activeAction === 'WORK' ? '说明 / 现场记录（必填）' : '备注说明'"
                  :required="activeAction === 'CANCEL' || activeAction === 'WORK'"
                >
                  <a-textarea v-model:value="actionDraft.note" :maxlength="500" :rows="2" />
                </a-form-item>

                <a-space>
                  <a-button :loading="saving" type="primary" @click="submitAction">提交</a-button>
                  <a-button @click="activeAction = null">取消</a-button>
                </a-space>
              </a-form>
            </div>
          </a-card>

          <!-- 附件与履历 -->
          <a-card v-if="activeCase.attachments.length" class="mb-4" size="small" title="现场附件">
            <div class="flex flex-col gap-1 text-xs">
              <div v-for="att in activeCase.attachments" :key="att.id" class="flex items-center justify-between">
                <span>{{ att.name }}（{{ Math.ceil(att.size / 1024) }} KB）</span>
                <a-button
                  size="small"
                  type="link"
                  @click="handleDownload(facilityAttachmentUrl(activeCase.summary.id, att.id), att.name)"
                >
                  下载
                </a-button>
              </div>
            </div>
          </a-card>

          <div class="mb-2 text-sm font-medium">处置履历（{{ activeCase.events.length }}）</div>
          <a-timeline class="mt-3">
            <a-timeline-item v-for="ev in activeCase.events" :key="ev.id">
              <div class="flex items-center justify-between text-sm">
                <span class="font-medium">{{ FACILITY_EVENT_LABELS[ev.type] || ev.type }}</span>
                <span class="text-xs text-muted-foreground">
                  {{ ev.actorName || '系统' }} · {{ facilityTime(ev.occurredAt) }}
                </span>
              </div>
              <div v-if="ev.note" class="mt-1 text-xs text-muted-foreground">{{ ev.note }}</div>
            </a-timeline-item>
          </a-timeline>
        </template>
      </a-spin>
    </a-drawer>
  </Page>
</template>
