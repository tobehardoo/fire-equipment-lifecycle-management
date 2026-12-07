<script setup lang="ts">
import { ref, watch } from "vue";
import type { EquipmentDetail } from "../api/equipment";
import { fetchDetail } from "../api/equipment";
import { LIFECYCLE_STATUS_LABELS } from "@shared/src/risk";
import RiskBadge from "./RiskBadge.vue";
import { REMEDIATION_EVENT_LABELS } from "../api/remediation";

const props = defineProps<{ open: boolean; itemId: number | null }>();
const emit = defineEmits<{ (event: "update:open", value: boolean): void }>();
const adminBase = import.meta.env.BASE_URL;

const detail = ref<EquipmentDetail | null>(null);
const loading = ref(false);
const error = ref("");

const EVENT_LABELS: Record<string, string> = {
  CREATED: "生成器材",
  INBOUND: "入库",
  ENABLED: "启用",
  TRANSFERRED: "调拨",
  MAINTENANCE_STARTED: "送维保",
  MAINTAINED: "维保完成",
  INSPECTED: "巡检",
  PENDING_SCRAP: "标记待报废",
  SCRAPPED: "报废",
  ...REMEDIATION_EVENT_LABELS,
};

function statusText(code: number | null | undefined) {
  return code == null ? "—" : (LIFECYCLE_STATUS_LABELS[code] ?? String(code));
}

function timeText(value: string | null | undefined) {
  if (!value) return "—";
  return value.replace("T", " ").slice(0, 16);
}

const DETAIL_KEY_LABELS: Record<string, string> = {
  orderNumber: "采购单号",
  modelCode: "型号编码",
  locationCode: "点位编码",
  applicant: "申请人",
  reason: "理由",
  recordId: "记录编号",
  inspectionId: "巡检记录编号",
  anomalyDesc: "异常说明",
  disposition: "处置方式",
  assigneeId: "责任人编号",
  dueDate: "完成期限",
  note: "说明",
  passed: "复验通过",
};

/** 履历 detail 是后端存的 JSON 快照，直接铺在界面上不好读，拆成"键: 值"。 */
function detailLines(detail: string | null | undefined): string[] {
  if (!detail) return [];
  const text = detail.trim();
  if (!text.startsWith("{")) return [text];
  try {
    return Object.entries(JSON.parse(text) as Record<string, unknown>).map(
      ([key, value]) => `${DETAIL_KEY_LABELS[key] ?? key}: ${String(value)}`,
    );
  } catch {
    return [text];
  }
}

async function load(id: number) {
  loading.value = true;
  error.value = "";
  try {
    detail.value = await fetchDetail(id);
  } catch (cause) {
    detail.value = null;
    error.value = cause instanceof Error ? cause.message : "加载详情失败";
  } finally {
    loading.value = false;
  }
}

// 抽屉每次打开都重新取：履历会因处置动作而变，缓存反而会显示过期状态
watch(
  () => [props.open, props.itemId] as const,
  ([open, id]) => {
    if (open && id != null) load(id);
    if (!open) detail.value = null;
  },
  { immediate: true },
);
</script>

