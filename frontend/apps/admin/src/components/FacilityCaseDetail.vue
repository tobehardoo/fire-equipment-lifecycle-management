<script setup lang="ts">
import { computed } from "vue";
import { facilityApprovalLabels, facilityAttachmentUrl, facilityCaseKindLabels, facilityCaseSourceLabels,
  facilityCaseStatusLabels, facilityEvidenceUrl, facilityImpactLabels, facilityTime,
  type FacilityCaseDetails } from "../api/facilityOperations";
import FacilityCaseActions from "./FacilityCaseActions.vue";

const props = defineProps<{ detail: FacilityCaseDetails }>();
const emit = defineEmits<{ updated: [detail: FacilityCaseDetails]; busy: [value: boolean]; dismiss: [] }>();
const record = computed(() => props.detail.summary);
const effective = computed(() => props.detail.versions.find((version) =>
  version.status === "APPROVED" && (record.value.kind === "FAULT" || version.executedAt)));
const displayedPlan = computed(() => effective.value ??
  props.detail.versions.find((version) => version.version === record.value.latestVersion));
const timeline = computed(() => {
  const impactById = new Map(props.detail.impacts.map((impact) => [impact.id, impact]));
  return props.detail.events.map((event) => ({
    ...event,
    impacts: (event.detail?.impactIds ?? []).flatMap((id) => {
      const impact = impactById.get(id);
      return impact ? [impact] : [];
    }),
    attachments: props.detail.attachments.filter((attachment) => attachment.eventId === event.id),
  }));
});

const eventNames: Record<string, string> = {
  REPORTED: "提交上报", FAULT_REPORTED: "上报故障", SIMULATION_REPLAYED: "重放模拟事件", PLAN_CREATED: "发起计划停用",
  VERIFIED: "核实影响范围", IMPACT_VERIFIED: "核实影响范围", PLAN_SUBMITTED: "提交停用方案", PLAN_APPROVED: "批准停用方案",
  PLAN_REJECTED: "驳回停用方案", PLAN_EXECUTED: "确认实际停用", PLAN_CANCELLED: "取消停用",
  REINSPECTION_PASSED: "提交复验通过记录", REINSPECTION_FAILED: "提交复验未通过记录",
  IMPACT_RESTORED: "确认恢复", CASE_CLOSED: "结案归档",
};
</script>

