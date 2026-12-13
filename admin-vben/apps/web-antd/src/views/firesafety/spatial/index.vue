<script lang="ts" setup>
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';

import { Page } from '@vben/common-ui';

import {
  createBuilding,
  createLocation,
  createRegion,
  fetchSpatialTree,
  updateBuilding,
  updateLocation,
  updateRegion,
  type BuildingNode,
  type LocationNode,
  type RegionNode,
} from '#/api/firesafety/spatial';
import { refreshDynamicRegionMenus } from '#/router/guard';

defineOptions({ name: 'SpatialManagementView' });

const router = useRouter();

const loading = ref(false);
const saving = ref(false);
const error = ref('');
const notice = ref('');
const regions = ref<RegionNode[]>([]);
const activeRegionId = ref<number | undefined>(undefined);
const activeBuildingId = ref<number | undefined>(undefined);

const regionDrawerOpen = ref(false);
const editingRegionId = ref<null | number>(null);
const regionDraft = reactive({ code: '', enabled: true, name: '', sortOrder: 10 });

const buildingDrawerOpen = ref(false);
const editingBuildingId = ref<null | number>(null);
const buildingDraft = reactive({
  code: '',
  enabled: true,
  name: '',
  regionId: undefined as number | undefined,
  sortOrder: 10,
});

const locationDrawerOpen = ref(false);
const editingLocationId = ref<null | number>(null);
const locationDraft = reactive({
  area: '',
  buildingId: undefined as number | undefined,
  floor: '',
  locationCode: '',
  name: '',
  regionId: undefined as number | undefined,
});

const buildings = computed<Array<BuildingNode & { regionName: string }>>(() => {
  return regions.value.flatMap((r) => {
    if (activeRegionId.value != null && r.id !== activeRegionId.value) return [];
    return r.buildings.map((b) => ({ ...b, regionName: r.name }));
  });
});

const locations = computed<Array<LocationNode & { buildingName: string; regionName: string }>>(() => {
  return buildings.value.flatMap((b) => {
    if (activeBuildingId.value != null && b.id !== activeBuildingId.value) return [];
    return b.locations.map((loc) => ({
      ...loc,
      buildingName: b.name,
      regionName: b.regionName,
    }));
  });
});

const allBuildings = computed<Array<BuildingNode & { regionName: string }>>(() =>
  regions.value.flatMap((r) => r.buildings.map((b) => ({ ...b, regionName: r.name }))),
);

const locationColumns = [
  { dataIndex: 'locationCode', key: 'locationCode', title: '点位编码', width: 130 },
  { dataIndex: 'name', key: 'name', title: '点位名称', width: 160 },
  { dataIndex: 'regionName', key: 'regionName', title: '所属片区', width: 120 },
  { dataIndex: 'buildingName', key: 'buildingName', title: '所属楼栋', width: 120 },
  { dataIndex: 'floor', key: 'floor', title: '楼层', width: 90 },
  { dataIndex: 'area', key: 'area', title: '区域', width: 120 },
  { key: 'actions', title: '操作', width: 90 },
];

const regionColumns = [
  { dataIndex: 'name', key: 'name', title: '片区名称', width: 160 },
  { dataIndex: 'code', key: 'code', title: '片区编码', width: 130 },
  { align: 'right' as const, key: 'buildingCount', title: '楼栋数', width: 90 },
  { align: 'right' as const, dataIndex: 'sortOrder', key: 'sortOrder', title: '排序', width: 80 },
  { dataIndex: 'enabled', key: 'enabled', title: '状态', width: 88 },
  { key: 'actions', title: '操作', width: 120 },
];

const buildingColumns = [
  { dataIndex: 'name', key: 'name', title: '楼栋名称', width: 150 },
  { dataIndex: 'code', key: 'code', title: '楼栋编码', width: 120 },
  { dataIndex: 'regionName', key: 'regionName', title: '所属片区', width: 120 },
  { key: 'floors', title: '包含楼层', width: 180 },
  { align: 'right' as const, key: 'locCount', title: '点位数', width: 90 },
  { dataIndex: 'enabled', key: 'enabled', title: '状态', width: 88 },
  { key: 'actions', title: '操作', width: 100 },
];

