<script setup lang="ts">
import { reactive, ref } from "vue";
import {
  DISPOSITION_LABELS,
  type RemediationAssignee,
  type RemediationDisposition,
  type RemediationSummary,
} from "../api/remediation";

const props = defineProps<{
  remediation: RemediationSummary;
  canAssign: boolean;
  canReview: boolean;
  canDoWork: boolean;
  assignees: RemediationAssignee[];
  assigneesError: string;
  busy: boolean;
}>();

const emit = defineEmits<{
  submit: [action: "assign" | "work" | "review" | "refer-scrap", payload: object, photo?: File | null];
}>();

const assignment = reactive({
  disposition: props.remediation.disposition ?? "ONSITE" as RemediationDisposition,
  assigneeId: props.remediation.assigneeId,
  dueDate: props.remediation.dueDate,
  note: "",
});
const work = reactive({ note: "", maintenanceType: 4, vendor: "", cost: null as number | string | null });
const review = reactive({ outcome: null as "pass" | "fail" | null, note: "" });
const photo = ref<File | null>(null);

function pickPhoto(event: Event) {
  photo.value = (event.target as HTMLInputElement).files?.[0] ?? null;
}

function assign() {
  if (props.busy || !assignment.assigneeId || !assignment.dueDate || !assignment.note.trim()) return;
  emit("submit", "assign", { ...assignment, note: assignment.note.trim() });
}

function submitWork() {
  if (props.busy || !work.note.trim()) return;
  if (props.remediation.disposition === "SCRAP") {
    emit("submit", "refer-scrap", { note: work.note.trim() }, photo.value);
    return;
  }
  if (props.remediation.disposition === "MAINTENANCE") {
    if (!work.vendor.trim()) return;
    const cost = work.cost == null || work.cost === "" ? undefined : Number(work.cost);
    emit("submit", "work", { ...work, note: work.note.trim(), vendor: work.vendor.trim(), cost }, photo.value);
    return;
  }
  emit("submit", "work", { note: work.note.trim() }, photo.value);
}

function submitReview() {
  if (props.busy || review.outcome == null || !review.note.trim()) return;
  emit("submit", "review", { passed: review.outcome === "pass", note: review.note.trim() }, photo.value);
}
</script>

<template>
  <div class="remediation-actions">
    <details
      v-if="canAssign && (remediation.status === 'REPORTED' || remediation.status === 'ASSIGNED')"
      :open="remediation.status === 'REPORTED'"
    >
      <summary>{{ remediation.status === "REPORTED" ? "指派整改" : "调整指派" }}</summary>
      <form aria-label="指派整改" @submit.prevent="assign">
        <fieldset :disabled="busy">
          <div class="form-row">
            <label>处置方式
              <select v-model="assignment.disposition">
                <option v-for="(label, code) in DISPOSITION_LABELS" :key="code" :value="code">{{ label }}</option>
              </select>
            </label>
            <label>责任人
              <select v-model="assignment.assigneeId" required>
                <option :value="null" disabled>选择责任人</option>
                <option v-for="assignee in assignees" :key="assignee.id" :value="assignee.id">{{ assignee.name }}</option>
              </select>
            </label>
            <label>完成期限 <input v-model="assignment.dueDate" type="date" required /></label>
          </div>
          <p v-if="assigneesError" role="alert" class="action-error">{{ assigneesError }}</p>
          <label>处置说明 <textarea v-model="assignment.note" rows="2" maxlength="500" required /></label>
          <button type="submit" :disabled="!assignees.length">确认指派</button>
        </fieldset>
      </form>
    </details>

    <form
      v-if="remediation.status === 'ASSIGNED' &&
        (remediation.disposition === 'SCRAP' ? canReview : canDoWork)"
      :aria-label="remediation.disposition === 'SCRAP' ? '报批报废' : '提交整改'"
      @submit.prevent="submitWork"
    >
      <fieldset :disabled="busy">
        <legend>{{ remediation.disposition === "SCRAP" ? "报批报废" : "提交整改" }}</legend>
        <div v-if="remediation.disposition === 'MAINTENANCE'" class="form-row">
          <label>维保类型
            <select v-model="work.maintenanceType">
              <option :value="1">充装</option><option :value="2">换件</option>
              <option :value="3">试压</option><option :value="4">其他</option>
            </select>
          </label>
          <label>执行方 <input v-model="work.vendor" maxlength="100" required /></label>
          <label>费用（元） <input v-model.number="work.cost" type="number" min="0" max="99999999.99" step="0.01" /></label>
        </div>
        <label>处置说明 <textarea v-model="work.note" rows="2" maxlength="500" required /></label>
        <label>证据照片（可选）
          <input type="file" accept="image/jpeg,image/png" capture="environment" @change="pickPhoto" />
        </label>
        <button type="submit">{{ remediation.disposition === "SCRAP" ? "确认转入报废流程" : "提交复验申请" }}</button>
      </fieldset>
    </form>

    <form v-if="remediation.status === 'REVIEW' && canReview" aria-label="提交复验" @submit.prevent="submitReview">
      <fieldset :disabled="busy">
        <legend>提交复验</legend>
        <div class="review-options" role="group" aria-label="复验结论">
          <label><input v-model="review.outcome" type="radio" name="review-result" value="pass" required /> 通过</label>
          <label><input v-model="review.outcome" type="radio" name="review-result" value="fail" /> 退回整改</label>
        </div>
        <label>复验说明 <textarea v-model="review.note" rows="2" maxlength="500" required /></label>
        <label>证据照片（可选）
          <input type="file" accept="image/jpeg,image/png" capture="environment" @change="pickPhoto" />
        </label>
        <button type="submit">提交复验</button>
      </fieldset>
    </form>
  </div>
</template>

<style scoped>
.remediation-actions { display: grid; gap: var(--space-3); }
details, form { border: 1px solid var(--color-line); border-radius: var(--radius-md); padding: var(--space-3); }
details form { border: 0; padding: var(--space-3) 0 0; }
summary, legend { font-weight: 600; }
summary { cursor: pointer; }
legend { padding: 0 0 var(--space-2); }
fieldset { min-width: 0; margin: 0; padding: 0; border: 0; display: grid; gap: var(--space-3); }
.form-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(126px, 1fr)); gap: var(--space-2); }
label { display: grid; gap: var(--space-1); color: var(--color-ink-2); }
input:not([type="radio"]), select, textarea {
  box-sizing: border-box;
  width: 100%;
  min-height: 36px;
  padding: var(--space-2);
  font: inherit;
  color: var(--color-ink-1);
  background: var(--color-surface);
  border: 1px solid var(--color-line-strong);
  border-radius: var(--radius-sm);
}
textarea { resize: vertical; }
.review-options { display: flex; flex-wrap: wrap; gap: var(--space-4); }
.review-options label { display: flex; align-items: center; }
button {
  justify-self: start;
  min-height: 36px;
  padding: var(--space-2) var(--space-3);
  color: white;
  background: var(--color-brand);
  border: 0;
  border-radius: var(--radius-sm);
  font: inherit;
  cursor: pointer;
}
button:disabled { opacity: .5; cursor: default; }
.action-error { color: var(--risk-over); margin: 0; }
</style>