<template>
  <article class="facility-pane" aria-label="设施事件详情">
    <header class="facility-heading">
      <div>
        <div class="facility-inline">
          <span class="facility-badge" :data-tone="record.openImpactCount ? 'risk' : record.status === 'CLOSED' ? 'ok' : 'warn'">{{ facilityCaseStatusLabels[record.status] }}</span>
          <span class="facility-code">事件 {{ record.id }}</span>
        </div>
        <h2>{{ record.summary }}</h2>
        <p class="facility-muted">{{ record.building }} · {{ record.facilityName }} · {{ facilityCaseKindLabels[record.kind] }} · {{ facilityCaseSourceLabels[record.source] }}</p>
      </div>
      <button type="button" class="facility-button" @click="emit('dismiss')">关闭详情</button>
    </header>

    <div class="facility-body facility-case-body">
      <dl class="facility-case-facts">
        <div><dt>现场影响</dt><dd :data-risk="record.openImpactCount > 0">{{ record.openImpactCount }} 项未解除</dd></div>
        <div><dt>停用审批</dt><dd>{{ facilityApprovalLabels[record.approvalStatus] }}<template v-if="record.latestVersion"> · 版本 {{ record.latestVersion }}</template></dd></div>
        <div><dt>{{ effective ? '当前处置责任人' : '拟处置责任人' }}</dt><dd>{{ displayedPlan?.assigneeName || '待分派' }}</dd></div>
        <div><dt>处置期限</dt><dd>{{ facilityTime(displayedPlan?.dueAt) }}</dd></div>
        <div><dt>上报人</dt><dd>{{ record.reporterName || '—' }}</dd></div>
        <div><dt>上报时间</dt><dd>{{ facilityTime(record.reportedAt) }}</dd></div>
        <div><dt>故障发生</dt><dd>{{ facilityTime(record.occurredAt) }}</dd></div>
        <div><dt>现场核实</dt><dd>{{ facilityTime(record.verifiedAt) }}</dd></div>
        <div><dt>{{ record.kind === 'FAULT' ? '实际影响开始' : '实际停用' }}</dt><dd>{{ facilityTime(record.actualStartedAt) }}</dd></div>
        <div v-if="displayedPlan?.windowStart"><dt>预计时间窗</dt><dd>{{ facilityTime(displayedPlan.windowStart) }} 至 {{ facilityTime(displayedPlan.windowEnd) }}</dd></div>
        <div v-if="displayedPlan?.measures" class="facility-fact-wide"><dt>临时措施</dt><dd>{{ displayedPlan.measures }}</dd></div>
      </dl>

      <section class="facility-stack" aria-label="影响来源记录">
        <h3>影响来源</h3>
        <p v-if="!detail.impacts.length" class="facility-muted">当前没有已核实的影响来源。</p>
        <div v-else class="facility-table-wrap">
          <table class="facility-table">
            <thead><tr><th scope="col">回路</th><th scope="col">保护区域</th><th scope="col">复验与恢复</th><th scope="col">覆盖依据</th></tr></thead>
            <tbody><tr v-for="impact in detail.impacts" :key="impact.id">
              <td><span class="facility-code">{{ impact.circuitCode }}</span><br />{{ impact.circuitName }}</td>
              <td>{{ impact.areaName }}<br /><span class="facility-muted">{{ impact.floor || '—' }}</span></td>
              <td><span class="facility-badge" :data-tone="impact.status === 'RESTORED' ? 'ok' : 'risk'">{{ facilityImpactLabels[impact.status] }}</span>
                <p v-if="impact.restoredAt" class="facility-muted">{{ facilityTime(impact.restoredAt) }}</p></td>
              <td class="facility-code">版本 {{ impact.coverageVersion }}</td>
            </tr></tbody>
          </table>
        </div>
      </section>

      <FacilityCaseActions :detail="detail" @updated="emit('updated', $event)" @busy="emit('busy', $event)" />

      <section v-if="detail.versions.length" class="facility-stack" aria-label="停用方案版本">
        <h3>停用方案版本</h3>
        <details v-for="version in detail.versions" :key="version.version" class="facility-version">
          <summary><span class="facility-code">版本 {{ version.version }}</span> <span class="facility-badge" :data-tone="version.status === 'APPROVED' ? 'ok' : 'warn'">{{ facilityApprovalLabels[version.status] }}</span> <span class="facility-muted">{{ facilityTime(version.submittedAt) }}</span></summary>
          <div class="facility-stack">
            <p v-if="version.windowStart">时间窗 {{ facilityTime(version.windowStart) }} 至 {{ facilityTime(version.windowEnd) }}</p>
            <p>责任人 {{ version.assigneeName || '—' }} · 处置期限 {{ facilityTime(version.dueAt) }}</p>
            <p v-if="version.measures">临时措施 {{ version.measures }}</p>
            <p v-if="version.approvedAt">审批时间 {{ facilityTime(version.approvedAt) }}</p>
            <p v-if="version.executedAt">实际执行 {{ facilityTime(version.executedAt) }}</p>
            <p v-if="version.decisionNote">审批说明 {{ version.decisionNote }}</p>
            <ul v-if="version.impacts.length" class="facility-version-scope">
              <li v-for="pair in version.impacts" :key="`${pair.circuitId}:${pair.areaId}`"><span class="facility-code">{{ pair.circuitCode }}</span> · {{ pair.areaName }} · 覆盖版本 {{ pair.coverageVersion }}</li>
            </ul>
          </div>
        </details>
      </section>

      <section class="facility-stack" aria-label="事件履历">
        <h3>事件履历</h3>
        <p v-if="!detail.events.length" class="facility-muted">暂无事件记录。</p>
        <ol v-else class="facility-timeline">
          <li v-for="event in timeline" :key="event.id">
            <p><strong>{{ eventNames[event.type] ?? event.type }}</strong><span class="facility-muted"> · {{ event.actorName || '—' }}</span></p>
            <p v-if="event.note" class="facility-timeline-note">{{ event.note }}</p>
            <time :datetime="event.occurredAt" class="facility-code">{{ facilityTime(event.occurredAt) }}</time>
            <ul v-if="event.impacts.length" class="facility-attachments" aria-label="适用回路和保护区域">
              <li v-for="impact in event.impacts" :key="impact.id"><span class="facility-code">{{ impact.circuitCode }}</span> · {{ impact.areaName }}</li>
            </ul>
            <ul v-if="event.attachments.length" class="facility-attachments">
              <li v-for="attachment in event.attachments" :key="attachment.id">
                <a :href="facilityAttachmentUrl(record.id, attachment.id)" :download="attachment.name">{{ attachment.name }}</a>
              </li>
            </ul>
          </li>
        </ol>
      </section>

      <section v-if="detail.evidence" class="facility-archive facility-heading" aria-label="结案证据包">
        <div><h3>结案证据包</h3><p class="facility-muted">{{ facilityTime(detail.evidence.closedAt) }} · {{ detail.evidence.closedByName || '—' }}</p></div>
        <a :href="facilityEvidenceUrl(record.id)" class="facility-button is-primary" download>下载证据包</a>
      </section>
    </div>
  </article>
</template>

<style scoped>
.facility-case-body { display: grid; gap: var(--space-6); }
.facility-case-facts { display: grid; grid-template-columns: repeat(auto-fit, minmax(126px, 1fr)); gap: var(--space-3); margin: 0; }
.facility-case-facts > div { padding: var(--space-2); border-inline-start: 2px solid var(--color-line-strong); }
.facility-case-facts dt { font-size: var(--text-sm); color: var(--facility-muted); }
.facility-case-facts dd { margin: var(--space-1) 0 0; overflow-wrap: anywhere; }
.facility-case-facts dd[data-risk="true"] { color: var(--facility-danger); font-weight: 700; }
.facility-fact-wide { grid-column: 1 / -1; white-space: pre-wrap; }
.facility-version { padding: var(--space-2) var(--space-3); border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); }
.facility-version summary { cursor: pointer; }
.facility-version > div { padding: var(--space-3) 0 var(--space-1); }
.facility-version-scope, .facility-attachments { padding-inline-start: var(--space-5); margin: 0; }
.facility-timeline { margin: 0; padding-inline-start: var(--space-3); list-style: none; }
.facility-timeline > li { position: relative; padding: 0 0 var(--space-4) var(--space-4); border-inline-start: 1px solid var(--color-line-strong); }
.facility-timeline > li::before { position: absolute; content: ""; inset-inline-start: -4px; top: 6px; height: 7px; width: 7px; background: var(--facility-accent); border-radius: 50%; }
.facility-timeline > li:last-child { padding-bottom: 0; }
.facility-timeline-note { white-space: pre-wrap; overflow-wrap: anywhere; }
.facility-archive { border: 1px solid var(--color-brand-line); background: var(--color-brand-soft); padding: var(--space-4); border-radius: var(--radius-sm); }
</style>
