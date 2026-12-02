<script setup lang="ts">
import { onBeforeUnmount, ref } from "vue";
import { getReportText } from "../api/chat";
import { reportDownloadUrl, type ReportArtifact, type Visualization } from "../chat/artifacts";
import MarkdownContent from "./MarkdownContent.vue";

const props = defineProps<{ visualization?: Visualization; report?: ReportArtifact; userId?: string }>();
const chartOpen = ref(false);
const reportOpen = ref(false);
const reportText = ref<string | null>(null);
const reportError = ref("");
const loadingReport = ref(false);
let controller: AbortController | undefined;

onBeforeUnmount(() => controller?.abort());

async function toggleReport() {
  reportOpen.value = !reportOpen.value;
  if (!reportOpen.value || reportText.value !== null || loadingReport.value || !props.report || !props.userId) return;
  const pending = new AbortController();
  controller = pending;
  loadingReport.value = true;
  reportError.value = "";
  try {
    reportText.value = await getReportText(props.report, props.userId, pending.signal);
  } catch {
    if (!pending.signal.aborted) reportError.value = "报告预览暂不可用，关闭后可重新打开。";
  } finally {
    loadingReport.value = false;
    controller = undefined;
  }
}
</script>

<template>
  <img v-if="visualization?.kind === 'image'" class="visualization" :src="visualization.src" alt="分析图表" loading="lazy" />
  <div v-if="visualization?.kind === 'link' || (report && userId)" class="artifact-actions">
    <template v-if="visualization?.kind === 'link'">
      <button class="action" type="button" :aria-expanded="chartOpen" @click="chartOpen = !chartOpen">
        {{ chartOpen ? '收起图表' : '预览图表' }}
      </button>
      <a class="action open-chart" :href="visualization.src" target="_blank" rel="noopener noreferrer">新标签打开</a>
      <a class="action" :href="visualization.downloadSrc">下载 HTML</a>
      <a v-if="visualization.pngSrc" class="action" :href="visualization.pngSrc">导出 PNG</a>
    </template>
    <template v-if="report && userId">
      <button class="action" type="button" :aria-expanded="reportOpen" @click="toggleReport">
        {{ reportOpen ? '收起报告' : '预览报告' }}
      </button>
      <a class="action" :href="reportDownloadUrl(report, userId)" :title="report.label">下载 .md</a>
    </template>
  </div>
  <iframe
    v-if="chartOpen && visualization?.kind === 'link'"
    :src="visualization.src"
    class="chart-preview"
    title="分析图表预览"
    sandbox="allow-scripts"
    referrerpolicy="no-referrer"
  ></iframe>
  <section v-if="reportOpen" class="report-preview" aria-label="报告预览">
    <p v-if="loadingReport" role="status">正在加载报告…</p>
    <p v-else-if="reportError" role="alert">{{ reportError }}</p>
    <MarkdownContent v-else-if="reportText" :content="reportText" />
    <p v-else>报告没有正文。</p>
  </section>
</template>

<style scoped>
.artifact-actions { margin-top: 10px; display: flex; flex-wrap: wrap; gap: 8px; }
.action { display: inline-flex; padding: 5px 10px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); color: var(--color-ink-2); background: var(--color-surface); font: inherit; font-size: var(--text-sm); text-decoration: none; cursor: pointer; }
.action:hover { border-color: var(--color-brand); color: var(--color-brand); }
.visualization { display: block; max-width: 100%; height: auto; margin-top: 10px; }
.chart-preview, .report-preview { display: block; width: 100%; margin-top: 10px; border: 1px solid var(--color-line); border-radius: var(--radius-sm); background: var(--color-surface); }
.chart-preview { height: 390px; }
.report-preview { padding: 12px 14px; }
.report-preview > p { margin: 0; font-size: var(--text-sm); }
</style>
