<script setup lang="ts">
import { computed, reactive, ref } from "vue";
import { useAuthStore } from "../stores/auth";
import type { Permission } from "@shared/src/role";
import type { FacilityCoverage } from "../api/facilities";
import { facilityImpactLabels, facilityTime, getFacilityAssignees, submitFacilityCaseAction,
  type FacilityAssignee, type FacilityCaseAction, type FacilityCaseDetails } from "../api/facilityOperations";

const props = defineProps<{ detail: FacilityCaseDetails }>();
const emit = defineEmits<{ updated: [detail: FacilityCaseDetails]; busy: [value: boolean] }>();
const auth = useAuthStore();
const active = ref<FacilityCaseAction | null>(null);
const selectedPairs = ref<string[]>([]);
const selectedImpacts = ref<number[]>([]);
const attachment = ref<File | null>(null);
const assignees = ref<FacilityAssignee[]>([]);
const loadingAssignees = ref(false);
const saving = ref(false);
const error = ref("");
const success = ref("");
let assigneeRequest = 0;
const draft = reactive({ note: "", approved: null as boolean | null, passed: null as boolean | null,
  windowStart: "", windowEnd: "", dueAt: "", measures: "", assigneeId: null as number | null, confirmed: false });

const actionLabels: Record<FacilityCaseAction, string> = {
  VERIFY: "核实影响范围", PLAN: "提交处置方案", APPROVE: "审批停用方案", EXECUTE: "确认实际停用",
  CANCEL: "取消停用", WORK: "提交复验记录", RESTORE: "确认恢复", CLOSE: "结案归档",
};
const actionPermissions: Record<FacilityCaseAction, Permission> = {
  VERIFY: "facility.verify", PLAN: "facility.plan", APPROVE: "facility.approve", EXECUTE: "facility.execute",
  CANCEL: "facility.execute", WORK: "facility.work", RESTORE: "facility.restore", CLOSE: "facility.close",
};
const available = computed(() => (Object.keys(actionLabels) as FacilityCaseAction[]).filter((action) =>
  props.detail.allowedActions.includes(action) && auth.allow(actionPermissions[action])));
const newest = computed(() => props.detail.versions.find((version) => version.version === props.detail.summary.latestVersion));
const planningWindow = computed(() => active.value === "PLAN" && props.detail.summary.kind === "PLANNED");
const pairChoices = computed<FacilityCoverage[]>(() => active.value === "PLAN" && props.detail.summary.kind === "FAULT"
  ? props.detail.impacts : props.detail.candidates);
const impactChoices = computed(() => props.detail.impacts.filter((impact) => active.value === "RESTORE"
  ? impact.status === "REINSPECTION_PASSED" && impact.testedBy !== auth.user?.businessUserId
  : impact.status !== "RESTORED"));

function pairKey(pair: FacilityCoverage) { return `${pair.circuitId}:${pair.areaId}`; }

async function begin(action: FacilityCaseAction) {
  if (saving.value || !available.value.includes(action)) return;
  const token = ++assigneeRequest;
  active.value = action;
  error.value = "";
  success.value = "";
  attachment.value = null;
  selectedImpacts.value = [];
  assignees.value = [];
  const previous = newest.value;
  const previousKeys = new Set((previous?.impacts ?? props.detail.impacts).map(pairKey));
  selectedPairs.value = action === "PLAN" ? pairChoices.value.map(pairKey).filter((key) => previousKeys.has(key)) : [];
  Object.assign(draft, {
    note: "", approved: null, passed: null, confirmed: false,
    windowStart: previous?.windowStart?.slice(0, 16) ?? "", windowEnd: previous?.windowEnd?.slice(0, 16) ?? "",
    dueAt: previous?.dueAt?.slice(0, 16) ?? props.detail.summary.dueAt?.slice(0, 16) ?? "",
    measures: previous?.measures ?? "", assigneeId: previous?.assigneeId ?? props.detail.summary.assigneeId ?? null,
  });
  loadingAssignees.value = action === "PLAN";
  if (action !== "PLAN") return;
  try {
    const people = await getFacilityAssignees(props.detail.summary.facilityId);
    if (token !== assigneeRequest) return;
    assignees.value = people;
    if (!people.some((person) => person.id === draft.assigneeId)) draft.assigneeId = null;
  } catch (cause) {
    if (token === assigneeRequest) error.value = String((cause as Error).message ?? cause);
  } finally {
    if (token === assigneeRequest) loadingAssignees.value = false;
  }
}

function dismiss() {
  active.value = null;
  assigneeRequest++;
  loadingAssignees.value = false;
}

