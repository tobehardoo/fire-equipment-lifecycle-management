<script lang="ts" setup>
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';

import { Page } from '@vben/common-ui';
import { message } from 'ant-design-vue';

import { useRole } from '@legacy-admin/hooks/useRole';

import {
  createFacility,
  fetchScopedFacilityCatalog,
  getFacility,
  listFacilityCategories,
  replaceFacilityCoverage,
  saveFacilityArea,
  saveFacilityCircuit,
  updateFacility,
  type FacilityArea,
  type FacilityCategoryOption,
  type FacilityCircuit,
  type FacilityDetails,
  type FacilityLocation,
  type FacilitySystem,
} from '#/api/firesafety/facility';
import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';
import { findRegionByCode } from '#/utils/spatial';

defineOptions({ name: 'FacilityCatalogPage' });

const route = useRoute();
const router = useRouter();
const { can, canAt } = useRole();

const loading = ref(false);
const detailLoading = ref(false);
const saving = ref(false);
const error = ref('');
const regions = ref<RegionNode[]>([]);
const categories = ref<FacilityCategoryOption[]>([]);
const locations = ref<FacilityLocation[]>([]);
const systems = ref<FacilitySystem[]>([]);

const selectedBuilding = ref<string | undefined>(undefined);
const keyword = ref('');
const activeSystemId = ref<number | undefined>(undefined);
const detail = ref<FacilityDetails | null>(null);

// 系统弹窗
const sysModalOpen = ref(false);
const editingSysId = ref<number | null>(null);
const sysForm = reactive({
  category: '',
  code: '',
  locationId: undefined as number | undefined,
  name: '',
});

// 回路/保护区域弹窗
const subModalOpen = ref(false);
const subModalKind = ref<'area' | 'circuit'>('circuit');
const editingSubId = ref<number | null>(null);
const subForm = reactive({
  code: '',
  floor: '',
  name: '',
});

// 覆盖配置抽屉
const coverageOpen = ref(false);
const activeCircuit = ref<FacilityCircuit | null>(null);
const selectedAreaIds = ref<number[]>([]);

const routeRegionCode = computed(() => (route.meta.regionCode as string | undefined) ?? '');
const currentRegion = computed(() => findRegionByCode(regions.value, routeRegionCode.value));
const activeRegionId = computed(() => currentRegion.value?.id ?? null);

const buildingOptions = computed(() => [
  ...new Set(systems.value.map((s) => s.building).filter(Boolean)),
]);

const filteredSystems = computed(() => {
  const q = keyword.value.trim().toLowerCase();
  return systems.value.filter((s) => {
    if (selectedBuilding.value && s.building !== selectedBuilding.value) return false;
    if (q && !`${s.code} ${s.name} ${s.building}`.toLowerCase().includes(q)) return false;
    return true;
  });
});

const manageableLocations = computed(() =>
  locations.value.filter((l) => canAt('facility.catalog.manage', l.id)),
);

const canEditActiveSystem = computed(() =>
  detail.value ? canAt('facility.catalog.manage', detail.value.system.locationId) : false,
);

const categoryMap = computed(() => new Map(categories.value.map((c) => [c.code, c.label])));

const circuitColumns = [
  { key: 'circuit', title: '回路名称与编码', width: 200 },
  { key: 'areas', title: '覆盖保护区域' },
  { dataIndex: 'coverageVersion', key: 'coverageVersion', title: '版本', width: 80 },
  { key: 'actions', title: '操作', width: 150 },
];

const areaColumns = [
  { key: 'area', title: '保护区域名称与编码' },
  { dataIndex: 'floor', key: 'floor', title: '楼层', width: 100 },
  { key: 'actions', title: '操作', width: 90 },
];

async function refreshCatalog() {
  loading.value = true;
  error.value = '';
  try {
    if (!regions.value.length) {
      regions.value = await fetchSpatialTree(false).catch(() => [] as RegionNode[]);
    }
    const [catalog, cats] = await Promise.all([
      fetchScopedFacilityCatalog({ regionId: activeRegionId.value }),
      categories.value.length ? Promise.resolve(categories.value) : listFacilityCategories(),
    ]);
    locations.value = catalog.locations ?? [];
    systems.value = catalog.systems ?? [];
    categories.value = cats;

    const currentStillExists = systems.value.some((s) => s.id === activeSystemId.value);
    if (!currentStillExists) {
      activeSystemId.value = filteredSystems.value[0]?.id ?? systems.value[0]?.id;
    }
    if (activeSystemId.value != null) {
      await loadSystemDetail(activeSystemId.value);
    } else {
      detail.value = null;
    }
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '加载消防设施档案失败';
  } finally {
    loading.value = false;
  }
}

