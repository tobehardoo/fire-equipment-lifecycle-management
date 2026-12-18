<script setup lang="ts">
import { computed, defineAsyncComponent, h, onBeforeUnmount, onMounted, ref } from "vue";
import {
  getMetrics,
  getScene,
  type DisplayMetrics,
  type DisplayScene,
  type MarkerRiskStatus,
} from "./api";
import {
  RISK_META,
  aggregateCampusRisk,
  collectFacilityOptions,
  summarizeBuildingOverlay,
  type BuildingOverlayState,
  type OverlayMode,
} from "./displayState";
import DisplayRingChart from "./DisplayRingChart.vue";

type LeftDrawer = "buildings" | "floors" | null;
type RightDrawer = "risk" | "inspection" | "facility" | null;
type BuildingQuickFilter = "all" | "risk" | "pending";

interface SceneControlsHandle {
  zoomIn?: () => void;
  zoomOut?: () => void;
  setTopView?: () => void;
  resetView?: () => void;
}

// Public status and the building list must not wait for WebGL code.
const sceneModuleOptions = {
  delay: 0,
  timeout: 20_000,
  loadingComponent: {
    render: () => h("p", { class: "scene-module-status", role: "status" }, "正在加载三维场景…"),
  },
  errorComponent: {
    render: () =>
      h(
        "p",
        { class: "scene-module-status", role: "status" },
        "三维场景未能加载。仍可通过两侧功能面板查看公开数据，刷新页面可重试。",
      ),
  },
};
const CampusScene = defineAsyncComponent({
  ...sceneModuleOptions,
  loader: async () => (await import("./CampusScene.vue")).default,
});
const PublishedScene = defineAsyncComponent({
  ...sceneModuleOptions,
  loader: async () => (await import("./PublishedScene.vue")).default,
});
const FloorScene = defineAsyncComponent({
  ...sceneModuleOptions,
  loader: async () => (await import("./FloorScene.vue")).default,
});

const scene = ref<DisplayScene | null>(null);
const metrics = ref<DisplayMetrics | null>(null);
const selectedKey = ref<string | null>(null);
const selectedFloorKey = ref<string | null>(null);
const selectedMarkerId = ref<number | null>(null);
const autoTour = ref(true);
const loading = ref(true);
const sceneError = ref("");
const metricsError = ref("");

const isWideScreen = typeof window !== "undefined" && window.innerWidth >= 1280;
const activeLeftDrawer = ref<LeftDrawer>(isWideScreen ? "buildings" : null);
const activeRightDrawer = ref<RightDrawer>(isWideScreen ? "risk" : null);
const overlayMode = ref<OverlayMode>("none");
const facilityFilter = ref<string[]>([]);

const buildingQuery = ref("");
const buildingQuickFilter = ref<BuildingQuickFilter>("all");
const activeSceneRef = ref<SceneControlsHandle | null>(null);

const lastMetricsSyncMs = ref<number | null>(null);
const nowMs = ref(Date.now());
const isFullscreen = ref(false);
const fullscreenSupported = computed(
  () => typeof document !== "undefined" && Boolean(document.fullscreenEnabled),
);

let metricsTimer: number | undefined;
let sceneTimer: number | undefined;
let tourTimer: number | undefined;
let clockTimer: number | undefined;
let controller: AbortController | undefined;

const selectedScene = computed(() =>
  scene.value?.buildings.find((item) => item.key === selectedKey.value),
);
const buildingMetrics = computed(() =>
  new Map(metrics.value?.buildings.map((item) => [item.key, item])),
);
const selectedMetrics = computed(() =>
  selectedScene.value ? buildingMetrics.value.get(selectedScene.value.key) : undefined,
);
const buildingFloors = computed(() => {
  if (!selectedScene.value) return [];
  return (scene.value?.floors ?? []).filter((item) => item.building === selectedScene.value?.key);
});
const selectedFloor = computed(() =>
  selectedFloorKey.value
    ? buildingFloors.value.find((item) => item.floor === selectedFloorKey.value) ?? null
    : null,
);
const selectedFloorMetrics = computed(() => {
  if (!selectedFloor.value || !selectedMetrics.value?.floors) return undefined;
  return selectedMetrics.value.floors.find((item) => item.floor === selectedFloor.value?.floor);
});
const floorMarkerStatuses = computed(() =>
  new Map((selectedFloorMetrics.value?.markers ?? []).map((item) => [item.locationId, item])),
);
const visibleFloorMarkers = computed(() => {
  const markers = selectedFloor.value?.markers ?? [];
  if (facilityFilter.value.length === 0) return markers;
  return markers.filter((marker) => {
    const categories = floorMarkerStatuses.value.get(marker.locationId)?.facilityCategories ?? [];
    return categories.some((code) => facilityFilter.value.includes(code));
  });
});
const selectedMarker = computed(() =>
  selectedFloor.value?.markers.find((item) => item.locationId === selectedMarkerId.value) ?? null,
);
const selectedMarkerStatus = computed(() =>
  selectedMarker.value ? floorMarkerStatuses.value.get(selectedMarker.value.locationId) : undefined,
);

