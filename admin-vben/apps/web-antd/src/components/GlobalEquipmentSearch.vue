<script lang="ts" setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue';

import { useRole } from '@legacy-admin/hooks/useRole';

import { fetchScopedLedger, type EquipmentItemView } from '#/api/firesafety/equipment';
import { fetchSpatialTree, type RegionNode } from '#/api/firesafety/spatial';
import EquipmentDetailDrawer from '#/components/EquipmentDetailDrawer.vue';
import { RISK_TAG_META } from '#/views/firesafety/equipment/equipmentHelpers';

const { can } = useRole();
const canSearch = computed(() => can('equipment.view'));

const searchText = ref<string | undefined>(undefined);
const searching = ref(false);
const hasSearched = ref(false);
const searchFailed = ref(false);
const options = ref<EquipmentItemView[]>([]);
const regions = ref<RegionNode[]>([]);

const notFoundText = computed(() => {
  if (searching.value) return '搜索中...';
  if (searchFailed.value) return '搜索失败，请稍后重试';
  if (hasSearched.value) return '未找到匹配器材';
  return '输入编号或序列号查找';
});

const drawerOpen = ref(false);
const selectedId = ref<null | number>(null);

let debounceTimer: ReturnType<typeof setTimeout> | undefined;
let searchSeq = 0;

async function ensureRegions() {
  if (regions.value.length) return;
  try {
    regions.value = await fetchSpatialTree(false);
  } catch {
    regions.value = [];
  }
}

async function runSearch(query: string) {
  const trimmed = query.trim();
  if (!trimmed) {
    options.value = [];
    hasSearched.value = false;
    searchFailed.value = false;
    return;
  }
  const seq = ++searchSeq;
  searching.value = true;
  searchFailed.value = false;
  try {
    const res = await fetchScopedLedger({ current: 1, keyword: trimmed, size: 10 });
    if (seq !== searchSeq) return;
    options.value = res.records ?? [];
    hasSearched.value = true;
  } catch {
    if (seq === searchSeq) {
      options.value = [];
      searchFailed.value = true;
    }
  } finally {
    if (seq === searchSeq) searching.value = false;
  }
}

function handleSearch(val: string) {
  if (debounceTimer) clearTimeout(debounceTimer);
  debounceTimer = setTimeout(() => {
    void runSearch(val);
  }, 240);
}

function handleSelect(val: number) {
  selectedId.value = val;
  drawerOpen.value = true;
  void ensureRegions();
  searchText.value = undefined;
}

watch(canSearch, (allowed) => {
  if (!allowed) options.value = [];
});

onBeforeUnmount(() => {
  if (debounceTimer) clearTimeout(debounceTimer);
});
</script>

<template>
  <div v-if="canSearch" class="mr-2 flex items-center">
    <a-select
      v-model:value="searchText"
      :filter-option="false"
      :loading="searching"
      :not-found-content="notFoundText"
      allow-clear
      placeholder="快搜器材编号 / 序列号"
      show-search
      size="small"
      style="width: 220px"
      @search="handleSearch"
      @select="handleSelect"
    >
      <a-select-option v-for="item in options" :key="item.id" :value="item.id">
        <div class="flex items-center justify-between gap-2 text-xs">
          <span class="font-medium">{{ item.equipmentNo }}</span>
          <a-tag :color="RISK_TAG_META[item.riskLevel]?.color || 'default'" class="mr-0 text-[11px]">
            {{ RISK_TAG_META[item.riskLevel]?.label || item.riskLevel }}
          </a-tag>
        </div>
        <div class="truncate text-[11px] text-muted-foreground">
          {{ item.modelName || '—' }} · {{ item.locationName || '在库待启用' }}
        </div>
      </a-select-option>
    </a-select>

    <EquipmentDetailDrawer
      v-model:open="drawerOpen"
      :allow-actions="false"
      :equipment-id="selectedId"
      :regions="regions"
      :show-go-to-region="true"
    />
  </div>
</template>
