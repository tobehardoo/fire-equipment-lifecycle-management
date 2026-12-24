<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { isInternalAgentNarration } from "./agent/chat/chatState";
import InterruptPanel, { type InterruptData } from "./agent/components/InterruptPanel.vue";
import MarkdownContent from "./agent/components/MarkdownContent.vue";
import MessageArtifacts from "./agent/components/MessageArtifacts.vue";
import ApiSettings from "./agent/components/ApiSettings.vue";
import { useChatStore } from "./agent/stores/chat";
import type { useChatRuntime } from "./agent/composables/useChatRuntime";

const props = defineProps<{
  runtime: ReturnType<typeof useChatRuntime>;
}>();

const emit = defineEmits<{
  (event: "close"): void;
  (event: "dataMutated"): void;
}>();

const store = useChatStore();
const streamRef = ref<HTMLElement | null>(null);
const showSessions = ref(false);
const showSettings = ref(false);
const showDetails = ref(false);

const isAdmin = computed(() => props.runtime.currentUser.value?.platformAdmin === true);
const interrupt = computed(() => store.interrupt as InterruptData | null);
const visibleMessages = computed(() =>
  store.messages.filter((m) => {
    if (m.role === "assistant" && isInternalAgentNarration(m.content)) return false;
    if (!showDetails.value && m.role === "tool") return false;
    return true;
  }),
);

watch(
  () => [visibleMessages.value.length, store.interrupt, store.isStreaming],
  async () => {
    await nextTick();
    if (streamRef.value) {
      streamRef.value.scrollTop = streamRef.value.scrollHeight;
    }
  },
);

async function handleResume(payload: unknown) {
  await props.runtime.resume(payload);
  // 人工确认恢复完成后，通知大屏立即刷新实时态势数据
  if (!store.error) {
    emit("dataMutated");
  }
}
</script>

<template>
  <section class="copilot-panel" aria-label="消防智能助手">
    <header class="copilot-head">
      <div class="head-left">
        <span class="head-title">{{ showSettings ? "模型与接口设置" : "智能助手" }}</span>
        <span v-if="store.isStreaming || store.isResuming" class="status-pill">执行中</span>
      </div>
      <div class="head-actions">
        <button
          v-if="!showSettings"
          type="button"
          class="mini-action"
          :class="{ active: showSessions }"
          @click="showSessions = !showSessions"
        >会话</button>
        <button
          v-if="!showSettings"
          type="button"
          class="mini-action"
          @click="runtime.newSession(); showSessions = false"
        >新对话</button>
        <button
          v-if="isAdmin"
          type="button"
          class="mini-action"
          :class="{ active: showDetails }"
          @click="showDetails = !showDetails"
        >{{ showDetails ? "精简" : "过程" }}</button>
        <button
          v-if="isAdmin"
          type="button"
          class="mini-action"
          :class="{ active: showSettings }"
          @click="showSettings = !showSettings; showSessions = false"
        >{{ showSettings ? "返回" : "设置" }}</button>
        <button type="button" class="mini-action" @click="emit('close')">专题</button>
      </div>
    </header>

    <div v-if="showSettings && isAdmin" class="settings-body">
      <ApiSettings />
    </div>

    <template v-else>
      <div v-if="showSessions" class="session-list">
        <button
          v-for="item in runtime.sessions.value"
          :key="item.threadId"
          type="button"
          class="session-item"
          :class="{ current: item.threadId === runtime.threadId.value }"
          @click="runtime.selectSession(item.threadId); showSessions = false"
        >
          <span>{{ item.title || "未命名会话" }}</span>
        </button>
        <p v-if="runtime.sessions.value.length === 0" class="empty-note">暂无历史会话</p>
      </div>

      <div ref="streamRef" class="chat-stream" aria-live="polite">
        <p v-if="visibleMessages.length === 0 && !interrupt" class="empty-note">
          在下方输入指令，或点击左侧指标与中央沙盘楼栋发起分析。
        </p>

        <article
          v-for="msg in visibleMessages"
          :key="msg.id"
          class="msg-row"
          :class="`role-${msg.role}`"
        >
          <template v-if="msg.role === 'user'">
            <div class="bubble user-bubble">{{ msg.content }}</div>
          </template>

          <template v-else-if="msg.role === 'tool' || msg.role === 'delegation'">
            <details class="tool-card" :open="msg.role === 'delegation' && Boolean(msg.result || msg.visualization || msg.report)">
              <summary>
                <span>{{ msg.toolName || msg.source || "工具调用" }}</span>
                <span class="tool-state">{{ msg.toolStatus === "calling" ? "运行中" : msg.toolStatus === "failed" ? "失败" : "完成" }}</span>
              </summary>
              <pre v-if="msg.args" class="tool-pre">{{ msg.args }}</pre>
              <div v-if="msg.result" class="tool-result">
                <MarkdownContent :content="msg.result" />
              </div>
              <MessageArtifacts :visualization="msg.visualization" :report="msg.report" />
            </details>
          </template>

          <template v-else>
            <div class="bubble assistant-bubble">
              <MarkdownContent v-if="msg.content" :content="msg.content" />
              <MessageArtifacts :visualization="msg.visualization" :report="msg.report" />
            </div>
          </template>
        </article>

        <InterruptPanel
          v-if="interrupt"
          :interrupt-data="interrupt"
          :submitting="store.isResuming"
          @resume="handleResume"
        />

        <p v-if="store.error" class="chat-error" role="alert">{{ store.error }}</p>
      </div>
    </template>
  </section>