async function loadSystemDetail(id: number) {
  activeSystemId.value = id;
  detailLoading.value = true;
  try {
    detail.value = await getFacility(id);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '加载设施系统详情失败');
    detail.value = null;
  } finally {
    detailLoading.value = false;
  }
}

function openCreateSystem() {
  editingSysId.value = null;
  Object.assign(sysForm, {
    category: categories.value[0]?.code ?? '',
    code: '',
    locationId: manageableLocations.value[0]?.id,
    name: '',
  });
  sysModalOpen.value = true;
}

function openEditSystem() {
  if (!detail.value) return;
  editingSysId.value = detail.value.system.id;
  Object.assign(sysForm, {
    category: detail.value.system.category,
    code: detail.value.system.code,
    locationId: detail.value.system.locationId,
    name: detail.value.system.name,
  });
  sysModalOpen.value = true;
}

async function submitSystem() {
  const code = sysForm.code.trim();
  const name = sysForm.name.trim();
  if (!code || !name || !sysForm.category || (editingSysId.value == null && !sysForm.locationId)) {
    message.warning('请填写完整设施系统信息');
    return;
  }
  if (code.length > 50 || name.length > 100) {
    message.warning('编码长度不能超过 50 字符，名称不能超过 100 字符');
    return;
  }
  saving.value = true;
  try {
    const saved =
      editingSysId.value == null
        ? await createFacility({
            category: sysForm.category,
            code,
            locationId: sysForm.locationId!,
            name,
          })
        : await updateFacility(editingSysId.value, {
            category: sysForm.category,
            code,
            name,
          });
    message.success('设施系统已保存');
    sysModalOpen.value = false;
    activeSystemId.value = saved.id;
    await refreshCatalog();
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '保存设施系统失败');
  } finally {
    saving.value = false;
  }
}

function openSubModal(kind: 'area' | 'circuit', row?: FacilityArea | FacilityCircuit) {
  subModalKind.value = kind;
  editingSubId.value = row?.id ?? null;
  Object.assign(subForm, {
    code: row?.code ?? '',
    floor: kind === 'area' && row ? (row as FacilityArea).floor ?? '' : '',
    name: row?.name ?? '',
  });
  subModalOpen.value = true;
}

async function submitSubModal() {
  if (!detail.value) return;
  const code = subForm.code.trim();
  const name = subForm.name.trim();
  if (!code || !name) {
    message.warning('请填写编码和名称');
    return;
  }
  if (code.length > 50 || name.length > 100) {
    message.warning('编码长度不能超过 50 字符，名称不能超过 100 字符');
    return;
  }
  saving.value = true;
  try {
    if (subModalKind.value === 'circuit') {
      await saveFacilityCircuit(detail.value.system.id, editingSubId.value, { code, name });
    } else {
      await saveFacilityArea(detail.value.system.id, editingSubId.value, {
        code,
        floor: subForm.floor.trim() || null,
        name,
      });
    }
    message.success('保存成功');
    subModalOpen.value = false;
    await loadSystemDetail(detail.value.system.id);
  } catch (cause) {
    message.error(cause instanceof Error ? cause.message : '保存失败');
  } finally {
    saving.value = false;
  }
}

function openCoverageDrawer(circuit: FacilityCircuit) {
  if (!detail.value) return;
  activeCircuit.value = circuit;
  selectedAreaIds.value = detail.value.coverage
    .filter((c) => c.circuitId === circuit.id)
    .map((c) => c.areaId);
  coverageOpen.value = true;
}

async function submitCoverage() {
  if (!detail.value || !activeCircuit.value) return;
  saving.value = true;
  try {
    await replaceFacilityCoverage(
      detail.value.system.id,
      activeCircuit.value.id,
      selectedAreaIds.value,
      activeCircuit.value.coverageVersion,
    );
    message.success('覆盖关系已更新');
    coverageOpen.value = false;
    await loadSystemDetail(detail.value.system.id);
  } catch (cause) {
    const msg = cause instanceof Error ? cause.message : '更新覆盖关系失败';
    if (msg.includes('版本') || msg.includes('冲突') || msg.includes('409')) {
      message.warning('覆盖关系已被他人更新，已为您刷新最新拓扑，请核对后重试');
      coverageOpen.value = false;
      await loadSystemDetail(detail.value.system.id);
    } else {
      message.error(msg);
    }
  } finally {
    saving.value = false;
  }
}

