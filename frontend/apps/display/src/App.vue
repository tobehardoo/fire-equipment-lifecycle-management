<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from "vue";
import {
  getComplianceCoverage,
  getComplianceRiskReport,
  getComplianceTrends,
  getFacilityBoard,
  getMaintenanceSummary,
  getMetrics,
  getScene,
  logoutSession,
  type BuildingMetrics,
  type ComplianceRiskReport,
  type ComplianceTrendReport,
  type DisplayMetrics,
  type DisplayScene,
  type FacilityBoardArea,
  type LocationCoverageReport,
  type MaintenanceSummary,
  type MarkerRiskStatus,
} from "./api";
import { aggregateCampusRisk, summarizeBuildingRisk } from "./displayState";
import CampusVectorMap, { type MapLayer } from "./CampusVectorMap.vue";
import AgentCopilotDrawer from "./AgentCopilotDrawer.vue";
import LoginModal from "./LoginModal.vue";
import { useChatRuntime } from "./agent/composables/useChatRuntime";
import { useChatStore } from "./agent/stores/chat";

const THEME_KEY = "fe_display_theme";

const runtime = useChatRuntime();
const chatStore = useChatStore();

const theme = ref<"dark" | "light">(
  typeof localStorage !== "undefined" && localStorage.getItem(THEME_KEY) === "light" ? "light" : "dark",
);

const scene = ref<DisplayScene | null>(null);
const metrics = ref<DisplayMetrics | null>(null);
const coverage = ref<LocationCoverageReport | null>(null);
const trends = ref<ComplianceTrendReport | null>(null);
const riskReport = ref<ComplianceRiskReport | null>(null);
const facilityBoard = ref<FacilityBoardArea[] | null>(null);
const maintenanceSummary = ref<MaintenanceSummary | null>(null);

const activeRegion = ref<string>("all");
const activeLayer = ref<MapLayer>("risk");
const selectedKey = ref<string | null>(null);
const rightMode = ref<"analytics" | "agent">("analytics");
const loginOpen = ref(false);
const commandText = ref("");
const syncWaveKey = ref<string | null>(null);

const loading = ref(true);
const loadError = ref("");
const lastSyncLabel = ref("同步中");

let controller: AbortController | undefined;
let refreshTimer: number | undefined;
let waveTimer: number | undefined;
let metricsTurn = 0;

const user = computed(() => runtime.currentUser.value);
const isLoggedIn = computed(() => Boolean(user.value));

function applyTheme(next: "dark" | "light") {
  theme.value = next;
  if (typeof document !== "undefined") {
    document.documentElement.setAttribute("data-theme", next);
  }
  if (typeof localStorage !== "undefined") {
    localStorage.setItem(THEME_KEY, next);
  }
}

function toggleTheme() {
  applyTheme(theme.value === "dark" ? "light" : "dark");
}

const regions = computed(() => {
  const set = new Set<string>();
  for (const b of scene.value?.buildings ?? []) {
    const r = b.region?.trim();
    if (r) set.add(r);
  }
  return Array.from(set);
});

const metricsByKey = computed(() => {
  const map = new Map<string, BuildingMetrics>();
  for (const b of metrics.value?.buildings ?? []) map.set(b.key, b);
  return map;
});

const campusRisk = computed(() => aggregateCampusRisk(metrics.value?.buildings ?? []));

const availabilityRate = computed(() => {
  const total = campusRisk.value.total;
  if (total <= 0) return 100;
  const usable = campusRisk.value.normal + campusRisk.value.dueSoon;
  return Math.round((usable / total) * 1000) / 10;
});

const inspectionRate = computed(() => {
  const c = metrics.value?.campus.inspection.completed ?? 0;
  const p = metrics.value?.campus.inspection.pending ?? 0;
  if (c + p <= 0) return 100;
  return Math.round((c / (c + p)) * 1000) / 10;
});

const gapByBuilding = computed(() => {
  const map = new Map<string, number>();
  for (const loc of coverage.value?.locations ?? []) {
    if (loc.gapCount > 0) {
      map.set(loc.building, (map.get(loc.building) ?? 0) + loc.gapCount);
    }
  }
  return map;
});

const totalGapCount = computed(() => {
  let sum = 0;
  for (const v of gapByBuilding.value.values()) sum += v;
  return sum;
});

const topGapLocations = computed(() =>
  (coverage.value?.locations ?? [])
    .filter((l) => l.gapCount > 0)
    .sort((a, b) => b.gapCount - a.gapCount)
    .slice(0, 5),
);