function selectedCoverage() {
  return pairChoices.value.filter((pair) => selectedPairs.value.includes(pairKey(pair)))
    .map(({ circuitId, areaId, coverageVersion }) => ({ circuitId, areaId, coverageVersion }));
}

function selectAttachment(event: Event) {
  attachment.value = (event.target as HTMLInputElement).files?.[0] ?? null;
}

function attachmentData(file: File) {
  return new Promise<{ attachmentBase64: string; attachmentName: string; contentType: string }>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => {
      const encoded = typeof reader.result === "string" ? reader.result.split(",", 2)[1] : undefined;
      if (encoded) resolve({ attachmentBase64: encoded, attachmentName: file.name, contentType: file.type });
      else reject(new Error("无法读取附件内容"));
    };
    reader.onerror = () => reject(new Error("无法读取附件内容"));
    reader.readAsDataURL(file);
  });
}

async function buildPayload(action: FacilityCaseAction) {
  const note = draft.note.trim() || null;
  if (action === "VERIFY" || action === "PLAN") {
    const impacts = selectedCoverage();
    if (!impacts.length) throw new Error("请选择至少一项回路和保护区域的对应关系。");
    if (action === "VERIFY") return { impacts, note };
    if (!draft.assigneeId || !draft.measures.trim() || !draft.dueAt) throw new Error("请填写处置责任人、临时措施和处置期限。");
    if (planningWindow.value && (!draft.windowStart || !draft.windowEnd || draft.windowStart >= draft.windowEnd)) {
      throw new Error("请填写有效的计划时间窗。");
    }
    return { impacts, windowStart: draft.windowStart || null, windowEnd: draft.windowEnd || null,
      assigneeId: draft.assigneeId, measures: draft.measures.trim(), dueAt: draft.dueAt, note };
  }
  if (action === "APPROVE") {
    if (draft.approved === null) throw new Error("请选择审批结论。");
    if (!draft.approved && !note) throw new Error("请填写驳回原因。");
    return { version: props.detail.summary.latestVersion, approved: draft.approved, note };
  }
  if (action === "EXECUTE" || action === "CANCEL" || action === "CLOSE") {
    if (!draft.confirmed) throw new Error("请先确认本次操作。");
    if (action === "CANCEL" && !note) throw new Error("请填写取消原因。");
    return action === "EXECUTE" ? { version: props.detail.summary.latestVersion, note } : { note };
  }
  const impactIds = impactChoices.value.filter((impact) => selectedImpacts.value.includes(impact.id)).map((impact) => impact.id);
  if (!impactIds.length) throw new Error("请选择要处理的影响来源。");
  if (action === "RESTORE") return { impactIds, note };
  if (draft.passed === null || !note) throw new Error("请填写复验结论及现场记录。");
  if (attachment.value && attachment.value.size > 2 * 1024 * 1024) throw new Error("附件不能超过 2 MB。");
  return { impactIds, passed: draft.passed, note, ...(attachment.value ? await attachmentData(attachment.value) : {}) };
}

async function submit() {
  const action = active.value;
  if (!action || saving.value || !available.value.includes(action)) return;
  saving.value = true;
  emit("busy", true);
  error.value = "";
  try {
    const result = await submitFacilityCaseAction(props.detail.summary.id, action, await buildPayload(action));
    dismiss();
    success.value = `${actionLabels[action]}已保存`;
    emit("updated", result);
  } catch (cause) {
    error.value = String((cause as Error).message ?? cause);
  } finally {
    saving.value = false;
    emit("busy", false);
  }
}
</script>