</template>

<style scoped>
.copilot-panel {
  height: 100%;
  display: flex;
  flex-direction: column;
  min-height: 0;
}
.copilot-head {
  padding: 10px 12px;
  border-bottom: 1px solid var(--border);
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.head-left {
  display: flex;
  align-items: center;
  gap: 8px;
}
.head-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}
.status-pill {
  font-size: 10.5px;
  padding: 1px 6px;
  border-radius: 4px;
  background: var(--accent-soft);
  color: var(--accent);
}
.head-actions {
  display: flex;
  gap: 4px;
}
.mini-action {
  border: 1px solid var(--border);
  background: transparent;
  color: var(--text-2);
  padding: 3px 7px;
  border-radius: 5px;
  font-size: 11px;
  cursor: pointer;
}
.mini-action:hover,
.mini-action.active {
  border-color: var(--border-strong);
  color: var(--text-1);
  background: var(--surface-2);
}
.settings-body {
  flex: 1;
  overflow-y: auto;
  padding: 12px;
}
.session-list {
  max-height: 168px;
  overflow-y: auto;
  border-bottom: 1px solid var(--border);
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.session-item {
  border: 1px solid transparent;
  background: transparent;
  color: var(--text-2);
  text-align: left;
  padding: 6px 8px;
  border-radius: 6px;
  font-size: 12px;
  cursor: pointer;
}
.session-item:hover,
.session-item.current {
  background: var(--surface-2);
  border-color: var(--border);
  color: var(--text-1);
}
.chat-stream {
  flex: 1;
  overflow-y: auto;
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.empty-note {
  margin: auto 0;
  text-align: center;
  font-size: 12px;
  color: var(--text-3);
  padding: 16px 8px;
}
.msg-row {
  display: flex;
  flex-direction: column;
}
.msg-row.role-user {
  align-items: flex-end;
}
.bubble {
  border-radius: 8px;
  padding: 8px 11px;
  font-size: 12.5px;
  line-height: 1.55;
  max-width: 96%;
  word-break: break-word;
}
.user-bubble {
  background: var(--accent-soft);
  border: 1px solid rgba(76, 139, 245, 0.3);
  color: var(--text-1);
}
.assistant-bubble {
  width: 100%;
  background: var(--surface-2);
  border: 1px solid var(--border);
  color: var(--text-1);
}
.tool-card {
  width: 100%;
  background: var(--surface-solid);
  border: 1px solid var(--border);
  border-radius: 7px;
  padding: 6px 9px;
  font-size: 11.5px;
}
.tool-card summary {
  cursor: pointer;
  display: flex;
  justify-content: space-between;
  color: var(--text-2);
}
.tool-state {
  color: var(--accent);
}
.tool-pre {
  margin: 6px 0 0;
  font-size: 11px;
  color: var(--text-2);
  white-space: pre-wrap;
  overflow-x: auto;
}
.tool-result {
  margin-top: 6px;
  padding-top: 6px;
  border-top: 1px solid var(--border);
}
.chat-error {
  margin: 0;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--c-danger-soft);
  color: var(--c-danger);
  font-size: 12px;
}
</style>