const outageByBuilding = computed(() => {
  const map = new Map<string, number>();
  for (const area of facilityBoard.value ?? []) {
    if (area.openCount > 0) {
      map.set(area.building, (map.get(area.building) ?? 0) + 1);
    }
  }
  return map;
});

const activeOutageAreas = computed(() =>
  (facilityBoard.value ?? []).filter((a) => a.openCount > 0).slice(0, 4),
);

const topRiskBuildings = computed(() => {
  return (scene.value?.buildings ?? [])
    .map((b) => {
      const m = metricsByKey.value.get(b.key);
      const r = summarizeBuildingRisk(m);
      return { key: b.key, label: b.label, region: b.region ?? "", ...r };
    })
    .sort((a, b) => (b.overdue + b.abnormal) - (a.overdue + a.abnormal) || b.dueSoon - a.dueSoon)
    .slice(0, 4);
});

const selectedBuilding = computed(() =>
  selectedKey.value ? (scene.value?.buildings.find((b) => b.key === selectedKey.value) ?? null) : null,
);

const selectedBuildingMetrics = computed(() =>
  selectedBuilding.value ? metricsByKey.value.get(selectedBuilding.value.key) : undefined,
);

const selectedFloors = computed(() => {
  const bm = selectedBuildingMetrics.value;
  if (!bm?.floors?.length) return [];
  const sceneFloors = new Map(
    (scene.value?.floors ?? [])
      .filter((f) => f.building === selectedBuilding.value?.key)
      .map((f) => [f.floor, f]),
  );
  // 登录后优先使用受 RBAC 保护的真实点位名（来自 /api/compliance/coverage）。
  const authLabelMap = new Map(
    (coverage.value?.locations ?? []).map((loc) => [loc.locationId, loc.locationName]),
  );
  return [...bm.floors]
    .sort((a, b) => b.floor.localeCompare(a.floor, "zh-CN", { numeric: true }))
    .map((f) => {
      const sf = sceneFloors.get(f.floor);
      const sceneLabelMap = new Map((sf?.markers ?? []).map((m) => [m.locationId, m.label]));
      return {
        floor: f.floor,
        total: f.total,
        overdue: f.overdue,
        abnormal: f.abnormal,
        markers: f.markers.map((m, idx) => ({
          ...m,
          label:
            authLabelMap.get(m.locationId)
            || sceneLabelMap.get(m.locationId)
            || `${f.floor}-点位#${String(idx + 1).padStart(2, "0")}`,
        })),
      };
    });
});

const statusBars = computed(() => {
  const r = campusRisk.value;
  const max = Math.max(1, r.total);
  const rc = riskReport.value?.riskCounts;
  const normal = rc?.NORMAL ?? r.normal;
  const dueSoon = rc?.DUE_SOON ?? r.dueSoon;
  const overdue = (rc?.OVER ?? r.overdue) + (rc?.AGED ?? 0);
  const abnormal = r.abnormal;
  const denom = Math.max(1, normal + dueSoon + overdue + abnormal, max);
  return [
    { label: "在用正常", value: normal, pct: Math.round((normal / denom) * 100), color: "var(--c-ok)" },
    { label: "临期预警", value: dueSoon, pct: Math.round((dueSoon / denom) * 100), color: "var(--c-warn)" },
    { label: "超期超龄", value: overdue, pct: Math.round((overdue / denom) * 100), color: "var(--c-danger)" },
    { label: "维保异常", value: abnormal, pct: Math.round((abnormal / denom) * 100), color: "var(--c-outage)" },
  ];
});

const trendSvgPoints = computed(() => {
  const days = trends.value?.days ?? [];
  if (days.length < 2) return { line: "", area: "", latestRate: null as number | null };
  const rates = days.map((d) =>
    d.inspectionsDue > 0 ? Math.min(100, Math.round((d.inspectionsOnTime / d.inspectionsDue) * 100)) : 100,
  );
  const w = 220;
  const h = 56;
  const pts = rates.map((rate, i) => {
    const x = (i / (rates.length - 1)) * w;
    const y = h - (rate / 100) * (h - 8) - 4;
    return `${x.toFixed(1)},${y.toFixed(1)}`;
  });
  return {
    line: pts.join(" "),
    area: `0,${h} ${pts.join(" ")} ${w},${h}`,
    latestRate: rates[rates.length - 1] ?? null,
  };
});

