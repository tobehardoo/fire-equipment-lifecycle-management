<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { LIFECYCLE_STATUS_LABELS } from "@shared/src/risk";
import { decodeEquipmentLabel, equipmentLabelUrl, lookupMobileAsset, mobilePhotoUrl, submitMobileInspection,
  type MobileLookup } from "../api/enterprise";
import { useRole } from "../hooks/useRole";
import { useTodoBadgeStore } from "../stores/todoBadge";

const route = useRoute();
const { can, canAt } = useRole();
const badge = useTodoBadgeStore();
const number = ref("");
const lookup = ref<MobileLookup | null>(null);
const answers = ref<(boolean | null)[]>([]);
const note = ref("");
const photo = ref<File | null>(null);
const error = ref("");
const success = ref("");
const remediationId = ref<number>();
const showLabel = ref(false);
const loading = ref(false);
const submissionKey = ref("");
let currentLookup = 0;

const eligible = computed(() => canAt("inspection.submit", lookup.value?.asset.locationId ?? null) && lookup.value?.asset.status === 30
  && !lookup.value.asset.inspectionHold);
const hasFailed = computed(() => answers.value.includes(false));
const canSubmit = computed(() => answers.value.every((answer) => answer !== null)
  && (!hasFailed.value || note.value.trim().length > 0));

async function find(action: () => Promise<MobileLookup>) {
  const sequence = ++currentLookup;
  lookup.value = null;
  showLabel.value = false;
  error.value = "";
  success.value = "";
  remediationId.value = undefined;
  loading.value = true;
  try {
    const result = await action();
    if (sequence !== currentLookup) return;
    lookup.value = result;
    number.value = result.asset.equipmentNo;
    answers.value = result.checklist.map(() => null);
    note.value = "";
    photo.value = null;
    submissionKey.value = typeof crypto.randomUUID === "function" ? crypto.randomUUID()
      : Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, "0")).join("");
  } catch (cause) {
    if (sequence === currentLookup) error.value = cause instanceof Error ? cause.message : "无法打开巡检器材";
  } finally {
    if (sequence === currentLookup) loading.value = false;
  }
}

function findNumber() {
  const code = number.value.trim();
  if (code) return find(() => lookupMobileAsset(code));
}

watch(() => route.query.equipmentNo, (value) => {
  if (typeof value === "string" && value.trim()) {
    number.value = value;
    void findNumber();
  }
}, { immediate: true });

function scan(event: Event) {
  const input = event.currentTarget as HTMLInputElement;
  const file = input.files?.[0];
  if (file) void find(() => decodeEquipmentLabel(file));
  input.value = "";
}

function selectPhoto(event: Event) {
  const input = event.currentTarget as HTMLInputElement;
  const file = input.files?.[0] ?? null;
  if (file && (file.size > 15 * 1024 * 1024 || !["image/jpeg", "image/png"].includes(file.type))) {
    error.value = "请选择 15 MB 以内的 JPEG 或 PNG 照片。";
    photo.value = null;
    input.value = "";
    return;
  }
  error.value = "";
  photo.value = file;
}

async function readPhoto(file: File) {
  let photo: Blob = file;
  if (file.size > 2 * 1024 * 1024) {
    const image = await createImageBitmap(file);
    try {
      const scale = Math.min(1, 1600 / Math.max(image.width, image.height));
      const canvas = document.createElement("canvas");
      canvas.width = Math.max(1, Math.round(image.width * scale));
      canvas.height = Math.max(1, Math.round(image.height * scale));
      const context = canvas.getContext("2d");
      if (!context) throw new Error("无法缩小照片，请选择较小的图片");
      context.drawImage(image, 0, 0, canvas.width, canvas.height);
      const resized = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, "image/jpeg", 0.8));
      if (!resized || resized.size > 2 * 1024 * 1024) throw new Error("无法缩小照片，请选择较小的图片");
      photo = resized;
    } finally {
      image.close();
    }
  }
  return new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result).split(",", 2)[1] ?? "");
    reader.onerror = () => reject(new Error("无法读取巡检照片"));
    reader.readAsDataURL(photo);
  });
}