function areasForCircuit(circuitId: number): string {
  if (!detail.value) return '未配置';
  const names = detail.value.coverage
    .filter((c) => c.circuitId === circuitId)
    .map((c) => c.areaName);
  return names.length ? names.join('、') : '未配置';
}

watch(selectedBuilding, () => {
  if (
    activeSystemId.value != null &&
    !filteredSystems.value.some((s) => s.id === activeSystemId.value)
  ) {
    const next = filteredSystems.value[0];
    if (next) {
      activeSystemId.value = next.id;
      void loadSystemDetail(next.id);
    } else {
      activeSystemId.value = undefined;
      detail.value = null;
    }
  }
});

watch(routeRegionCode, () => {
  selectedBuilding.value = undefined;
  activeSystemId.value = undefined;
  void refreshCatalog();
});

onMounted(() => {
  void refreshCatalog();
});
</script>

<template>
  <Page
    :description="
      currentRegion
        ? `${currentRegion.name} · 维护消防设施系统、回路、保护区域及覆盖关系版本`
        : '维护消防设施系统、回路、保护区域及覆盖关系版本'
    "
    auto-content-height
    title="消防设施档案"
  >
    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" @close="error = ''">
      <template #action>
        <a-button size="small" @click="refreshCatalog">重试</a-button>
      </template>
    </a-alert>

    <a-card class="mb-4" size="small">
      <div class="flex flex-wrap items-center justify-between gap-3">
        <a-space wrap>
          <a-tag v-if="currentRegion" color="blue">片区：{{ currentRegion.name }}</a-tag>
          <a-input v-model:value="keyword" allow-clear placeholder="搜索系统编码 / 名称" style="width: 190px" />
          <a-select v-model:value="selectedBuilding" allow-clear placeholder="筛选楼栋" style="width: 140px">
            <a-select-option v-for="b in buildingOptions" :key="b" :value="b">{{ b }}</a-select-option>
          </a-select>
          <a-button :loading="loading" @click="refreshCatalog">刷新档案</a-button>
        </a-space>

        <a-space>
          <a-button
            v-if="can('masterdata.manage')"
            size="small"
            type="link"
            @click="router.push('/spatial-management')"
          >
            前往空间架构维护点位
          </a-button>
          <a-button v-if="can('facility.catalog.manage')" type="primary" @click="openCreateSystem">
            新增设施系统
          </a-button>
        </a-space>
      </div>
    </a-card>

    <div class="grid grid-cols-1 gap-4 lg:grid-cols-12">
      <a-card class="lg:col-span-4" size="small" title="设施系统列表">
        <a-spin :spinning="loading">
          <a-empty v-if="!filteredSystems.length" description="当前范围暂无设施系统" />
          <div v-else class="flex flex-col gap-2">
            <div
              v-for="sys in filteredSystems"
              :key="sys.id"
              :class="
                sys.id === activeSystemId
                  ? 'border-primary bg-primary/5'
                  : 'border-border hover:border-primary/50'
              "
              class="cursor-pointer rounded-lg border p-3 transition-colors"
              @click="loadSystemDetail(sys.id)"
            >
              <div class="flex items-center justify-between gap-2">
                <span class="font-medium">{{ sys.name }}</span>
                <a-tag>{{ sys.building }}</a-tag>
              </div>
              <div class="mt-1 text-xs text-muted-foreground">
                {{ sys.code }} · {{ categoryMap.get(sys.category) || sys.category }}
              </div>
            </div>
          </div>
        </a-spin>
      </a-card>

      <div class="flex flex-col gap-4 lg:col-span-8">
        <a-spin :spinning="detailLoading">
          <template v-if="detail">
            <a-card class="mb-4" size="small" :title="`回路档案 · ${detail.system.name}`">
              <template #extra>
                <a-space v-if="canEditActiveSystem">
                  <a-button size="small" @click="openEditSystem">编辑系统</a-button>
                  <a-button size="small" type="primary" @click="openSubModal('circuit')">新增回路</a-button>
                </a-space>
              </template>
              <a-table
                :columns="circuitColumns"
                :data-source="detail.circuits"
                :pagination="false"
                row-key="id"
                size="small"
              >
                <template #bodyCell="{ column, record }">
                  <template v-if="column.key === 'circuit'">
                    <div class="font-medium">{{ record.name }}</div>
                    <div class="text-xs text-muted-foreground">{{ record.code }}</div>
                  </template>
                  <template v-else-if="column.key === 'areas'">
                    {{ areasForCircuit(record.id) }}
                  </template>
                  <template v-else-if="column.key === 'actions'">
                    <a-space v-if="canEditActiveSystem" size="small">
                      <a-button size="small" type="link" @click="openSubModal('circuit', record as FacilityCircuit)">
                        编辑
                      </a-button>
                      <a-button size="small" type="link" @click="openCoverageDrawer(record as FacilityCircuit)">
                        配置覆盖
                      </a-button>
                    </a-space>
                  </template>
                </template>
              </a-table>
            </a-card>

            <a-card size="small" title="保护区域档案">
              <template #extra>
                <a-button v-if="canEditActiveSystem" size="small" type="primary" @click="openSubModal('area')">
                  新增保护区域
                </a-button>
              </template>
              <a-table
                :columns="areaColumns"
                :data-source="detail.areas"
                :pagination="false"
                row-key="id"
                size="small"
              >
                <template #bodyCell="{ column, record }">
                  <template v-if="column.key === 'area'">
                    <div class="font-medium">{{ record.name }}</div>
                    <div class="text-xs text-muted-foreground">{{ record.code }}</div>
                  </template>
                  <template v-else-if="column.key === 'actions'">
                    <a-button
                      v-if="canEditActiveSystem"
                      size="small"
                      type="link"
                      @click="openSubModal('area', record as FacilityArea)"
                    >
                      编辑
                    </a-button>
                  </template>
                </template>
              </a-table>
            </a-card>
          </template>
          <a-card v-else>
            <a-empty description="请从左侧选择消防设施系统查看档案" />
          </a-card>
        </a-spin>
      </div>
    </div>

    <!-- 新建/编辑设施系统弹窗 -->
    <a-modal
      v-model:open="sysModalOpen"
      :confirm-loading="saving"
      :title="editingSysId == null ? '新增设施系统' : '编辑设施系统'"
      @ok="submitSystem"
    >
      <a-form layout="vertical">
        <a-form-item v-if="editingSysId == null" label="所属楼栋与关联点位" required>
          <a-select v-model:value="sysForm.locationId" placeholder="请选择关联点位">
            <a-select-option v-for="loc in manageableLocations" :key="loc.id" :value="loc.id">
              {{ loc.building }} · {{ loc.name }} ({{ loc.code }})
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="系统编码（≤50 字符）" required>
          <a-input v-model:value="sysForm.code" :maxlength="50" />
        </a-form-item>
        <a-form-item label="系统名称（≤100 字符）" required>
          <a-input v-model:value="sysForm.name" :maxlength="100" />
        </a-form-item>
        <a-form-item label="设施类别" required>
          <a-select v-model:value="sysForm.category">
            <a-select-option v-for="cat in categories" :key="cat.code" :value="cat.code">
              {{ cat.label }}
            </a-select-option>
          </a-select>
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 新建/编辑回路或保护区域弹窗 -->
    <a-modal
      v-model:open="subModalOpen"
      :confirm-loading="saving"
      :title="
        subModalKind === 'circuit'
          ? editingSubId == null
            ? '新增回路'
            : '编辑回路'
          : editingSubId == null
            ? '新增保护区域'
            : '编辑保护区域'
      "
      @ok="submitSubModal"
    >
      <a-form layout="vertical">
        <a-form-item label="编码（≤50 字符）" required>
          <a-input v-model:value="subForm.code" :maxlength="50" />
        </a-form-item>
        <a-form-item label="名称（≤100 字符）" required>
          <a-input v-model:value="subForm.name" :maxlength="100" />
        </a-form-item>
        <a-form-item v-if="subModalKind === 'area'" label="楼层（选填，≤40 字符）">
          <a-input v-model:value="subForm.floor" :maxlength="40" placeholder="例如：1F" />
        </a-form-item>
      </a-form>
    </a-modal>

    <!-- 配置回路覆盖关系抽屉 -->
    <a-drawer
      v-model:open="coverageOpen"
      :title="activeCircuit ? `配置覆盖保护区域 · ${activeCircuit.name} (v${activeCircuit.coverageVersion})` : '配置覆盖'"
      width="440"
    >
      <a-empty v-if="!detail?.areas.length" description="请先在本设施系统下新增保护区域" />
      <a-checkbox-group v-else v-model:value="selectedAreaIds" class="flex flex-col gap-2">
        <a-checkbox v-for="area in detail.areas" :key="area.id" :value="area.id">
          {{ area.code }} · {{ area.name }}<template v-if="area.floor">（{{ area.floor }}）</template>
        </a-checkbox>
      </a-checkbox-group>
      <template #footer>
        <div class="flex justify-end gap-2">
          <a-button @click="coverageOpen = false">取消</a-button>
          <a-button :loading="saving" type="primary" @click="submitCoverage">保存覆盖关系</a-button>
        </div>
      </template>
    </a-drawer>
  </Page>
</template>