async function refresh() {
  loading.value = true;
  error.value = '';
  try {
    regions.value = await fetchSpatialTree(true);
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '无法加载空间架构数据';
  } finally {
    loading.value = false;
  }
}

function openCreateRegion() {
  editingRegionId.value = null;
  Object.assign(regionDraft, { code: '', enabled: true, name: '', sortOrder: (regions.value.length + 1) * 10 });
  regionDrawerOpen.value = true;
}

function openEditRegion(row: RegionNode) {
  editingRegionId.value = row.id;
  Object.assign(regionDraft, {
    code: row.code,
    enabled: row.enabled,
    name: row.name,
    sortOrder: row.sortOrder,
  });
  regionDrawerOpen.value = true;
}

async function saveRegion() {
  saving.value = true;
  error.value = '';
  notice.value = '';
  try {
    if (editingRegionId.value == null) {
      await createRegion({ ...regionDraft });
      notice.value = '片区已创建，侧边栏菜单已同步';
    } else {
      await updateRegion(editingRegionId.value, { ...regionDraft });
      notice.value = '片区已更新，侧边栏菜单已同步';
    }
    regionDrawerOpen.value = false;
    await refresh();
    await refreshDynamicRegionMenus(router);
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '保存片区失败';
  } finally {
    saving.value = false;
  }
}

function openCreateBuilding() {
  editingBuildingId.value = null;
  Object.assign(buildingDraft, {
    code: '',
    enabled: true,
    name: '',
    regionId: activeRegionId.value ?? regions.value[0]?.id,
    sortOrder: 10,
  });
  buildingDrawerOpen.value = true;
}

function openEditBuilding(row: BuildingNode) {
  editingBuildingId.value = row.id;
  Object.assign(buildingDraft, {
    code: row.code,
    enabled: row.enabled,
    name: row.name,
    regionId: row.regionId,
    sortOrder: row.sortOrder,
  });
  buildingDrawerOpen.value = true;
}

async function saveBuilding() {
  if (!buildingDraft.regionId) {
    error.value = '请选择所属区域';
    return;
  }
  saving.value = true;
  error.value = '';
  notice.value = '';
  try {
    if (editingBuildingId.value == null) {
      await createBuilding({
        code: buildingDraft.code,
        enabled: buildingDraft.enabled,
        name: buildingDraft.name,
        regionId: buildingDraft.regionId,
        sortOrder: buildingDraft.sortOrder,
      });
      notice.value = '楼栋已创建';
    } else {
      await updateBuilding(editingBuildingId.value, {
        enabled: buildingDraft.enabled,
        name: buildingDraft.name,
        regionId: buildingDraft.regionId,
        sortOrder: buildingDraft.sortOrder,
      });
      notice.value = '楼栋已更新，关联点位已同步归属';
    }
    buildingDrawerOpen.value = false;
    await refresh();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '保存楼栋失败';
  } finally {
    saving.value = false;
  }
}

function openCreateLocation() {
  editingLocationId.value = null;
  const fallbackBuilding = buildings.value.find((b) => b.id === activeBuildingId.value) ?? buildings.value[0];
  Object.assign(locationDraft, {
    area: '',
    buildingId: fallbackBuilding?.id,
    floor: '',
    locationCode: '',
    name: '',
    regionId: fallbackBuilding?.regionId ?? activeRegionId.value ?? regions.value[0]?.id,
  });
  locationDrawerOpen.value = true;
}

function openEditLocation(row: LocationNode) {
  editingLocationId.value = row.id;
  Object.assign(locationDraft, {
    area: row.area ?? '',
    buildingId: row.buildingId ?? undefined,
    floor: row.floor ?? '',
    locationCode: row.locationCode,
    name: row.name,
    regionId: row.regionId ?? undefined,
  });
  locationDrawerOpen.value = true;
}