async function refreshPublicData() {
  const turn = ++metricsTurn;
  const signal = controller?.signal;
  try {
    const [nextScene, nextMetrics] = await Promise.all([getScene(signal), getMetrics(signal)]);
    if (turn !== metricsTurn) return;
    scene.value = nextScene;
    metrics.value = nextMetrics;
    loadError.value = "";
    lastSyncLabel.value = new Date().toLocaleTimeString("zh-CN", { hour12: false });
  } catch (cause) {
    if (turn === metricsTurn && !signal?.aborted) {
      loadError.value = cause instanceof Error ? cause.message : "实时态势加载失败";
    }
  } finally {
    if (turn === metricsTurn) loading.value = false;
  }
}

async function refreshAuthData() {
  if (!isLoggedIn.value) {
    coverage.value = null;
    trends.value = null;
    riskReport.value = null;
    facilityBoard.value = null;
    maintenanceSummary.value = null;
    return;
  }
  const signal = controller?.signal;
  const [cov, tr, rr, fb, ms] = await Promise.all([
    getComplianceCoverage(signal),
    getComplianceTrends(30, signal),
    getComplianceRiskReport(signal),
    getFacilityBoard(signal),
    getMaintenanceSummary(signal),
  ]);
  if (signal?.aborted) return;
  coverage.value = cov;
  trends.value = tr;
  riskReport.value = rr;
  facilityBoard.value = fb;
  maintenanceSummary.value = ms;
}

async function refreshAll(triggerWave = false) {
  await Promise.all([refreshPublicData(), refreshAuthData()]);
  if (triggerWave) {
    syncWaveKey.value = selectedKey.value ?? "__all__";
    window.clearTimeout(waveTimer);
    waveTimer = window.setTimeout(() => {
      syncWaveKey.value = null;
    }, 1150);
  }
}

function sendPrompt(text: string) {
  const q = text.trim();
  if (!q) return;
  if (!isLoggedIn.value) {
    loginOpen.value = true;
    return;
  }
  rightMode.value = "agent";
  void runtime.send(q);
}

function submitCommand() {
  const q = commandText.value.trim();
  if (!q) return;
  commandText.value = "";
  sendPrompt(q);
}

async function handleLoginSuccess() {
  loginOpen.value = false;
  await runtime.bootstrap();
  await refreshAuthData();
}

async function handleLogout() {
  await logoutSession();
  runtime.clearSession();
  rightMode.value = "analytics";
  await refreshAuthData();
}

function markerTone(status: MarkerRiskStatus): string {
  if (status === "overdue" || status === "abnormal") return "danger";
  if (status === "dueSoon") return "warn";
  return "ok";
}

function ringOffset(percent: number): number {
  const circumference = 182;
  return Math.round(circumference * (1 - Math.max(0, Math.min(100, percent)) / 100));
}

watch(isLoggedIn, (logged) => {
  if (logged) void refreshAuthData();
});

onMounted(() => {
  applyTheme(theme.value);
  controller = new AbortController();
  void refreshPublicData();
  void runtime.bootstrap().then(() => {
    if (isLoggedIn.value) void refreshAuthData();
  });
  refreshTimer = window.setInterval(() => {
    void refreshAll(false);
  }, 60_000);
});

onBeforeUnmount(() => {
  controller?.abort();
  window.clearInterval(refreshTimer);
  window.clearTimeout(waveTimer);
});
</script>

