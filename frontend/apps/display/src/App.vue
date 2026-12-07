<script setup lang="ts">
import { computed, defineAsyncComponent, h, onBeforeUnmount, onMounted, ref } from "vue";
import {
  getMetrics,
  getScene,
  type DisplayMetrics,
  type DisplayScene,
} from "./api";

// Public status and the building list must not wait for WebGL code.
const sceneModuleOptions = {
  delay: 0,
  timeout: 20_000,
  loadingComponent: { render: () => h("p", { class: "scene-module-status", role: "status" }, "正在加载三维场景…") },
  errorComponent: { render: () => h("p", { class: "scene-module-status", role: "status" },
    "三维场景未能加载。仍可从楼栋索引查看数据，刷新页面可重试。") },
};
const CampusScene = defineAsyncComponent({ ...sceneModuleOptions, loader: async () => (await import("./CampusScene.vue")).default });
const PublishedScene = defineAsyncComponent({ ...sceneModuleOptions, loader: async () => (await import("./PublishedScene.vue")).default });
const FloorScene = defineAsyncComponent({ ...sceneModuleOptions, loader: async () => (await import("./FloorScene.vue")).default });

const scene = ref<DisplayScene | null>(null);
const metrics = ref<DisplayMetrics | null>(null);
const selectedKey = ref<string | null>(null);
const selectedFloorKey = ref<string | null>(null);
const selectedMarkerId = ref<number | null>(null);
const autoTour = ref(true);
const loading = ref(true);
const sceneError = ref("");
const metricsError = ref("");
let metricsTimer: number | undefined;
let sceneTimer: number | undefined;
let tourTimer: number | undefined;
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
const inspection = computed(
  () => selectedScene.value ? selectedMetrics.value?.inspection : metrics.value?.campus.inspection,
);
const inspectionTotal = computed(
  () => (inspection.value?.completed ?? 0) + (inspection.value?.pending ?? 0),
);
const inspectionPercent = computed(() =>
  inspectionTotal.value
    ? Math.round(
        ((inspection.value?.completed ?? 0) / inspectionTotal.value) * 100,
      )
    : 0,
);
const updatedAt = computed(() =>
  metrics.value?.updatedAt
    ? new Date(metrics.value.updatedAt).toLocaleString("zh-CN", {
        hour12: false,
      })
    : "—",
);
const error = computed(() =>
  [sceneError.value, metricsError.value].filter(Boolean).join("；"),
);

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
const refreshMetrics = refreshInOrder(getMetrics,
  (next) => { metrics.value = next; },
  (message) => { metricsError.value = message; }, "数据刷新失败",
);
const refreshScene = refreshInOrder(getScene,
  (next) => {
    scene.value = next;
    if (selectedKey.value && !next.buildings.some((item) => item.key === selectedKey.value)) {
      selectedKey.value = null;
    }
  },
  (message) => { sceneError.value = message; }, "场景加载失败",
);

async function reload() {
  loading.value = !metrics.value || !scene.value;
  try {
    await Promise.all([refreshScene(), refreshMetrics()]);
  } finally {
    loading.value = false;
  }
}

function select(key: string) {
  selectedKey.value = key;
  selectedFloorKey.value = null;
  selectedMarkerId.value = null;
  autoTour.value = false;
}

function selectFloor(floor: string | null) {
  selectedFloorKey.value = floor;
  selectedMarkerId.value = null;
  autoTour.value = false;
}

function returnToOverview() {
  selectedFloorKey.value = null;
  selectedMarkerId.value = null;
  selectedKey.value = null;
  autoTour.value = false;
}