<template>
  <a-drawer
    :open="open"
    :width="480"
    :closable="false"
    :header-style="{ display: 'none' }"
    :body-style="{ padding: '24px' }"
    @close="emit('update:open', false)"
  >
    <div v-if="loading" class="state">加载中…</div>
    <div v-else-if="error" class="state error">{{ error }}</div>

    <div v-else-if="detail" class="body">
      <header class="head">
        <div>
          <h2 class="no num">{{ detail.item.equipmentNo }}</h2>
          <p class="model">{{ detail.model?.name ?? detail.item.modelName ?? "—" }}</p>
        </div>
        <RiskBadge :risk="detail.item.riskLevel" />
      </header>

      <p v-if="detail.item.inspectionHold" class="held-status">巡检异常停用</p>
      <a class="label-link" :href="`${adminBase}mobile-inspection?equipmentNo=${encodeURIComponent(detail.item.equipmentNo)}`">
        扫码巡检与器材标签
      </a>
      <dl class="facts">
        <div><dt>点位</dt><dd>{{ detail.item.locationName ?? "未绑定点位" }}</dd></div>
        <div><dt>阶段</dt><dd>{{ statusText(detail.item.status) }}</dd></div>
        <div><dt>下次检验</dt><dd class="num">{{ detail.item.nextInspectionAt ?? "—" }}</dd></div>
        <div><dt>下次维保</dt><dd class="num">{{ detail.item.nextMaintenanceAt ?? "—" }}</dd></div>
        <div><dt>生产日期</dt><dd class="num">{{ detail.item.producedAt ?? "未登记" }}</dd></div>
        <div><dt>报废期限</dt><dd class="num">{{ detail.item.expireAt ?? "待确认" }}</dd></div>
        <div>
          <dt>剩余天数</dt>
          <dd class="num">
            {{ detail.item.daysToDue == null ? "—" : detail.item.daysToDue > 0 ? `${detail.item.daysToDue} 天` : `已超 ${-detail.item.daysToDue} 天` }}
          </dd>
        </div>
      </dl>

      <h3 class="section">履历</h3>
      <ol v-if="detail.events?.length" class="timeline">
        <li v-for="event in detail.events" :key="event.id">
          <span class="dot"></span>
          <div class="event">
            <div class="event-head">
              <span class="event-name">{{ EVENT_LABELS[event.eventType] ?? event.eventType }}</span>
              <span class="event-time num">{{ timeText(event.occurredAt) }}</span>
            </div>
            <div class="event-meta">
              {{ statusText(event.fromStatus) }} → {{ statusText(event.toStatus) }}
            </div>
            <div v-if="event.detail" class="event-detail">
              <div v-for="line in detailLines(event.detail)" :key="line">{{ line }}</div>
            </div>
            <a v-if="event.relatedType === 'INSPECTION_REMEDIATION' && event.relatedId"
              :href="`${adminBase}inspection-workbench?stage=remediation&caseId=${event.relatedId}`">
              查看整改记录
            </a>
          </div>
        </li>
      </ol>
      <p v-else class="empty">暂无履历</p>
    </div>
  </a-drawer>
</template>

<style scoped>
.state {
  padding: var(--space-6) 0;
  color: var(--color-ink-4);
  font-size: var(--text-base);
}
.state.error {
  color: var(--risk-over);
}
.head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
  margin-bottom: var(--space-5);
}
.no {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  color: var(--color-ink-1);
}
.model {
  margin: 4px 0 0;
  font-size: var(--text-sm);
  color: var(--color-ink-3);
}
.facts {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--space-3) var(--space-4);
  margin: 0 0 var(--space-6);
  padding: var(--space-4) 0;
  border-top: 1px solid var(--color-line);
  border-bottom: 1px solid var(--color-line);
}
.held-status {
  color: var(--risk-over);
  font-size: var(--text-sm);
}
.label-link {
  display: inline-block;
  margin-bottom: var(--space-3);
  color: var(--color-brand);
}
.facts dt {
  font-size: var(--text-xs);
  color: var(--color-ink-4);
}
.facts dd {
  margin: 3px 0 0;
  font-size: var(--text-base);
  color: var(--color-ink-2);
}
.section {
  margin: 0 0 var(--space-3);
  font-size: var(--text-sm);
  font-weight: 600;
  color: var(--color-ink-2);
}
.timeline {
  margin: 0;
  padding: 0;
  list-style: none;
}
.timeline li {
  position: relative;
  display: flex;
  gap: var(--space-3);
  padding-bottom: var(--space-4);
}
.timeline li::before {
  content: "";
  position: absolute;
  left: 3px;
  top: 6px;
  bottom: 0;
  width: 1px;
  background: var(--color-line);
}
.timeline li:last-child::before {
  display: none;
}
.dot {
  width: 7px;
  height: 7px;
  margin-top: 6px;
  flex-shrink: 0;
  border-radius: 999px;
  background: var(--color-brand);
}
.event-head {
  display: flex;
  align-items: baseline;
  gap: var(--space-3);
}
.event-name {
  font-size: var(--text-base);
  color: var(--color-ink-2);
}
.event-time {
  color: var(--color-ink-4);
}
.event-meta {
  margin-top: 2px;
  font-size: var(--text-xs);
  color: var(--color-ink-4);
}
.event-detail {
  margin-top: 4px;
  font-size: var(--text-sm);
  color: var(--color-ink-3);
}
.empty {
  margin: 0;
  font-size: var(--text-sm);
  color: var(--color-ink-4);
}
</style>
