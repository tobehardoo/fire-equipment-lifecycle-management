<script setup lang="ts">
import { computed, defineAsyncComponent } from "vue";
import { useRoute, useRouter } from "vue-router";
import DashboardView from "./DashboardView.vue";

type OverviewTab = "overview" | "coverage" | "trends";

const CoverageView = defineAsyncComponent(() => import("./CoverageView.vue"));
const ComplianceTrendsView = defineAsyncComponent(() => import("./ComplianceTrendsView.vue"));

const route = useRoute();
const router = useRouter();

const activeTab = computed<OverviewTab>(() => {
  const value = route.query.tab;
  if (value === "coverage" || value === "trends") return value;
  return "overview";
});

function switchTab(next: string | number) {
  const key = next === "coverage" || next === "trends" ? next : "overview";
  const query = { ...route.query };
  if (key === "overview") delete query.tab;
  else query.tab = key;
  void router.replace({ path: "/dashboard", query });
}
</script>

<template>
  <div class="overview-dashboard">
    <a-tabs
      :active-key="activeTab"
      type="card"
      class="overview-tabs"
      @change="switchTab"
    >
      <a-tab-pane key="overview" tab="合规总览">
        <DashboardView v-if="activeTab === 'overview'" />
      </a-tab-pane>
      <a-tab-pane key="coverage" tab="点位配备">
        <CoverageView v-if="activeTab === 'coverage'" />
      </a-tab-pane>
      <a-tab-pane key="trends" tab="合规趋势">
        <ComplianceTrendsView v-if="activeTab === 'trends'" />
      </a-tab-pane>
    </a-tabs>
  </div>
</template>

<style scoped>
.overview-dashboard {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}

.overview-tabs :deep(.ant-tabs-nav) {
  margin-bottom: var(--space-4);
}
</style>