function statusLabel(status: string | undefined): string {
  if (status === "abnormal") return "异常";
  if (status === "overdue") return "超期";
  if (status === "dueSoon") return "临期";
  return "正常";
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

onMounted(() => {
  controller = new AbortController();
  void reload();
  metricsTimer = window.setInterval(refreshMetrics, 15_000);
  sceneTimer = window.setInterval(refreshScene, 60_000);
  tourTimer = window.setInterval(nextTour, 10_000);
});
onBeforeUnmount(() => {
  controller?.abort();
  window.clearInterval(metricsTimer);
  window.clearInterval(sceneTimer);
  window.clearInterval(tourTimer);
});
</script>

<template>
  <div class="display-shell">
    <header class="topbar">
      <div class="brand">
        <span class="brand-mark">✳</span>
        <div>
          <strong>消防安全态势</strong
          ><span>FIRE SAFETY · CAMPUS OVERVIEW</span>
        </div>
      </div>
      <div class="topbar-right">
        <span class="live-dot"></span><span>公开展示</span
        ><span class="separator"></span><time>{{ updatedAt }}</time>
      </div>
    </header>

    <main class="dashboard">
      <section class="intro">
        <div>
          <p class="eyebrow">园区总览 / 实时态势</p>
          <h1>看见每一栋楼的安全状态<span>.</span></h1>
          <p class="subtitle">楼栋级消防设施与今日巡检进度 · 园区三维场景</p>
        </div>
        <div class="intro-actions">
          <button type="button" class="ghost-button" @click="reload">
            ↻ 刷新数据</button
          ><button
            type="button"
            class="accent-button"
            :aria-pressed="autoTour"
            @click="toggleTour"
          >
            {{ autoTour ? "Ⅱ 暂停轮播" : "▶ 开始轮播" }}
          </button>
        </div>
      </section>

      <div v-if="error" class="notice" role="alert">
        {{
          scene && metrics
            ? "部分数据暂不可用，当前显示上次成功获取的结果。"
            : "展示数据暂不可用。"
        }}
        {{ error }}
      </div>
      <div v-if="loading" class="loading">正在读取园区公开数据…</div>

      <template v-if="scene && metrics">
        <section class="stat-row" aria-label="园区汇总">
          <article class="stat-card">
            <span>楼栋总数</span>
            <div>
              <strong>{{ metrics.campus.buildingCount }}</strong
              ><small>栋</small>
            </div>
            <p>园区登记楼栋</p>
          </article>
          <article class="stat-card">
            <span>消防设施系统</span>
            <div>
              <strong>{{ metrics.campus.facilitySystems }}</strong
              ><small>套</small>
            </div>
            <p>按设施档案统计</p>
          </article>
          <article class="stat-card">
            <span>今日巡检</span>
            <div>
              <strong>{{ metrics.campus.inspection.completed }}</strong
              ><small
                >/
                {{
                  metrics.campus.inspection.completed +
                  metrics.campus.inspection.pending
                }}</small
              >
            </div>
            <p>已完成 / 今日应检</p>
          </article>
          <article class="stat-card warning">
            <span>未解除影响区域</span>
            <div>
              <strong>{{ metrics.campus.unresolvedAreas }}</strong
              ><small>处</small>
            </div>
            <p>仅展示园区总量</p>
          </article>
        </section>

        <div class="content-grid">
          <section class="scene-panel" aria-labelledby="scene-title">
            <div class="panel-heading">
              <div>
                <p class="eyebrow">CAMPUS / 01</p>
                <h2 id="scene-title">园区三维场景</h2>
              </div>
              <span class="scene-badge">{{ scene.source === "published" ? "已发布模型" : "示例场景" }}</span>
            </div>
            <div v-if="scene.buildings.length" class="scene-frame">
              <FloorScene v-if="selectedFloor" :floor="selectedFloor"
                :statuses="selectedFloorMetrics?.markers ?? []"
                :selected-location-id="selectedMarkerId"
                @select-marker="selectedMarkerId = $event" />
              <PublishedScene v-else-if="scene.model" :model="scene.model"
                :selected-key="selectedKey" @select="select" />
              <CampusScene v-else
                :buildings="scene.buildings"
                :selected-key="selectedKey"
                @select="select"
              />
              <div class="scene-caption">
                {{ selectedFloor
                  ? `${selectedFloor.building} · ${selectedFloor.label || selectedFloor.floor} 点位分布`
                  : "点选场景中的楼栋或下方卡片，查看公开信息" }}
              </div>
              <div v-if="selectedKey" class="overview-actions">
                <button
                  v-if="selectedFloor"
                  class="overview-button-inline"
                  type="button"
                  @click="selectFloor(null)"
                >
                  返回楼栋全景
                </button>
                <button
                  class="overview-button-inline"
                  type="button"
                  @click="returnToOverview"
                >
                  返回全景 ↗
                </button>
              </div>
            </div>
            <div v-else class="empty-scene">
              尚无已登记楼栋。请在后台维护楼栋与设施档案。
            </div>
            <div class="scene-footer">
              <span>SCENE VERSION / {{ scene.version }}</span
              ><span>数据每 15 秒刷新</span>
            </div>
          </section>

          <aside class="detail-panel" aria-label="楼栋与巡检信息">
            <div class="panel-heading">
              <div>
                <p class="eyebrow">BUILDING / 02</p>
                <h2>{{ selectedScene?.label || "园区概览" }}</h2>
              </div>
              <span class="detail-index">{{
                selectedScene ? "楼栋视角" : "全景视角"
              }}</span>
            </div>
            <p class="detail-intro">
              {{
                selectedScene
                  ? "当前楼栋公开消防数据"
                  : "选择楼栋，查看设施类别与巡检进度。"
              }}
            </p>
            <p v-if="selectedScene && !selectedMetrics" class="no-categories" role="status">
              楼栋数据待同步，请稍候刷新。
            </p>
            <template v-else>
              <div class="progress-block">
                <div class="progress-title">
                  <span>今日巡检进度</span
                  ><strong>{{ inspectionPercent }}%</strong>
                </div>
                <div class="progress-track">
                  <span :style="{ width: `${inspectionPercent}%` }"></span>
                </div>
                <p>
                  已完成 {{ inspection?.completed ?? 0 }} 项 · 待巡检
                  {{ inspection?.pending ?? 0 }} 项
                </p>
              </div>
              <div class="category-heading">
                <span>设施类别</span
                ><strong
                  >{{
                    selectedMetrics?.facilitySystems ??
                    metrics.campus.facilitySystems
                  }}
                  <small>套</small></strong
                >
              </div>
              <template v-if="selectedScene">
                <ul
                  v-if="selectedMetrics?.categories.length"
                  class="category-list"
                >
                  <li v-for="item in selectedMetrics.categories" :key="item.code">
                    <span>{{ item.label }}</span
                    ><strong>{{ item.count }}</strong>
                  </li>
                </ul>
                <p v-else class="no-categories">此楼栋暂无设施分类数据。</p>
                <div v-if="buildingFloors.length" class="floor-drilldown">
                  <div class="category-heading">
                    <span>楼层点位下钻</span>
                    <strong>{{ buildingFloors.length }} <small>层</small></strong>
                  </div>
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
                    <ul v-if="selectedFloor.markers.length" class="category-list">
                      <li
                        v-for="marker in selectedFloor.markers"
                        :key="marker.locationId"
                        :class="{ selected: selectedMarkerId === marker.locationId }"
                      >
                        <span>{{ marker.label }}<small v-if="marker.area"> · {{ marker.area }}</small></span>
                        <strong :class="['status-tag', floorMarkerStatuses.get(marker.locationId)?.status ?? 'normal']">
                          {{ statusLabel(floorMarkerStatuses.get(marker.locationId)?.status) }}
                        </strong>
                      </li>
                    </ul>
                    <p v-else class="no-categories">该楼层暂未绑定器材点位。</p>
                  </div>
                </div>
              </template>
              <p v-else class="no-categories">
                设施分类按楼栋展示。请从场景或下方列表选择楼栋。
              </p>
            </template>
          </aside>
        </div>

        <section class="building-section">
          <div class="section-heading">
            <div>
              <p class="eyebrow">DIRECTORY / 03</p>
              <h2>楼栋索引</h2>
            </div>
            <span>点击卡片切换视角</span>
          </div>
          <div v-if="scene.buildings.length" class="building-list">
            <button
              v-for="(building, index) in scene.buildings"
              :key="building.key"
              type="button"
              :class="[
                'building-button',
                { active: selectedKey === building.key },
              ]"
              :aria-pressed="selectedKey === building.key"
              @click="select(building.key)"
            >
              <span class="building-number">{{
                String(index + 1).padStart(2, "0")
              }}</span
              ><strong>{{ building.label }}</strong
              ><small>{{
                buildingMetrics.has(building.key)
                  ? `${buildingMetrics.get(building.key)?.facilitySystems} 套设施`
                  : "数据待同步"
              }}</small><span class="arrow">↗</span>
            </button>
          </div>
          <p v-else class="no-categories">没有可展示的楼栋。</p>
        </section>
      </template>
    </main>
    <footer class="footer">
      <span>消防器材全生命周期管理系统</span
      ><span>公开数据视图 · 无人员与点位明细</span>
    </footer>
  </div>
</template>