async function submit() {
  const data = lookup.value;
  if (!data || !eligible.value || !canSubmit.value || loading.value) return;
  loading.value = true;
  error.value = "";
  success.value = "";
  try {
    const result = await submitMobileInspection({ itemId: data.asset.id, submissionKey: submissionKey.value,
      answers: data.checklist.map((label, index) => ({ label, passed: answers.value[index] === true })),
      anomalyDescription: note.value.trim(), photoBase64: photo.value ? await readPhoto(photo.value) : undefined });
    const next = await lookupMobileAsset(data.asset.equipmentNo).catch(() => null);
    if (next) lookup.value = next;
    remediationId.value = result.remediationId;
    success.value = `巡检已提交，记录编号 ${result.id}。`;
    await badge.refresh();
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : "巡检提交失败";
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <div class="operations-stack inspection-field">
    <section class="operations-card field-entry" aria-label="查找器材">
      <form class="operations-form" @submit.prevent="findNumber">
        <label>器材编号<input v-model.trim="number" maxlength="50" placeholder="例如 FE-2026-0001" autocomplete="off" /></label>
        <button class="operations-button operations-primary" :disabled="loading || !number">查找器材</button>
        <label v-if="can('inspection.submit')" class="operations-button field-camera">
          拍摄二维码<input type="file" accept="image/jpeg,image/png" capture="environment" :disabled="loading" @change="scan" />
        </label>
      </form>
      <RouterLink class="operations-link" :to="{ path: '/inspection-workbench', query: { stage: 'todo' } }">返回待办</RouterLink>
    </section>
    <p v-if="error" class="operations-error" role="alert">{{ error }}</p>
    <p v-if="success" class="operations-success" role="status">
      {{ success }} <RouterLink v-if="remediationId" class="operations-link" :to="{ path: '/inspection-workbench', query: { stage: 'remediation', caseId: remediationId } }">查看整改</RouterLink>
    </p>
    <template v-if="lookup">
      <section class="operations-card field-asset">
        <div>
          <h2>{{ lookup.asset.equipmentNo }}</h2>
          <p>{{ lookup.asset.modelName }} · {{ lookup.asset.locationName || '未绑定点位' }}</p>
          <span>{{ lookup.asset.inspectionHold ? '整改中，暂停计入可用' : LIFECYCLE_STATUS_LABELS[lookup.asset.status] }}</span>
        </div>
        <button type="button" class="operations-button" @click="showLabel = !showLabel">{{ showLabel ? '收起标签' : '查看二维码标签' }}</button>
        <div v-if="showLabel" class="operations-field-media field-label">
          <img :src="equipmentLabelUrl(lookup.asset.equipmentNo)" alt="当前器材的二维码标签" width="160" height="160" />
          <a class="operations-link" :href="equipmentLabelUrl(lookup.asset.equipmentNo)" :download="`${lookup.asset.equipmentNo}.png`">下载标签 PNG</a>
        </div>
      </section>
      <form v-if="eligible && !success" class="operations-card operations-stack" @submit.prevent="submit">
        <h2>巡检检查项</h2>
        <fieldset v-for="(label, index) in lookup.checklist" :key="label" class="field-check">
          <legend>{{ label }}</legend>
          <label class="operations-choice"><input v-model="answers[index]" type="radio" :name="`check-${index}`" :value="true" /> 正常</label>
          <label class="operations-choice"><input v-model="answers[index]" type="radio" :name="`check-${index}`" :value="false" /> 异常</label>
        </fieldset>
        <label>{{ hasFailed ? '异常说明（必填）' : '其他异常说明（选填）' }}
          <textarea v-model.trim="note" maxlength="500" rows="3" :required="hasFailed" />
        </label>
        <label>巡检照片（选填，JPEG 或 PNG）
          <input type="file" accept="image/jpeg,image/png" capture="environment" @change="selectPhoto" />
        </label>
        <button class="operations-button operations-primary field-submit" :disabled="loading || !canSubmit">提交巡检</button>
      </form>
      <section v-if="lookup.recent.length" class="operations-card">
        <h2>最近扫码巡检</h2>
        <details v-for="record in lookup.recent" :key="record.id" class="field-history">
          <summary>{{ record.inspectedAt.replace('T', ' ') }} · {{ record.result === 1 ? '正常' : '异常' }}</summary>
          <ul><li v-for="answer in record.answers" :key="answer.label">{{ answer.label }} · {{ answer.passed ? '正常' : '异常' }}</li></ul>
          <a v-if="record.hasPhoto" :href="mobilePhotoUrl(lookup.asset.id, record.id)" target="_blank" rel="noopener" class="operations-link">查看巡检照片</a>
        </details>
      </section>
    </template>
  </div>
</template>

<style scoped>
.inspection-field { max-width: 860px; }
.field-entry { display: flex; align-items: flex-end; justify-content: space-between; flex-wrap: wrap; gap: 16px; }
.field-camera { position: relative; overflow: hidden; }
.field-camera input { position: absolute; inset: 0; opacity: 0; width: 100%; cursor: pointer; }
.field-camera:focus-within { outline: 2px solid var(--focus-ring-color); outline-offset: 2px; }
.field-asset { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: center; gap: 14px; }
.field-asset p { margin: 0 0 4px; }
.field-label { grid-column: 1 / -1; }
.field-check { border: 1px solid var(--color-line-strong); border-radius: var(--radius-md); display: flex; flex-wrap: wrap; gap: 22px; }
.field-check legend { padding: 0 6px; }
.field-check label { display: inline-flex; align-items: center; gap: 6px; min-height: var(--touch-min); }
.field-history { border-bottom: 1px solid var(--color-line-strong); padding: 10px 0; }
.field-history summary { cursor: pointer; min-height: var(--touch-min); display: flex; align-items: center; }
.field-submit { justify-self: start; min-height: var(--touch-min); }
@media (max-width: 480px) { .field-submit, .field-camera { width: 100%; min-height: var(--touch-min); } }
</style>