<template>
  <div class="ioc-shell">
    <!-- 顶部栏：片区筛选 + 主标题 + 明暗开关与值守账号（无任何后台入口） -->
    <header class="ioc-topbar">
      <div class="top-left">
        <div class="seg-group" role="group" aria-label="片区筛选">
          <button type="button" :class="{ active: activeRegion === 'all' }" @click="activeRegion = 'all'">全园区</button>
          <button
            v-for="r in regions"
            :key="r"
            type="button"
            :class="{ active: activeRegion === r }"
            @click="activeRegion = r"
          >{{ r }}</button>
        </div>
        <span class="sync-chip" role="status">
          <i class="live-dot" :class="{ warn: Boolean(loadError) }" />
          <span>{{ loadError ? "同步受阻" : `同步 ${lastSyncLabel}` }}</span>
        </span>
      </div>

      <h1 class="top-title">消防器材全生命周期态势大屏</h1>

      <div class="top-right">
        <button
          type="button"
          class="top-btn"
          :aria-label="theme === 'dark' ? '切换浅色主题' : '切换深色主题'"
          @click="toggleTheme"
        >
          <svg v-if="theme === 'dark'" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <circle cx="12" cy="12" r="4" />
            <path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41" />
          </svg>
          <svg v-else width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z" />
          </svg>
          <span>{{ theme === "dark" ? "浅色" : "深色" }}</span>
        </button>

        <button
          type="button"
          class="top-btn"
          :class="{ active: rightMode === 'agent' }"
          @click="isLoggedIn ? (rightMode = rightMode === 'agent' ? 'analytics' : 'agent') : (loginOpen = true)"
        >
          {{ rightMode === "agent" ? "专题分析" : "智能助手" }}
        </button>

        <button v-if="!isLoggedIn" type="button" class="top-btn primary" @click="loginOpen = true">登录</button>
        <button v-else type="button" class="top-btn" title="点击退出登录" @click="handleLogout">
          {{ user?.username }} · 退出
        </button>
      </div>
    </header>

    <!-- 三栏对称主体（100vh 零滚动） -->
    <div class="ioc-grid">
      <!-- 左栏：核心双环 + 状态分布 + 30 天合规趋势 -->
      <aside class="side-col left-col">
        <section class="glass-panel">
          <div class="panel-title">全园运行概况</div>
          <div class="ring-pair">
            <button type="button" class="ring-item" @click="sendPrompt('分析当前全园可用台数与维保异常分布')">
              <div class="ring-box">
                <svg class="ring-svg" viewBox="0 0 72 72">
                  <circle class="ring-track" cx="36" cy="36" r="29" />
                  <circle class="ring-bar" cx="36" cy="36" r="29" stroke="var(--c-ok)" stroke-dasharray="182" :stroke-dashoffset="ringOffset(availabilityRate)" />
                </svg>
                <span class="ring-text">{{ availabilityRate }}%</span>
              </div>
              <span class="ring-label">在用可用率</span>
            </button>

            <button type="button" class="ring-item" @click="sendPrompt('列出今日待完成巡检待办的楼栋')">
              <div class="ring-box">
                <svg class="ring-svg" viewBox="0 0 72 72">
                  <circle class="ring-track" cx="36" cy="36" r="29" />
                  <circle class="ring-bar" cx="36" cy="36" r="29" stroke="var(--accent)" stroke-dasharray="182" :stroke-dashoffset="ringOffset(inspectionRate)" />
                </svg>
                <span class="ring-text">{{ inspectionRate }}%</span>
              </div>
              <span class="ring-label">今日巡检率</span>
            </button>
          </div>

          <div class="kpi-quad">
            <button type="button" class="kpi-cell" @click="sendPrompt('汇总当前超期器材分布并排序')">
              <strong class="t-danger">{{ campusRisk.overdue }}</strong>
              <span>超期器材</span>
            </button>
            <button type="button" class="kpi-cell" @click="sendPrompt('汇总当前临期器材清单')">
              <strong class="t-warn">{{ campusRisk.dueSoon }}</strong>
              <span>临期预警</span>
            </button>
            <button type="button" class="kpi-cell" @click="sendPrompt('汇总各点位配备缺口并给出补采建议')">
              <strong class="t-warn">{{ isLoggedIn ? totalGapCount : "—" }}</strong>
              <span>配备缺口</span>
            </button>
            <button type="button" class="kpi-cell" @click="sendPrompt('说明当前受设施停用影响的保护区域')">
              <strong class="t-outage">{{ metrics?.campus.unresolvedAreas ?? 0 }}</strong>
              <span>停用影响区</span>
            </button>
          </div>
        </section>

        <section class="glass-panel">
          <div class="panel-title">
            <span>已部署器材状态</span>
            <span class="panel-sub">已部署 {{ campusRisk.total }} 台</span>
          </div>
          <div class="bar-list">
            <div v-for="bar in statusBars" :key="bar.label" class="bar-item">
              <span class="bar-name">{{ bar.label }}</span>
              <div class="bar-track">
                <div class="bar-fill" :style="{ width: `${bar.pct}%`, background: bar.color }" />
              </div>
              <span class="bar-val">{{ bar.value }}</span>
            </div>
          </div>
        </section>

        <section class="glass-panel trend-panel">
          <div class="panel-title">
            <span>30 天巡检合规趋势</span>
            <span v-if="trendSvgPoints.latestRate !== null" class="panel-sub">{{ trendSvgPoints.latestRate }}%</span>
          </div>
          <svg v-if="trendSvgPoints.line" class="trend-svg" viewBox="0 0 220 56" preserveAspectRatio="none">
            <defs>
              <linearGradient id="trendFill" x1="0" y1="0" x2="0" y2="1">
                <stop offset="0%" stop-color="var(--accent)" stop-opacity="0.28" />
                <stop offset="100%" stop-color="var(--accent)" stop-opacity="0" />
              </linearGradient>
            </defs>
            <polygon :points="trendSvgPoints.area" fill="url(#trendFill)" />
            <polyline :points="trendSvgPoints.line" fill="none" stroke="var(--accent)" stroke-width="1.8" stroke-linejoin="round" />
          </svg>
          <p v-else class="panel-placeholder">{{ isLoggedIn ? "暂无历史快照" : "登录后查看 30 天趋势" }}</p>
        </section>
      </aside>

      <!-- 中央主舞台：4 图层切换 + 程序化 2D 矢量沙盘 + 2D 楼层剖面下钻 -->
      <main class="center-stage">
        <div class="layer-bar" role="tablist" aria-label="态势图层">
          <button type="button" :class="{ active: activeLayer === 'risk' }" @click="activeLayer = 'risk'">综合风险</button>
          <button type="button" :class="{ active: activeLayer === 'gap' }" @click="activeLayer = 'gap'">配备缺口</button>
          <button type="button" :class="{ active: activeLayer === 'outage' }" @click="activeLayer = 'outage'">设施停用</button>
          <button type="button" :class="{ active: activeLayer === 'inspection' }" @click="activeLayer = 'inspection'">今日巡检</button>
        </div>

        <div v-if="loading && !scene" class="stage-status">正在同步园区态势…</div>
        <div v-else-if="loadError && !scene" class="stage-status error">{{ loadError }}</div>
        <CampusVectorMap
          v-else-if="scene"
          :buildings="scene.buildings"
          :metrics-by-key="metricsByKey"
          :gap-by-building="gapByBuilding"
          :outage-by-building="outageByBuilding"
          :active-region="activeRegion"
          :layer="activeLayer"
          :selected-key="selectedKey"
          :sync-wave-key="syncWaveKey"
          @select="(k) => (selectedKey = k)"
        />

        <!-- 2D 楼层点位剖面浮层 -->
        <section v-if="selectedBuilding" class="floor-drawer" aria-label="楼层点位剖面">
          <header class="floor-head">
            <div>
              <strong>{{ selectedBuilding.label }}</strong>
              <span class="floor-meta">
                {{ selectedBuilding.region || "园区" }} · 设施系统 {{ selectedBuildingMetrics?.facilitySystems ?? 0 }} 套
              </span>
            </div>
            <div class="floor-actions">
              <button type="button" class="top-btn primary" @click="sendPrompt(`分析 ${selectedBuilding.label} 的合规风险与配备缺口`)">
                分析本楼
              </button>
              <button type="button" class="top-btn" @click="selectedKey = null">返回平面</button>
            </div>
          </header>

          <div class="floor-body">
            <div v-for="fl in selectedFloors" :key="fl.floor" class="floor-row">
              <div class="floor-tag">{{ fl.floor }}</div>
              <div class="floor-points">
                <button
                  v-for="pt in fl.markers"
                  :key="pt.locationId"
                  type="button"
                  class="point-pill"
                  :class="markerTone(pt.status)"
                  @click="sendPrompt(`核查 ${selectedBuilding.label} ${fl.floor} ${pt.label} 的器材状态`)"
                >
                  <i class="dot" :class="markerTone(pt.status)" />
                  <span>{{ pt.label }}</span>
                  <span class="pt-count">{{ pt.total }}台</span>
                </button>
              </div>
            </div>
            <p v-if="selectedFloors.length === 0" class="panel-placeholder">该楼栋暂无楼层点位数据</p>
          </div>
        </section>

        <!-- 底部居中悬浮指令条 -->
        <div class="command-dock">
          <template v-if="isLoggedIn">
            <div class="quick-chips">
              <button type="button" class="chip-btn" @click="sendPrompt('生成今日消防值班简报')">今日值班简报</button>
              <button type="button" class="chip-btn" @click="sendPrompt('分析当前高风险楼栋并给出优先处置顺序')">高风险楼栋分析</button>
              <button type="button" class="chip-btn" @click="sendPrompt('汇总点位配备缺口并帮我起草采购申请')">按缺口起草采购申请</button>
            </div>
            <form class="dock-form" @submit.prevent="submitCommand">
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                <polyline points="4 17 10 11 4 5" />
                <line x1="12" y1="19" x2="20" y2="19" />
              </svg>
              <input
                v-model="commandText"
                class="dock-input"
                placeholder="输入查询或受控业务指令…"
                :disabled="chatStore.isStreaming || chatStore.isResuming"
              />
              <button
                type="submit"
                class="dock-submit"
                :disabled="!commandText.trim() || chatStore.isStreaming || chatStore.isResuming"
              >执行</button>
            </form>
          </template>
          <div v-else class="dock-form guest-bar">
            <span class="guest-text">公开大厅模式 · 登录后启用智能助手与细粒度专题分析</span>
            <button type="button" class="dock-submit" @click="loginOpen = true">登录</button>
          </div>
        </div>
      </main>

      <!-- 右栏：常态专题分析 ↔ 智能体推演双态复用 -->
      <aside class="side-col right-col">
        <div v-if="rightMode === 'agent' && isLoggedIn" class="glass-panel full-height no-pad">
          <AgentCopilotDrawer
            :runtime="runtime"
            @close="rightMode = 'analytics'"
            @data-mutated="refreshAll(true)"
          />
        </div>

        <template v-else>
          <section class="glass-panel">
            <div class="panel-title">
              <span>点位配备缺口排行</span>
              <span class="panel-sub">Top 5</span>
            </div>
            <div v-if="topGapLocations.length > 0" class="list-stack">
              <button
                v-for="loc in topGapLocations"
                :key="loc.locationId"
                type="button"
                class="list-row"
                @click="sendPrompt(`针对 ${loc.building} ${loc.floor} ${loc.locationName}（缺口 ${loc.gapCount} 台）起草采购申请`)"
              >
                <div class="row-main">
                  <strong>{{ loc.building }} · {{ loc.locationName }}</strong>
                  <span>应配 {{ loc.requiredCount }} / 可用 {{ loc.availableCount }}</span>
                </div>
                <span class="row-badge danger">-{{ loc.gapCount }}</span>
              </button>
            </div>
            <p v-else class="panel-placeholder">{{ isLoggedIn ? "当前无配备缺口" : "登录后展示配备缺口排行" }}</p>
          </section>

          <section class="glass-panel">
            <div class="panel-title">
              <span>设施停用与保护区域影响</span>
              <span class="panel-sub">{{ metrics?.campus.unresolvedAreas ?? 0 }} 区域</span>
            </div>
            <div v-if="activeOutageAreas.length > 0" class="list-stack">
              <button
                v-for="area in activeOutageAreas"
                :key="area.areaId"
                type="button"
                class="list-row"
                @click="selectedKey = area.building"
              >
                <div class="row-main">
                  <strong>{{ area.building }} {{ area.floor }} · {{ area.areaName }}</strong>
                  <span>{{ area.sources[0]?.summary || `${area.openCount} 项影响来源` }}</span>
                </div>
                <span class="row-badge outage">停用</span>
              </button>
            </div>
            <p v-else class="panel-placeholder">
              {{ isLoggedIn ? "当前无未恢复的设施停用影响" : `当前 ${metrics?.campus.unresolvedAreas ?? 0} 个受影响保护区域` }}
            </p>
          </section>

          <section class="glass-panel">
            <div class="panel-title">
              <span>重点关注楼栋</span>
              <span v-if="maintenanceSummary" class="panel-sub">维保 {{ maintenanceSummary.recordCount }} 次</span>
            </div>
            <div class="list-stack">
              <button
                v-for="b in topRiskBuildings"
                :key="b.key"
                type="button"
                class="list-row"
                @click="selectedKey = b.key"
              >
                <div class="row-main">
                  <strong>{{ b.label }}</strong>
                  <span>超期 {{ b.overdue }} · 临期 {{ b.dueSoon }} · 异常 {{ b.abnormal }}</span>
                </div>
                <span class="row-badge" :class="b.overdue + b.abnormal > 0 ? 'danger' : b.dueSoon > 0 ? 'warn' : 'ok'">
                  {{ b.overdue + b.abnormal > 0 ? "高风险" : b.dueSoon > 0 ? "关注" : "正常" }}
                </span>
              </button>
            </div>
          </section>
        </template>
      </aside>
    </div>

    <LoginModal :open="loginOpen" @close="loginOpen = false" @success="handleLoginSuccess" />
  </div>
</template>