async function saveLocation() {
  const building = allBuildings.value.find((b) => b.id === locationDraft.buildingId);
  if (!building) {
    error.value = '请选择所属楼栋';
    return;
  }
  saving.value = true;
  error.value = '';
  notice.value = '';
  try {
    const payload = {
      area: locationDraft.area.trim() || undefined,
      building: building.name,
      buildingId: building.id,
      floor: locationDraft.floor.trim() || undefined,
      locationCode: locationDraft.locationCode.trim(),
      name: locationDraft.name.trim(),
      regionId: building.regionId,
    };
    if (editingLocationId.value == null) {
      await createLocation(payload);
      notice.value = '点位已创建';
    } else {
      await updateLocation(editingLocationId.value, payload);
      notice.value = '点位已更新';
    }
    locationDrawerOpen.value = false;
    await refresh();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '保存点位失败';
  } finally {
    saving.value = false;
  }
}

onMounted(() => {
  void refresh();
});
</script>

<template>
  <Page
    description="统一维护「片区 → 楼栋 → 楼层/点位」三级空间架构，左侧导航菜单按启用的片区自动生成"
    title="空间架构管理"
  >
    <a-alert v-if="error" :message="error" class="mb-4" closable show-icon type="error" @close="error = ''" />
    <a-alert v-if="notice" :message="notice" class="mb-4" closable show-icon type="success" @close="notice = ''" />

    <a-card class="mb-5" title="1. 片区管理">
      <template #extra>
        <a-space>
          <a-button :loading="loading" @click="refresh">刷新</a-button>
          <a-button type="primary" @click="openCreateRegion">新建片区</a-button>
        </a-space>
      </template>

      <a-table
        :columns="regionColumns"
        :data-source="regions"
        :loading="loading"
        :pagination="false"
        row-key="id"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'buildingCount'">
            {{ record.buildings.length }} 栋
          </template>
          <template v-else-if="column.key === 'enabled'">
            <a-tag :color="record.enabled ? 'green' : 'default'">
              {{ record.enabled ? '启用' : '停用' }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-space size="small">
              <a-button size="small" type="link" @click="openEditRegion(record)">编辑</a-button>
              <a-button size="small" type="link" @click="activeRegionId = record.id">看楼栋</a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-card title="2. 楼栋与楼层点位分布">
      <template #extra>
        <a-space>
          <a-select
            v-model:value="activeRegionId"
            allow-clear
            placeholder="按片区筛选"
            style="width: 160px"
          >
            <a-select-option v-for="r in regions" :key="r.id" :value="r.id">{{ r.name }}</a-select-option>
          </a-select>
          <a-button type="primary" @click="openCreateBuilding">新建楼栋</a-button>
        </a-space>
      </template>

      <a-table
        :columns="buildingColumns"
        :data-source="buildings"
        :loading="loading"
        :pagination="false"
        row-key="id"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'floors'">
            <template v-if="record.floors.length">
              <a-tag v-for="f in record.floors" :key="f" color="blue">{{ f }}</a-tag>
            </template>
            <span v-else class="text-xs text-gray-400">暂无点位楼层</span>
          </template>
          <template v-else-if="column.key === 'locCount'">
            {{ record.locations.length }} 个
          </template>
          <template v-else-if="column.key === 'enabled'">
            <a-tag :color="record.enabled ? 'green' : 'default'">
              {{ record.enabled ? '启用' : '停用' }}
            </a-tag>
          </template>
          <template v-else-if="column.key === 'actions'">
            <a-space>
              <a-button size="small" type="link" @click="openEditBuilding(record)">编辑</a-button>
              <a-button size="small" type="link" @click="activeBuildingId = record.id">看点位</a-button>
            </a-space>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-card class="mt-4" title="3. 点位管理">
      <template #extra>
        <a-space>
          <a-select
            v-model:value="activeBuildingId"
            allow-clear
            placeholder="按楼栋筛选"
            style="width: 180px"
          >
            <a-select-option v-for="b in buildings" :key="b.id" :value="b.id">
              {{ b.regionName }} · {{ b.name }}
            </a-select-option>
          </a-select>
          <a-button type="primary" @click="openCreateLocation">新建点位</a-button>
        </a-space>
      </template>

      <a-table
        :columns="locationColumns"
        :data-source="locations"
        :loading="loading"
        :pagination="{ pageSize: 10, showSizeChanger: false }"
        row-key="id"
        size="middle"
      >
        <template #bodyCell="{ column, record }">
          <template v-if="column.key === 'floor'">{{ record.floor || '-' }}</template>
          <template v-else-if="column.key === 'area'">{{ record.area || '-' }}</template>
          <template v-else-if="column.key === 'actions'">
            <a-button size="small" type="link" @click="openEditLocation(record)">编辑</a-button>
          </template>
        </template>
      </a-table>
    </a-card>

    <a-drawer
      v-model:open="regionDrawerOpen"
      :title="editingRegionId == null ? '新建片区' : '编辑片区'"
      width="420"
    >
      <a-form layout="vertical">
        <a-form-item v-if="editingRegionId == null" label="片区编码（英文/数字，用于路由）" required>
          <a-input v-model:value="regionDraft.code" placeholder="例如：north" />
        </a-form-item>
        <a-form-item label="片区名称" required>
          <a-input v-model:value="regionDraft.name" placeholder="例如：教学片区" />
        </a-form-item>
        <a-form-item label="排序">
          <a-input-number v-model:value="regionDraft.sortOrder" :min="0" style="width: 100%" />
        </a-form-item>
        <a-form-item label="启用状态">
          <a-switch v-model:checked="regionDraft.enabled" checked-children="启用" un-checked-children="停用" />
        </a-form-item>
      </a-form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <a-button @click="regionDrawerOpen = false">取消</a-button>
          <a-button :loading="saving" type="primary" @click="saveRegion">保存</a-button>
        </div>
      </template>
    </a-drawer>

    <a-drawer
      v-model:open="buildingDrawerOpen"
      :title="editingBuildingId == null ? '新建楼栋' : '编辑楼栋'"
      width="420"
    >
      <a-form layout="vertical">
        <a-form-item label="所属片区" required>
          <a-select v-model:value="buildingDraft.regionId" placeholder="请选择所属片区">
            <a-select-option v-for="r in regions" :key="r.id" :value="r.id">{{ r.name }}</a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item v-if="editingBuildingId == null" label="楼栋编码" required>
          <a-input v-model:value="buildingDraft.code" placeholder="例如：BLD-3" />
        </a-form-item>
        <a-form-item label="楼栋名称" required>
          <a-input v-model:value="buildingDraft.name" placeholder="例如：3号楼" />
        </a-form-item>
        <a-form-item label="排序">
          <a-input-number v-model:value="buildingDraft.sortOrder" :min="0" style="width: 100%" />
        </a-form-item>
        <a-form-item label="启用状态">
          <a-switch v-model:checked="buildingDraft.enabled" checked-children="启用" un-checked-children="停用" />
        </a-form-item>
      </a-form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <a-button @click="buildingDrawerOpen = false">取消</a-button>
          <a-button :loading="saving" type="primary" @click="saveBuilding">保存</a-button>
        </div>
      </template>
    </a-drawer>

    <a-drawer
      v-model:open="locationDrawerOpen"
      :title="editingLocationId == null ? '新建点位' : '编辑点位'"
      width="420"
    >
      <a-form layout="vertical">
        <a-form-item label="所属楼栋" required>
          <a-select v-model:value="locationDraft.buildingId" placeholder="请选择所属楼栋">
            <a-select-option v-for="b in allBuildings" :key="b.id" :value="b.id">
              {{ b.regionName }} · {{ b.name }}
            </a-select-option>
          </a-select>
        </a-form-item>
        <a-form-item label="点位编码" required>
          <a-input v-model:value="locationDraft.locationCode" placeholder="例如：LOC-T1-1F-01" />
        </a-form-item>
        <a-form-item label="点位名称" required>
          <a-input v-model:value="locationDraft.name" placeholder="例如：1F东侧消火栓箱" />
        </a-form-item>
        <a-form-item label="楼层">
          <a-input v-model:value="locationDraft.floor" placeholder="例如：1F" />
        </a-form-item>
        <a-form-item label="区域/房间">
          <a-input v-model:value="locationDraft.area" placeholder="例如：东侧走廊" />
        </a-form-item>
      </a-form>
      <template #footer>
        <div class="flex justify-end gap-2">
          <a-button @click="locationDrawerOpen = false">取消</a-button>
          <a-button :loading="saving" type="primary" @click="saveLocation">保存</a-button>
        </div>
      </template>
    </a-drawer>
  </Page>
</template>
