<script setup lang="ts">
import { computed, ref } from "vue";
import { approvalDecisions, shouldSendOnEnter } from "../chat/chatState";

export interface ActionRequest {
  id?: string;
  name: string;
  args?: Record<string, unknown>;
}

export interface InterruptData {
  interrupt_type: string;
  information_needed?: string;
  context?: string;
  action_requests?: ActionRequest[];
  interrupt_value?: unknown;
}

const props = defineProps<{ interruptData: InterruptData; submitting?: boolean }>();

const emit = defineEmits<{
  (event: "resume", payload: { information: string } | { decisions: Array<{ type: string }> } | { continue: true }): void;
}>();

const supplement = ref("");
const isComposing = ref(false);

const isInformationRequest = computed(() => props.interruptData.interrupt_type === "information_request");
const isApproval = computed(() => props.interruptData.interrupt_type === "hitl_approval");
const informationNeeded = computed(() => props.interruptData.information_needed ?? "");
const informationContext = computed(() => props.interruptData.context ?? "");
const actions = computed(() => props.interruptData.action_requests ?? []);

/** 输入法组合期间敲回车是在选词，不能当发送。 */
function handleKeydown(event: KeyboardEvent) {
  if (!shouldSendOnEnter(event, isComposing.value)) return;
  event.preventDefault();
  submitSupplement();
}

function submitSupplement() {
  if (!supplement.value.trim() || props.submitting || isComposing.value) return;
  emit("resume", { information: supplement.value.trim() });
}

function submitDecision(type: "approve" | "reject") {
  if (props.submitting) return;
  const payload = approvalDecisions(actions.value, type);
  if (payload.decisions.length) emit("resume", payload);
}

function formatActionArgs(args?: Record<string, unknown>) {
  return JSON.stringify(args ?? {}, null, 2);
}
</script>

<template>
  <section
    class="interrupt-panel"
    :class="`interrupt-${interruptData.interrupt_type}`"
    aria-live="assertive"
  >
    <template v-if="isInformationRequest">
      <h2>需要补充信息</h2>
      <p v-if="informationNeeded" class="lead">{{ informationNeeded }}</p>
      <p v-if="informationContext" class="label">当前上下文</p>
      <pre v-if="informationContext" class="data">{{ informationContext }}</pre>

      <label class="sr-only" for="interrupt-supplement">补充信息</label>
      <textarea
        id="interrupt-supplement"
        v-model="supplement"
        rows="3"
        placeholder="请输入需要补充的信息"
        :disabled="submitting"
        @compositionstart="isComposing = true"
        @compositionend="isComposing = false"
        @keydown="handleKeydown"
      ></textarea>

      <button
        class="btn primary"
        type="button"
        :disabled="!supplement.trim() || submitting"
        @click="submitSupplement"
      >
        {{ submitting ? "提交中…" : "提交补充信息" }}
      </button>
    </template>

    <template v-else-if="isApproval">
      <h2>需要确认操作</h2>
      <p class="hint">以下动作不可撤销，确认后才会写入系统。</p>
      <div v-for="(action, index) in actions" :key="action.id ?? index" class="action">
        <strong>{{ action.name }}</strong>
        <pre>{{ formatActionArgs(action.args) }}</pre>
      </div>
      <div class="actions">
        <button class="btn primary" type="button" :disabled="submitting" @click="submitDecision('approve')">
          同意全部执行
        </button>
        <button class="btn danger" type="button" :disabled="submitting" @click="submitDecision('reject')">
          拒绝全部执行
        </button>
      </div>
    </template>

    <template v-else>
      <h2>对话已暂停</h2>
      <pre class="data">{{ interruptData.interrupt_value ?? "等待人工处理" }}</pre>
      <div class="actions">
        <button class="btn primary" type="button" :disabled="submitting" @click="emit('resume', { continue: true })">
          {{ submitting ? "提交中…" : "继续执行" }}
        </button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.interrupt-panel {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
  padding: var(--space-4) var(--space-5);
  background: color-mix(in srgb, var(--risk-soon) 6%, var(--color-surface));
  border: 1px solid color-mix(in srgb, var(--risk-soon) 26%, var(--color-surface));
  border-left: 3px solid var(--risk-soon);
  border-radius: var(--radius-sm);
}

h2 {
  margin: 0;
  font-size: var(--text-base);
  font-weight: 600;
  color: var(--color-ink-1);
}

.lead,
.hint {
  margin: 0;
  font-size: var(--text-sm);
  line-height: var(--leading-base);
  color: var(--color-ink-3);
}

.label {
  margin: 0;
  font-size: var(--text-xs);
  letter-spacing: var(--tracking-label);
  color: var(--color-ink-4);
}

.data,
pre {
  margin: 0;
  padding: var(--space-3);
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  line-height: 1.6;
  color: var(--color-ink-2);
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-xs);
  overflow: auto;
  max-height: 220px;
}

.action strong {
  display: block;
  margin-bottom: var(--space-2);
  font-family: var(--font-mono);
  font-size: var(--text-sm);
  color: var(--color-ink-1);
}

textarea {
  width: 100%;
  padding: var(--space-3);
  font-family: var(--font-sans);
  font-size: var(--text-base);
  color: var(--color-ink-2);
  background: var(--color-surface);
  border: 1px solid var(--color-line-strong);
  border-radius: var(--radius-sm);
  resize: vertical;
}

textarea:focus {
  outline: none;
  border-color: var(--color-brand);
}

.actions {
  display: flex;
  gap: var(--space-2);
}

.btn {
  padding: 7px 16px;
  font-size: var(--text-sm);
  font-family: var(--font-sans);
  border-radius: var(--radius-sm);
  border: 1px solid var(--color-line-strong);
  background: var(--color-surface);
  color: var(--color-ink-2);
  cursor: pointer;
}

.btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.btn.primary {
  color: #fff;
  background: var(--color-brand);
  border-color: var(--color-brand);
}

.btn.danger {
  color: var(--risk-over);
  border-color: color-mix(in srgb, var(--risk-over) 35%, var(--color-surface));
  background: color-mix(in srgb, var(--risk-over) 6%, var(--color-surface));
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
</style>