const buildingOverlays = computed<Record<string, BuildingOverlayState>>(() => {
  const result: Record<string, BuildingOverlayState> = {};
  for (const building of scene.value?.buildings ?? []) {
    result[building.key] = summarizeBuildingOverlay(
      building.key,
      buildingMetrics.value.get(building.key),
      facilityFilter.value,
    );
  }
  return result;
});

const filteredBuildings = computed(() => {
  const q = buildingQuery.value.trim().toLowerCase();
  return (scene.value?.buildings ?? []).filter((building) => {
    if (q && !building.label.toLowerCase().includes(q) && !building.key.toLowerCase().includes(q)) {
      return false;
    }
    const overlay = buildingOverlays.value[building.key];
    if (buildingQuickFilter.value === "risk") {
      return overlay ? overlay.riskLevel !== "normal" : false;
    }
    if (buildingQuickFilter.value === "pending") {
      return Boolean(overlay?.hasPendingInspection);
    }
    return true;
  });
});

const showTourBanner = computed(
  () =>
    autoTour.value &&
    Boolean(selectedScene.value) &&
    !selectedFloor.value &&
    !activeLeftDrawer.value &&
    !activeRightDrawer.value,
);

const campusRisk = computed(() => aggregateCampusRisk(metrics.value?.buildings ?? []));
const riskChartSegments = computed(() => [
  { label: "正常", value: campusRisk.value.normal, color: "var(--display-risk-ok)" },
  { label: "临期", value: campusRisk.value.dueSoon, color: "var(--display-risk-soon)" },
  { label: "超期", value: campusRisk.value.overdue, color: "var(--display-risk-over)" },
  { label: "异常", value: campusRisk.value.abnormal, color: "var(--display-risk-abnormal)" },
]);
const inspectionChartSegments = computed(() => [
  { label: "已完成", value: inspection.value?.completed ?? 0, color: "var(--display-risk-ok)" },
  { label: "待巡检", value: inspection.value?.pending ?? 0, color: "rgba(240, 164, 100, 0.38)" },
]);
const facilityOptions = computed(() => collectFacilityOptions(metrics.value?.buildings ?? []));

const inspection = computed(() =>
  selectedScene.value ? selectedMetrics.value?.inspection : metrics.value?.campus.inspection,
);
const inspectionTotal = computed(
  () => (inspection.value?.completed ?? 0) + (inspection.value?.pending ?? 0),
);
const inspectionPercent = computed(() =>
  inspectionTotal.value
    ? Math.round(((inspection.value?.completed ?? 0) / inspectionTotal.value) * 100)
    : 0,
);
const pendingBuildings = computed(() =>
  (scene.value?.buildings ?? [])
    .map((building) => ({
      key: building.key,
      label: building.label,
      overlay: buildingOverlays.value[building.key],
    }))
    .filter((item) => (item.overlay?.pendingCount ?? 0) > 0)
    .sort((a, b) => (b.overlay?.pendingCount ?? 0) - (a.overlay?.pendingCount ?? 0)),
);
const riskRankedBuildings = computed(() => {
  const weight: Record<MarkerRiskStatus, number> = { abnormal: 4, overdue: 3, dueSoon: 2, normal: 1 };
  return (scene.value?.buildings ?? [])
    .map((building) => ({
      key: building.key,
      label: building.label,
      overlay: buildingOverlays.value[building.key],
    }))
    .sort((a, b) => {
      const wa = weight[a.overlay?.riskLevel ?? "normal"];
      const wb = weight[b.overlay?.riskLevel ?? "normal"];
      if (wb !== wa) return wb - wa;
      return (b.overlay?.risk.total ?? 0) - (a.overlay?.risk.total ?? 0);
    });
});

const updatedAt = computed(() =>
  metrics.value?.updatedAt
    ? new Date(metrics.value.updatedAt).toLocaleString("zh-CN", { hour12: false })
    : "—",
);
const staleSeconds = computed(() => {
  if (lastMetricsSyncMs.value === null) return 0;
  return Math.max(0, Math.floor((nowMs.value - lastMetricsSyncMs.value) / 1000));
});
const isDataStale = computed(() => Boolean(metricsError.value) || staleSeconds.value >= 45);
const error = computed(() => [sceneError.value, metricsError.value].filter(Boolean).join("；"));

function refreshInOrder<T>(
  read: (signal?: AbortSignal) => Promise<T>,
  apply: (data: T) => void,
  setError: (message: string) => void,
  fallback: string,
) {
  let requested = 0;
  let settled = 0;
  return async () => {
    const sequence = ++requested;
    const signal = controller?.signal;
    try {
      const data = await read(signal);
      if (signal?.aborted || sequence < settled) return;
      settled = sequence;
      apply(data);
      setError("");
    } catch (cause) {
      if (signal?.aborted || sequence < settled) return;
      settled = sequence;
      setError(cause instanceof Error ? cause.message : fallback);
    }
  };
}

