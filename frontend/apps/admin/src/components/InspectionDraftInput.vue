<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef } from "vue";
import { extractInspectionDraft, type InspectionDraft, type InspectionResult } from "../api/inspection";

const props = defineProps<{ equipmentNo: string; disabled: boolean }>();
const emit = defineEmits<{ apply: [result: InspectionResult, reason: string] }>();

const file = shallowRef<File | null>(null);
const draft = shallowRef<InspectionDraft | null>(null);
const busy = ref(false);
const error = ref("");
const canApply = computed(() => draft.value?.equipment_no === props.equipmentNo &&
  draft.value.result != null && !!draft.value.evidence);
let controller: AbortController | null = null;

onBeforeUnmount(() => controller?.abort());

function selectFile(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0] ?? null;
  draft.value = null;
  error.value = "";
}

async function extract() {
  const document = file.value;
  if (!document || busy.value || props.disabled) return;
  if (!/\.(pdf|txt)$/i.test(document.name) || document.size > 2 * 1024 * 1024) {
    error.value = "请选择不超过 2 MB 的 PDF 或 TXT 文件。";
    return;
  }
  controller = new AbortController();
  busy.value = true;
  draft.value = null;
  error.value = "";
  try {
    draft.value = await extractInspectionDraft(props.equipmentNo, document, controller.signal);
  } catch (cause) {
    if (!controller.signal.aborted) {
      error.value = cause instanceof Error ? cause.message : "提取报告失败";
    }
  } finally {
    busy.value = false;
    controller = null;
  }
}

function apply() {
  if (!props.disabled && canApply.value && draft.value?.result != null) {
    emit("apply", draft.value.result, draft.value.anomaly_desc ?? "");
  }
}
</script>

<template>
  <section class="draft" aria-label="检验报告预填">
    <label>
      检验报告（可选）
      <input type="file" accept=".pdf,.txt" :disabled="disabled || busy" @change="selectFile" />
    </label>
    <p class="help">支持 UTF-8 TXT 和有文本层的 PDF。提取时会将报告文字发送给配置的大模型。</p>
    <el-button size="small" :loading="busy" :disabled="!file || disabled" @click="extract">提取报告</el-button>
    <p v-if="error" class="message error" role="alert">{{ error }}</p>
    <p v-else-if="draft?.message" class="message" role="status">{{ draft.message }}</p>
    <div v-else-if="canApply" class="preview" aria-live="polite">
      <p>建议巡检结果 <strong>{{ draft?.result === 1 ? "正常" : "异常" }}</strong></p>
      <blockquote>{{ draft?.evidence }}</blockquote>
      <el-button size="small" type="primary" plain :disabled="disabled" @click="apply">采用草稿</el-button>
    </div>
  </section>
</template>

<style scoped>
.draft {
  margin-bottom: var(--space-4);
  padding: var(--space-3);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-sm);
  background: var(--color-bg-sunken);
}
.draft label,
.preview {
  display: grid;
  gap: var(--space-2);
}
.draft :is(input, p, blockquote) {
  margin: 0;
}
.help, .message, .preview {
  margin-block: var(--space-2);
  font-size: var(--text-sm);
}
.help, .preview blockquote {
  color: var(--color-ink-3);
}
.preview blockquote {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.preview .el-button {
  justify-self: start;
}
.error {
  color: var(--risk-over);
}
</style>
