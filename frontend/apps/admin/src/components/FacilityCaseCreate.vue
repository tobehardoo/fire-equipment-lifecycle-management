<script setup lang="ts">
import { computed, reactive, ref, watch } from "vue";
import { getFacility, type FacilityDetails, type FacilitySystem } from "../api/facilities";
import { createFacilityCase, facilityEntryLabels, getFacilityAssignees, type FacilityAssignee,
  type FacilityCaseDetails, type FacilityCaseEntry } from "../api/facilityOperations";

const props = defineProps<{ entry: FacilityCaseEntry; systems: FacilitySystem[] }>();
const emit = defineEmits<{ created: [detail: FacilityCaseDetails]; cancel: []; busy: [value: boolean] }>();
const form = reactive({
  facilityId: null as number | null, circuitIds: [] as number[], summary: "", occurredAt: "", eventKey: "",
  windowStart: "", windowEnd: "", assigneeId: null as number | null, measures: "", dueAt: "",
});
const topology = ref<FacilityDetails | null>(null);
const assignees = ref<FacilityAssignee[]>([]);
const loading = ref(false);
const saving = ref(false);
const error = ref("");
let currentLoad = 0;

const matchedAreas = computed(() => new Set(topology.value?.coverage.filter((pair) => form.circuitIds.includes(pair.circuitId)).map((pair) => pair.areaId)).size);
const isPlanned = computed(() => props.entry === "planned");

watch(() => form.facilityId, async (id) => {
  const token = ++currentLoad;
  form.circuitIds = [];
  form.assigneeId = null;
  topology.value = null;
  assignees.value = [];
  error.value = "";
  loading.value = id !== null;
  if (id === null) return;
  try {
    const [data, people] = await Promise.all([getFacility(id), isPlanned.value ? getFacilityAssignees(id) : Promise.resolve([])]);
    if (token === currentLoad) {
      topology.value = data;
      assignees.value = people;
    }
  } catch (cause) {
    if (token === currentLoad) error.value = String((cause as Error).message ?? cause);
  } finally {
    if (token === currentLoad) loading.value = false;
  }
});

async function submit() {
  if (saving.value || loading.value || form.facilityId === null || !form.circuitIds.length || !form.summary.trim()) return;
  if (!props.systems.some((system) => system.id === form.facilityId)) return;
  const base = { facilityId: form.facilityId, circuitIds: form.circuitIds, summary: form.summary.trim() };
  error.value = "";
  if (isPlanned.value && (!form.windowStart || !form.windowEnd || form.windowEnd <= form.windowStart || !form.assigneeId || !form.measures.trim() || !form.dueAt)) {
    error.value = "请填写计划时间窗、处置责任人、临时措施和处置期限。结束时间应晚于开始时间。";
    return;
  }
  if (!isPlanned.value && (!form.occurredAt || (props.entry === "replay" && !form.eventKey.trim()))) return;
  const payload = isPlanned.value
    ? { ...base, windowStart: form.windowStart, windowEnd: form.windowEnd, assigneeId: form.assigneeId,
      measures: form.measures.trim(), dueAt: form.dueAt }
    : { ...base, occurredAt: form.occurredAt, ...(props.entry === "replay" ? { eventKey: form.eventKey.trim() } : {}) };
  saving.value = true;
  emit("busy", true);
  try {
    emit("created", await createFacilityCase(props.entry, payload));
  } catch (cause) {
    error.value = String((cause as Error).message ?? cause);
  } finally {
    saving.value = false;
    emit("busy", false);
  }
}
</script>

<template>
  <section class="facility-pane" :aria-busy="loading || saving">
    <header><h2>{{ facilityEntryLabels[entry] }}</h2></header>
    <form class="facility-body facility-form" :aria-label="facilityEntryLabels[entry]" @submit.prevent="submit">
      <p v-if="error" class="facility-message is-error" role="alert">{{ error }}</p>
      <label class="facility-field">设施系统
        <select v-model="form.facilityId" :disabled="saving" required>
          <option :value="null" disabled>请选择设施系统</option>
          <option v-for="system in systems" :key="system.id" :value="system.id">{{ system.building }} · {{ system.name }} ({{ system.code }})</option>
        </select>
      </label>
      <fieldset v-if="topology" :disabled="saving">
        <legend>涉及回路</legend>
        <p v-if="!topology.circuits.length" class="facility-muted">此设施系统尚未登记回路。</p>
        <label v-for="circuit in topology.circuits" :key="circuit.id" class="facility-choice">
          <input v-model="form.circuitIds" name="reported-circuit" type="checkbox" :value="circuit.id" />
          <span><span class="facility-code">{{ circuit.code }}</span> · {{ circuit.name }}</span>
        </label>
        <p v-if="form.circuitIds.length" class="facility-muted">已登记覆盖 {{ matchedAreas }} 个保护区域，实际范围以核实结果为准。</p>
      </fieldset>
      <label class="facility-field">{{ isPlanned ? '停用原因' : '故障描述' }}<textarea v-model.trim="form.summary" rows="3" maxlength="500" required :disabled="saving" /></label>
      <div v-if="isPlanned" class="facility-fields">
        <label class="facility-field">计划开始<input v-model="form.windowStart" type="datetime-local" required :disabled="saving" /></label>
        <label class="facility-field">计划结束<input v-model="form.windowEnd" type="datetime-local" required :disabled="saving" /></label>
        <label class="facility-field">处置责任人
          <select v-model="form.assigneeId" required :disabled="saving || !assignees.length">
            <option :value="null" disabled>请选择责任人</option>
            <option v-for="person in assignees" :key="person.id" :value="person.id">{{ person.name }}</option>
          </select>
        </label>
        <label class="facility-field">处置期限<input v-model="form.dueAt" type="datetime-local" required :disabled="saving" /></label>
      </div>
      <label v-if="isPlanned" class="facility-field">临时措施<textarea v-model.trim="form.measures" rows="3" maxlength="2000" required :disabled="saving" /></label>
      <div v-else class="facility-fields">
        <label class="facility-field">故障发生时间<input v-model="form.occurredAt" type="datetime-local" required :disabled="saving" /></label>
        <label v-if="entry === 'replay'" class="facility-field">模拟事件编号<input v-model.trim="form.eventKey" maxlength="100" required :disabled="saving" /></label>
      </div>
      <div class="facility-inline">
        <button class="facility-button is-primary" :disabled="loading || saving || !form.circuitIds.length">{{ facilityEntryLabels[entry] }}</button>
        <button type="button" class="facility-button" :disabled="saving" @click="emit('cancel')">取消</button>
      </div>
    </form>
  </section>
</template>