// An older response may update the UI while a newer request is pending,
// but cannot overwrite a newer result that already settled.
const refreshMetrics = refreshInOrder(
  getMetrics,
  (next) => {
    metrics.value = next;
    lastMetricsSyncMs.value = Date.now();
    nowMs.value = lastMetricsSyncMs.value;
  },
  (message) => { metricsError.value = message; },
  "数据刷新失败",
);
const refreshScene = refreshInOrder(
  getScene,
  (next) => {
    scene.value = next;
    if (selectedKey.value && !next.buildings.some((item) => item.key === selectedKey.value)) {
      selectedKey.value = null;
      selectedFloorKey.value = null;
      selectedMarkerId.value = null;
    }
  },
  (message) => { sceneError.value = message; },
  "场景加载失败",
);

async function reload() {
  loading.value = !metrics.value || !scene.value;
  try {
    await Promise.all([refreshScene(), refreshMetrics()]);
  } finally {
    loading.value = false;
  }
}

function selectBuilding(key: string, fromUser = true) {
  selectedKey.value = key;
  selectedFloorKey.value = null;
  selectedMarkerId.value = null;
  if (fromUser) {
    autoTour.value = false;
    activeLeftDrawer.value = "buildings";
  }
}

function selectFloor(floor: string | null) {
  selectedFloorKey.value = floor;
  selectedMarkerId.value = null;
  autoTour.value = false;
  if (floor) activeLeftDrawer.value = "floors";
}

function selectMarker(locationId: number) {
  selectedMarkerId.value = locationId;
  autoTour.value = false;
  activeLeftDrawer.value = "floors";
}

function returnToOverview() {
  selectedFloorKey.value = null;
  selectedMarkerId.value = null;
  selectedKey.value = null;
  autoTour.value = false;
}

function toggleLeftDrawer(drawer: Exclude<LeftDrawer, null>) {
  activeLeftDrawer.value = activeLeftDrawer.value === drawer ? null : drawer;
}

function toggleOverlayMode(mode: Exclude<OverlayMode, "none">) {
  autoTour.value = false;
  if (overlayMode.value === mode && activeRightDrawer.value === mode) {
    overlayMode.value = "none";
    activeRightDrawer.value = null;
  } else {
    overlayMode.value = mode;
    activeRightDrawer.value = mode;
  }
}

function toggleFacilityDrawer() {
  activeRightDrawer.value = activeRightDrawer.value === "facility" ? null : "facility";
}

function toggleFacilityCategory(code: string) {
  autoTour.value = false;
  if (facilityFilter.value.includes(code)) {
    facilityFilter.value = facilityFilter.value.filter((item) => item !== code);
  } else {
    facilityFilter.value = [...facilityFilter.value, code];
  }
}

function clearFacilityFilter() {
  facilityFilter.value = [];
}

function statusLabel(status: string | undefined): string {
  if (status === "abnormal") return RISK_META.abnormal.label;
  if (status === "overdue") return RISK_META.overdue.label;
  if (status === "dueSoon") return RISK_META.dueSoon.label;
  return RISK_META.normal.label;
}

function statusBadge(status: string | undefined): string {
  if (status === "abnormal") return RISK_META.abnormal.badge;
  if (status === "overdue") return RISK_META.overdue.badge;
  if (status === "dueSoon") return RISK_META.dueSoon.badge;
  return RISK_META.normal.badge;
}

function facilityLabel(code: string): string {
  return facilityOptions.value.find((item) => item.code === code)?.label ?? code;
}

function nextTour() {
  if (!autoTour.value || !scene.value?.buildings.length) return;
  const items = scene.value.buildings;
  const index = items.findIndex((item) => item.key === selectedKey.value);
  selectedKey.value = items[(index + 1) % items.length].key;
  selectedFloorKey.value = null;
  selectedMarkerId.value = null;
}

function toggleTour() {
  autoTour.value = !autoTour.value;
  if (autoTour.value) nextTour();
}

async function toggleFullscreen() {
  if (!fullscreenSupported.value) return;
  try {
    if (document.fullscreenElement) {
      await document.exitFullscreen();
    } else {
      await document.documentElement.requestFullscreen();
    }
  } catch {
    // Fullscreen may be rejected outside user gesture; ignore gracefully.
  }
}

function syncFullscreenState() {
  isFullscreen.value = typeof document !== "undefined" && Boolean(document.fullscreenElement);
}

function handleKeydown(event: KeyboardEvent) {
  const target = event.target as HTMLElement | null;
  if (
    target &&
    (target.tagName === "INPUT" ||
      target.tagName === "TEXTAREA" ||
      target.tagName === "SELECT" ||
      target.isContentEditable)
  ) {
    return;
  }
  if (event.key === "Escape") {
    if (selectedMarkerId.value !== null) {
      selectedMarkerId.value = null;
    } else if (activeLeftDrawer.value || activeRightDrawer.value) {
      activeLeftDrawer.value = null;
      activeRightDrawer.value = null;
    } else if (selectedFloorKey.value) {
      selectFloor(null);
    } else if (selectedKey.value) {
      returnToOverview();
    }
  } else if (event.key === " " || event.code === "Space") {
    event.preventDefault();
    toggleTour();
  } else if (event.key === "r" || event.key === "R") {
    returnToOverview();
    activeSceneRef.value?.resetView?.();
  } else if (event.key === "f" || event.key === "F") {
    void toggleFullscreen();
  }
}