<template>
  <section v-if="available.length || success" class="facility-action-area" aria-label="事件处置">
    <div v-if="available.length" class="facility-inline">
      <button v-for="action in available" :key="action" type="button" class="facility-button"
        :class="{ 'is-primary': action === active, 'is-danger': action === 'CANCEL' }" :aria-pressed="action === active"
        :disabled="saving" @click="begin(action)">{{ actionLabels[action] }}</button>
    </div>
    <p v-if="success" class="facility-message" role="status">{{ success }}</p>

    <form v-if="active" class="facility-form facility-action-editor" :aria-label="actionLabels[active]" @submit.prevent="submit">
      <h3>{{ actionLabels[active] }}</h3>
      <p v-if="error" class="facility-message is-error" role="alert">{{ error }}</p>
      <fieldset v-if="active === 'VERIFY' || active === 'PLAN'" :disabled="saving">
        <legend>{{ active === 'VERIFY' ? '已核实的回路与保护区域' : '停用范围' }}</legend>
        <p v-if="!pairChoices.length" class="facility-muted">暂无可选覆盖关系，请核查设施档案。</p>
        <label v-for="pair in pairChoices" :key="pairKey(pair)" class="facility-choice">
          <input v-model="selectedPairs" type="checkbox" name="scope-pair" :value="pairKey(pair)" />
          <span><span class="facility-code">{{ pair.circuitCode }}</span> · {{ pair.areaName }}<template v-if="pair.floor">（{{ pair.floor }}）</template>
            <span class="facility-muted"> · 覆盖版本 {{ pair.coverageVersion }}</span></span>
        </label>
      </fieldset>
      <template v-if="active === 'PLAN'">
        <div class="facility-fields">
          <label v-if="planningWindow" class="facility-field">计划开始<input v-model="draft.windowStart" type="datetime-local" required :disabled="saving" /></label>
          <label v-if="planningWindow" class="facility-field">计划结束<input v-model="draft.windowEnd" type="datetime-local" required :disabled="saving" /></label>
          <label class="facility-field">处置责任人
            <select v-model="draft.assigneeId" required :disabled="saving || loadingAssignees || !assignees.length">
              <option :value="null" disabled>请选择责任人</option>
              <option v-for="person in assignees" :key="person.id" :value="person.id">{{ person.name }}</option>
            </select>
          </label>
          <label class="facility-field">处置期限<input v-model="draft.dueAt" type="datetime-local" required :disabled="saving" /></label>
        </div>
        <label class="facility-field">临时措施<textarea v-model.trim="draft.measures" rows="3" maxlength="2000" required :disabled="saving" /></label>
      </template>
      <fieldset v-if="active === 'APPROVE'" :disabled="saving">
        <legend>版本 {{ detail.summary.latestVersion }} · 审批结论</legend>
        <label class="facility-choice"><input v-model="draft.approved" name="approval-decision" type="radio" :value="true" required />批准</label>
        <label class="facility-choice"><input v-model="draft.approved" name="approval-decision" type="radio" :value="false" />驳回</label>
      </fieldset>
      <fieldset v-if="active === 'WORK' || active === 'RESTORE'" :disabled="saving">
        <legend>选择影响来源</legend>
        <p v-if="!impactChoices.length" class="facility-muted">当前没有符合本操作条件的影响来源。</p>
        <label v-for="impact in impactChoices" :key="impact.id" class="facility-choice">
          <input v-model="selectedImpacts" type="checkbox" name="case-impact" :value="impact.id" />
          <span><span class="facility-code">{{ impact.circuitCode }}</span> · {{ impact.areaName }}
            <span class="facility-muted"> · {{ facilityImpactLabels[impact.status] }}</span></span>
        </label>
      </fieldset>
      <template v-if="active === 'WORK'">
        <fieldset :disabled="saving">
          <legend>复验结论</legend>
          <label class="facility-choice"><input v-model="draft.passed" name="reinspection-result" type="radio" :value="true" required />通过</label>
          <label class="facility-choice"><input v-model="draft.passed" name="reinspection-result" type="radio" :value="false" />未通过</label>
        </fieldset>
        <label class="facility-field">现场附件（可选，PDF、PNG 或 JPEG，最大 2 MB）
          <input type="file" accept="application/pdf,image/png,image/jpeg" :disabled="saving" @change="selectAttachment" />
        </label>
      </template>
      <template v-if="active === 'EXECUTE' || active === 'CANCEL' || active === 'CLOSE'">
        <p v-if="active === 'EXECUTE' && newest?.windowStart" class="facility-muted">版本 {{ detail.summary.latestVersion }} · {{ facilityTime(newest.windowStart) }} 至 {{ facilityTime(newest.windowEnd) }}</p>
        <label class="facility-choice"><input v-model="draft.confirmed" type="checkbox" required :disabled="saving" />确认{{ actionLabels[active] }}</label>
      </template>
      <label class="facility-field">{{ active === 'WORK' ? '现场复验记录' : active === 'CANCEL' ? '取消原因' : active === 'APPROVE' && draft.approved === false ? '驳回原因' : '说明' }}
        <textarea v-model.trim="draft.note" rows="2" maxlength="1000" :required="active === 'WORK' || active === 'CANCEL' || (active === 'APPROVE' && draft.approved === false)" :disabled="saving" />
      </label>
      <div class="facility-inline">
        <button class="facility-button is-primary" :disabled="saving || loadingAssignees">提交{{ active === 'WORK' ? '记录' : '操作' }}</button>
        <button type="button" class="facility-button" :disabled="saving" @click="dismiss">返回</button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.facility-action-area { display: grid; gap: var(--space-3); }
.facility-action-editor { padding: var(--space-4); border: 1px solid var(--facility-border); border-radius: var(--radius-sm); background: var(--color-bg-sunken); }
</style>