onMounted(() => {
  controller = new AbortController();
  void reload();
  metricsTimer = window.setInterval(refreshMetrics, 15_000);
  sceneTimer = window.setInterval(refreshScene, 60_000);
  tourTimer = window.setInterval(nextTour, 10_000);
  clockTimer = window.setInterval(() => { nowMs.value = Date.now(); }, 5_000);
  window.addEventListener("keydown", handleKeydown);
  document.addEventListener("fullscreenchange", syncFullscreenState);
});
onBeforeUnmount(() => {
  controller?.abort();
  window.clearInterval(metricsTimer);
  window.clearInterval(sceneTimer);
  window.clearInterval(tourTimer);
  window.clearInterval(clockTimer);
  window.removeEventListener("keydown", handleKeydown);
  document.removeEventListener("fullscreenchange", syncFullscreenState);
});
</script>

<template>
  <div class="display-shell">
    <!-- 顶部紧凑态势条 -->
    <header class="topbar">
      <div class="brand">
        <span class="brand-mark" aria-hidden="true">✳</span>
        <div>
          <strong>消防安全态势</strong>
          <span>
            {{ scene ? (scene.source === "published" ? "已发布模型" : "示例场景") : "公开大屏" }}
            <template v-if="scene"> · {{ scene.version }}</template>
          </span>
        </div>
      </div>

      <section v-if="metrics" class="kpi-strip" aria-label="园区汇总">
        <div class="kpi-pill">
          <span>楼栋</span>
          <strong>{{ metrics.campus.buildingCount }}<small>栋</small></strong>
        </div>
        <div class="kpi-pill">
          <span>消防设施</span>
          <strong>{{ metrics.campus.facilitySystems }}<small>套</small></strong>
        </div>
        <div class="kpi-pill">
          <span>今日巡检</span>
          <strong>
            {{ metrics.campus.inspection.completed }}
            <small>/ {{ metrics.campus.inspection.completed + metrics.campus.inspection.pending }}</small>
          </strong>
        </div>
        <div class="kpi-pill warning">
          <span>未解除影响区域</span>
          <strong>{{ metrics.campus.unresolvedAreas }}<small>处</small></strong>
        </div>
      </section>

      <div class="topbar-actions">
        <span class="live-indicator" :class="{ stale: isDataStale }">
          <i class="live-dot"></i>
          <time>{{ updatedAt }}</time>
          <em v-if="isDataStale" class="stale-badge">
            {{ metricsError ? "刷新异常" : `已延迟 ${staleSeconds}s` }}
          </em>
        </span>
        <button
          type="button"
          class="hud-btn"
          :class="{ active: autoTour }"
          :aria-pressed="autoTour"
          title="快捷键 Space"
          @click="toggleTour"
        >
          {{ autoTour ? "Ⅱ 暂停轮播" : "▶ 开始轮播" }}
        </button>
        <button type="button" class="hud-btn" @click="reload">↻ 刷新数据</button>
        <button
          v-if="fullscreenSupported"
          type="button"
          class="hud-btn"
          :aria-pressed="isFullscreen"
          title="快捷键 F"
          @click="toggleFullscreen"
        >
          {{ isFullscreen ? "⤡ 退出全屏" : "⤢ 全屏" }}
        </button>
      </div>
    </header>

    <!-- 全屏主舞台 -->
    <main class="stage-viewport">
      <div v-if="error" class="floating-notice" role="alert">
        {{
          scene && metrics
            ? "部分数据暂不可用，当前显示上次成功获取的结果。"
            : "展示数据暂不可用。"
        }}
        {{ error }}
      </div>
      <div v-if="loading" class="floating-loading">正在读取园区公开数据…</div>

      <div v-if="scene && scene.buildings.length" class="scene-stage">
        <FloorScene
          v-if="selectedFloor"
          ref="activeSceneRef"
          :floor="selectedFloor"
          :statuses="selectedFloorMetrics?.markers ?? []"
          :selected-location-id="selectedMarkerId"
          :facility-filter="facilityFilter"
          @select-marker="selectMarker"
        />
        <PublishedScene
          v-else-if="scene.model"
          ref="activeSceneRef"
          :model="scene.model"
          :selected-key="selectedKey"
          :overlay-mode="overlayMode"
          :building-overlays="buildingOverlays"
          :has-facility-filter="facilityFilter.length > 0"
          @select="selectBuilding"
        />
        <CampusScene
          v-else
          ref="activeSceneRef"
          :buildings="scene.buildings"
          :selected-key="selectedKey"
          :overlay-mode="overlayMode"
          :building-overlays="buildingOverlays"
          :has-facility-filter="facilityFilter.length > 0"
          @select="selectBuilding"
        />
      </div>
      <div v-else-if="scene && !scene.buildings.length" class="empty-scene">
        尚无已登记楼栋。请在后台维护楼栋与设施档案。
      </div>

      <!-- 无人值守轮播聚焦态势浮卡 -->
      <section
        v-if="showTourBanner && selectedScene"
        class="tour-banner"
        aria-label="当前轮播楼栋态势"
      >
        <div class="tour-banner-head">
          <span class="tour-tag">轮播聚焦</span>
          <span v-if="selectedScene.region" class="region-tag">{{ selectedScene.region }}</span>
          <strong>{{ selectedScene.label }}</strong>
          <span
            v-if="selectedMetrics"
            :class="['status-tag', buildingOverlays[selectedScene.key]?.riskLevel ?? 'normal']"
          >
            {{ statusBadge(buildingOverlays[selectedScene.key]?.riskLevel) }}
            {{ statusLabel(buildingOverlays[selectedScene.key]?.riskLevel) }}
          </span>
        </div>
        <div v-if="selectedMetrics" class="tour-banner-metrics">
          <span>设施 {{ selectedMetrics.facilitySystems }} 套</span>
          <span>今日巡检 {{ inspectionPercent }}%（待检 {{ selectedMetrics.inspection.pending }}）</span>
        </div>
        <div v-else class="tour-banner-metrics">
          <span>楼栋数据待同步</span>
        </div>
        <button
          type="button"
          class="tour-detail-btn"
          @click="selectBuilding(selectedScene.key)"
        >
          查看详情 →
        </button>
      </section>

      <!-- 3D 点位悬浮信息卡（楼层下钻点击点位时显示） -->
      <div v-if="selectedFloor && selectedMarker" class="marker-popover" role="status">
        <div class="popover-head">
          <strong>{{ selectedMarker.label }}</strong>
          <span :class="['status-tag', selectedMarkerStatus?.status ?? 'normal']">
            {{ statusBadge(selectedMarkerStatus?.status) }} {{ statusLabel(selectedMarkerStatus?.status) }}
          </span>
        </div>
        <p v-if="selectedMarker.area" class="popover-area">区域：{{ selectedMarker.area }}</p>
        <p class="popover-counts">
          正常 {{ selectedMarkerStatus?.normal ?? 0 }} ·
          临期 {{ selectedMarkerStatus?.dueSoon ?? 0 }} ·
          超期 {{ selectedMarkerStatus?.overdue ?? 0 }} ·
          异常 {{ selectedMarkerStatus?.abnormal ?? 0 }}
        </p>
      </div>

      <!-- 左侧悬浮功能栏：空间导航 -->
      <nav v-if="scene && metrics" class="side-rail left-rail" aria-label="空间导航">
        <button
          type="button"
          class="rail-btn"
          :class="{ active: !selectedKey }"
          title="快捷键 R"
          @click="returnToOverview"
        >
          <span class="rail-icon" aria-hidden="true">⌖</span>
          <span>园区总览</span>
        </button>
        <button
          type="button"
          class="rail-btn"
          :class="{ active: activeLeftDrawer === 'buildings' }"
          :aria-expanded="activeLeftDrawer === 'buildings'"
          @click="toggleLeftDrawer('buildings')"
        >
          <span class="rail-icon" aria-hidden="true">◫</span>
          <span>楼栋索引</span>
        </button>
        <button
          type="button"
          class="rail-btn"
          :class="{ active: activeLeftDrawer === 'floors' }"
          :aria-expanded="activeLeftDrawer === 'floors'"
          @click="toggleLeftDrawer('floors')"
        >
          <span class="rail-icon" aria-hidden="true">▤</span>
          <span>楼层下钻</span>
        </button>
      </nav>

      <!-- 左侧可展开半透明抽屉 -->
      <aside
        v-if="scene && metrics && activeLeftDrawer"
        class="floating-drawer left-drawer detail-panel"
        aria-label="楼栋与巡检信息"
      >
        <template v-if="activeLeftDrawer === 'buildings'">
          <div class="drawer-header">
            <div>
              <p class="eyebrow">NAVIGATION / 01</p>
              <h2>
                {{ selectedScene?.label || "园区概览" }}
                <span v-if="selectedScene?.region" class="region-tag">{{ selectedScene.region }}</span>
              </h2>
            </div>
            <button type="button" class="close-btn" aria-label="收起左侧面板" @click="activeLeftDrawer = null">×</button>
          </div>

          <div class="drawer-section">
            <p v-if="selectedScene && !selectedMetrics" class="no-categories" role="status">
              楼栋数据待同步，请稍候刷新。
            </p>
            <template v-else>
              <div class="progress-block">
                <div class="progress-title">
                  <span>今日巡检进度</span>
                  <strong>{{ inspectionPercent }}%</strong>
                </div>
                <div class="progress-track">
                  <span :style="{ width: `${inspectionPercent}%` }"></span>
                </div>
                <p>已完成 {{ inspection?.completed ?? 0 }} 项 · 待巡检 {{ inspection?.pending ?? 0 }} 项</p>
              </div>

              <div class="category-heading">
                <span>设施类别</span>
                <strong>{{ selectedMetrics?.facilitySystems ?? metrics.campus.facilitySystems }} <small>套</small></strong>
              </div>
              <template v-if="selectedScene">
                <ul v-if="selectedMetrics?.categories.length" class="category-list">
                  <li v-for="item in selectedMetrics.categories" :key="item.code">
                    <span>{{ item.label }}</span>
                    <strong>{{ item.count }}</strong>
                  </li>
                </ul>
                <p v-else class="no-categories">此楼栋暂无设施分类数据。</p>
                <button
                  v-if="buildingFloors.length"
                  type="button"
                  class="drawer-action-btn"
                  @click="activeLeftDrawer = 'floors'"
                >
                  查看楼层点位（{{ buildingFloors.length }} 层）→
                </button>
              </template>
            </template>
          </div>

          <div class="drawer-section">
            <div class="category-heading">
              <span>楼栋列表</span>
              <strong>{{ filteredBuildings.length }} / {{ scene.buildings.length }} <small>栋</small></strong>
            </div>
            <div class="search-controls">
              <input
                v-model="buildingQuery"
                type="search"
                class="drawer-search"
                placeholder="搜索楼栋名称…"
                aria-label="搜索楼栋名称"
              />
              <div class="quick-filter-row" role="group" aria-label="楼栋状态快筛">
                <button
                  type="button"
                  class="quick-pill"
                  :class="{ active: buildingQuickFilter === 'all' }"
                  @click="buildingQuickFilter = 'all'"
                >
                  全部
                </button>
                <button
                  type="button"
                  class="quick-pill"
                  :class="{ active: buildingQuickFilter === 'risk' }"
                  @click="buildingQuickFilter = 'risk'"
                >
                  有风险
                </button>
                <button
                  type="button"
                  class="quick-pill"
                  :class="{ active: buildingQuickFilter === 'pending' }"
                  @click="buildingQuickFilter = 'pending'"
                >
                  待巡检
                </button>
              </div>
            </div>

            <div v-if="filteredBuildings.length" class="building-list">
              <button
                v-for="(building, index) in filteredBuildings"
                :key="building.key"
                type="button"
                class="building-button"
                :class="{
                  active: selectedKey === building.key,
                  dimmed: facilityFilter.length > 0 && !buildingOverlays[building.key]?.matchesFacility,
                }"
                :aria-pressed="selectedKey === building.key"
                @click="selectBuilding(building.key)"
              >
                <span class="building-number">{{ String(index + 1).padStart(2, "0") }}</span>
                <span class="building-name">
                  <strong>
                    {{ building.label }}
                    <em v-if="building.region" class="building-region">{{ building.region }}</em>
                  </strong>
                  <small>
                    {{
                      buildingMetrics.has(building.key)
                        ? `${buildingMetrics.get(building.key)?.facilitySystems} 套设施`
                        : "数据待同步"
                    }}
                  </small>
                </span>
                <span
                  v-if="buildingMetrics.has(building.key)"
                  :class="['mini-risk', buildingOverlays[building.key]?.riskLevel ?? 'normal']"
                >
                  {{ statusBadge(buildingOverlays[building.key]?.riskLevel) }}
                </span>
              </button>
            </div>
            <p v-else class="no-categories">
              {{ scene.buildings.length ? "没有符合筛选条件的楼栋。" : "没有可展示的楼栋。" }}
            </p>
          </div>
        </template>

        <template v-else-if="activeLeftDrawer === 'floors'">
          <div class="drawer-header">
            <div>
              <p class="eyebrow">FLOOR DRILLDOWN / 02</p>
              <h2>{{ selectedScene ? `${selectedScene.label} · 楼层点位` : "楼层点位下钻" }}</h2>
            </div>
            <button type="button" class="close-btn" aria-label="收起楼层面板" @click="activeLeftDrawer = null">×</button>
          </div>

          <div v-if="!selectedScene" class="drawer-section">
            <p class="no-categories">请先选择一栋楼，再切换楼层查看点位分布。</p>
            <div class="building-list">
              <button
                v-for="building in scene.buildings"
                :key="building.key"
                type="button"
                class="building-button"
                @click="selectBuilding(building.key); activeLeftDrawer = 'floors'"
              >
                <strong>{{ building.label }}</strong>
                <span>→</span>
              </button>
            </div>
          </div>

          <div v-else class="drawer-section">
            <template v-if="buildingFloors.length">
              <div class="floor-pills">
                <button
                  v-for="fl in buildingFloors"
                  :key="fl.floor"
                  type="button"
                  :class="['floor-pill', { active: selectedFloorKey === fl.floor }]"
                  @click="selectFloor(fl.floor)"
                >
                  {{ fl.label || fl.floor }}
                </button>
              </div>
              <div v-if="selectedFloor" class="floor-marker-summary">
                <p class="floor-counts">
                  正常 {{ selectedFloorMetrics?.normal ?? 0 }} ·
                  临期 {{ selectedFloorMetrics?.dueSoon ?? 0 }} ·
                  超期 {{ selectedFloorMetrics?.overdue ?? 0 }} ·
                  异常 {{ selectedFloorMetrics?.abnormal ?? 0 }}
                </p>
                <ul v-if="visibleFloorMarkers.length" class="category-list marker-list">
                  <li
                    v-for="marker in visibleFloorMarkers"
                    :key="marker.locationId"
                    :class="{ selected: selectedMarkerId === marker.locationId }"
                    @click="selectMarker(marker.locationId)"
                  >
                    <span>{{ marker.label }}<small v-if="marker.area"> · {{ marker.area }}</small></span>
                    <strong :class="['status-tag', floorMarkerStatuses.get(marker.locationId)?.status ?? 'normal']">
                      {{ statusBadge(floorMarkerStatuses.get(marker.locationId)?.status) }}
                      {{ statusLabel(floorMarkerStatuses.get(marker.locationId)?.status) }}
                    </strong>
                  </li>
                </ul>
                <p v-else class="no-categories">
                  {{ facilityFilter.length ? "当前设施筛选条件下，该楼层无匹配点位。" : "该楼层暂未绑定器材点位。" }}
                </p>
              </div>
              <p v-else class="no-categories">请选择上方楼层查看三维点位分布。</p>
            </template>
            <p v-else class="no-categories">该楼栋暂无楼层点位数据。</p>
          </div>
        </template>
      </aside>

      <!-- 右侧悬浮功能栏：业务图层 -->
      <nav v-if="scene && metrics" class="side-rail right-rail" aria-label="业务图层">
        <button
          type="button"
          class="rail-btn"
          :class="{ active: overlayMode === 'risk' }"
          :aria-pressed="overlayMode === 'risk'"
          @click="toggleOverlayMode('risk')"
        >
          <span class="rail-icon" aria-hidden="true">◈</span>
          <span>风险着色</span>
        </button>
        <button
          type="button"
          class="rail-btn"
          :class="{ active: overlayMode === 'inspection' }"
          :aria-pressed="overlayMode === 'inspection'"
          @click="toggleOverlayMode('inspection')"
        >
          <span class="rail-icon" aria-hidden="true">✓</span>
          <span>巡检进度</span>
        </button>
        <button
          type="button"
          class="rail-btn"
          :class="{ active: activeRightDrawer === 'facility' || facilityFilter.length > 0 }"
          :aria-expanded="activeRightDrawer === 'facility'"
          @click="toggleFacilityDrawer"
        >
          <span class="rail-icon" aria-hidden="true">⧖</span>
          <span>设施筛选</span>
        </button>
      </nav>

      <!-- 画布右下角迷你视角工具条 -->
      <div v-if="scene && scene.buildings.length" class="viewport-controls" role="group" aria-label="视角快捷控制">
        <button type="button" class="vc-btn" title="放大视角" aria-label="放大视角" @click="activeSceneRef?.zoomIn?.()">+</button>
        <button type="button" class="vc-btn" title="缩小视角" aria-label="缩小视角" @click="activeSceneRef?.zoomOut?.()">−</button>
        <button type="button" class="vc-btn" title="切换俯视图" @click="activeSceneRef?.setTopView?.()">俯视</button>
        <button type="button" class="vc-btn" title="复位视角 (R)" @click="activeSceneRef?.resetView?.()">复位</button>
      </div>

      <!-- 右侧可展开半透明抽屉 -->
      <aside
        v-if="scene && metrics && activeRightDrawer"
        class="floating-drawer right-drawer"
        aria-label="图层与筛选详情"
      >
        <template v-if="activeRightDrawer === 'risk'">
          <div class="drawer-header">
            <div>
              <p class="eyebrow">RISK LAYER / 01</p>
              <h2>风险着色态势</h2>
            </div>
            <button type="button" class="close-btn" aria-label="收起风险面板" @click="activeRightDrawer = null">×</button>
          </div>
          <div class="drawer-section">
            <DisplayRingChart
              title="园区点位风险分布"
              :center-value="String(campusRisk.total)"
              center-label="点位总数"
              :segments="riskChartSegments"
            />
            <div class="risk-grid">
              <div class="risk-cell ok"><span>● 正常</span><strong>{{ campusRisk.normal }}</strong></div>
              <div class="risk-cell soon"><span>▲ 临期</span><strong>{{ campusRisk.dueSoon }}</strong></div>
              <div class="risk-cell over"><span>■ 超期</span><strong>{{ campusRisk.overdue }}</strong></div>
              <div class="risk-cell abnormal"><span>◆ 异常</span><strong>{{ campusRisk.abnormal }}</strong></div>
            </div>
          </div>
          <div class="drawer-section">
            <div class="category-heading">
              <span>楼栋风险排行</span>
              <strong>{{ riskRankedBuildings.length }} <small>栋</small></strong>
            </div>
            <div class="building-list">
              <button
                v-for="item in riskRankedBuildings"
                :key="item.key"
                type="button"
                class="building-button"
                :class="{ active: selectedKey === item.key }"
                @click="selectBuilding(item.key)"
              >
                <strong>{{ item.label }}</strong>
                <span :class="['status-tag', item.overlay?.riskLevel ?? 'normal']">
                  {{ statusBadge(item.overlay?.riskLevel) }} {{ statusLabel(item.overlay?.riskLevel) }}
                </span>
              </button>
            </div>
          </div>
        </template>

        <template v-else-if="activeRightDrawer === 'inspection'">
          <div class="drawer-header">
            <div>
              <p class="eyebrow">INSPECTION / 02</p>
              <h2>今日巡检进度</h2>
            </div>
            <button type="button" class="close-btn" aria-label="收起巡检面板" @click="activeRightDrawer = null">×</button>
          </div>
          <div class="drawer-section">
            <DisplayRingChart
              title="今日巡检完成率"
              :center-value="`${inspectionPercent}%`"
              center-label="今日完成率"
              :segments="inspectionChartSegments"
            />
            <div class="progress-block">
              <div class="progress-title">
                <span>{{ selectedScene ? selectedScene.label : "园区总进度" }}</span>
                <strong>{{ inspectionPercent }}%</strong>
              </div>
              <div class="progress-track">
                <span :style="{ width: `${inspectionPercent}%` }"></span>
              </div>
              <p>已完成 {{ inspection?.completed ?? 0 }} 项 · 待巡检 {{ inspection?.pending ?? 0 }} 项</p>
            </div>
          </div>
          <div class="drawer-section">
            <div class="category-heading">
              <span>待检楼栋</span>
              <strong>{{ pendingBuildings.length }} <small>栋</small></strong>
            </div>
            <div v-if="pendingBuildings.length" class="building-list">
              <button
                v-for="item in pendingBuildings"
                :key="item.key"
                type="button"
                class="building-button"
                :class="{ active: selectedKey === item.key }"
                @click="selectBuilding(item.key)"
              >
                <strong>{{ item.label }}</strong>
                <small>待检 {{ item.overlay?.pendingCount ?? 0 }} 项</small>
              </button>
            </div>
            <p v-else class="no-categories">今日各楼栋暂无待检器材。</p>
          </div>
        </template>

        <template v-else-if="activeRightDrawer === 'facility'">
          <div class="drawer-header">
            <div>
              <p class="eyebrow">FACILITY FILTER / 03</p>
              <h2>设施类别筛选</h2>
            </div>
            <button type="button" class="close-btn" aria-label="收起筛选面板" @click="activeRightDrawer = null">×</button>
          </div>
          <div class="drawer-section">
            <p class="no-categories">可多选过滤：园区视角高亮包含该类设施的楼栋，楼层视角过滤匹配点位。</p>
            <div v-if="facilityOptions.length" class="chip-grid">
              <button
                v-for="opt in facilityOptions"
                :key="opt.code"
                type="button"
                class="filter-chip"
                :class="{ active: facilityFilter.includes(opt.code) }"
                :aria-pressed="facilityFilter.includes(opt.code)"
                @click="toggleFacilityCategory(opt.code)"
              >
                <span>{{ opt.label }}</span>
                <strong>{{ opt.count }}</strong>
              </button>
            </div>
            <p v-else class="no-categories">暂无设施类别统计。</p>
            <button
              v-if="facilityFilter.length"
              type="button"
              class="drawer-action-btn"
              @click="clearFacilityFilter"
            >
              清空设施筛选（{{ facilityFilter.length }}）
            </button>
          </div>
        </template>
      </aside>
    </main>

    <!-- 底部层级面包屑与状态图例 -->
    <footer class="bottom-hud">
      <div class="breadcrumbs" aria-label="场景层级">
        <button type="button" class="crumb-btn" @click="returnToOverview">园区全景</button>
        <template v-if="selectedScene">
          <span class="crumb-sep" aria-hidden="true">/</span>
          <button type="button" class="crumb-btn" @click="selectFloor(null)">{{ selectedScene.label }}</button>
        </template>
        <template v-if="selectedFloor">
          <span class="crumb-sep" aria-hidden="true">/</span>
          <span class="crumb-current">{{ selectedFloor.label || selectedFloor.floor }}</span>
        </template>
        <button
          v-if="selectedFloor"
          type="button"
          class="overview-button-inline"
          @click="selectFloor(null)"
        >
          返回楼栋全景
        </button>
        <button
          v-if="selectedKey"
          type="button"
          class="overview-button-inline"
          @click="returnToOverview"
        >
          返回全景 ↗
        </button>
      </div>

      <div class="hud-chips">
        <button
          v-if="overlayMode !== 'none'"
          type="button"
          class="active-chip"
          @click="overlayMode = 'none'"
        >
          图层：{{ overlayMode === "risk" ? "风险着色" : "巡检进度" }} ×
        </button>
        <button
          v-for="code in facilityFilter"
          :key="code"
          type="button"
          class="active-chip"
          @click="toggleFacilityCategory(code)"
        >
          设施：{{ facilityLabel(code) }} ×
        </button>
      </div>

      <div class="legend" aria-label="状态图例">
        <span class="legend-item ok">● 正常</span>
        <span class="legend-item soon">▲ 临期</span>
        <span class="legend-item over">■ 超期</span>
        <span class="legend-item abnormal">◆ 异常</span>
      </div>
    </footer>
  </div>
</template>
