<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { isInternalAgentNarration, shouldSendOnEnter } from "./agent/chat/chatState";
import InterruptPanel, { type InterruptData } from "./agent/components/InterruptPanel.vue";
import MarkdownContent from "./agent/components/MarkdownContent.vue";
import MessageArtifacts from "./agent/components/MessageArtifacts.vue";
import ApiSettings from "./agent/components/ApiSettings.vue";
import { useChatStore } from "./agent/stores/chat";
import type { useChatRuntime } from "./agent/composables/useChatRuntime";

const props = defineProps<{
  runtime: ReturnType<typeof useChatRuntime>;
  open: boolean;
}>();

const emit = defineEmits<{
  (event: "close"): void;
  (event: "dataMutated"): void;
}>();

const store = useChatStore();
const streamRef = ref<HTMLElement | null>(null);
const showSessions = ref(false);
const showMoreMenu = ref(false);
const showSettings = ref(false);
const showDetails = ref(false);
const wideMode = ref(false);
const draft = ref("");
const isComposing = ref(false);

const isAdmin = computed(() => props.runtime.currentUser.value?.platformAdmin === true);
const isBusy = computed(() => store.isStreaming || store.isResuming);
const interrupt = computed(() => store.interrupt as InterruptData | null);
const visibleMessages = computed(() =>
  store.messages.filter((m) => {
    if (m.role === "assistant" && isInternalAgentNarration(m.content)) return false;
    if (!showDetails.value && m.role === "tool") return false;
    return true;
  }),
);

watch(
  () => [props.open, visibleMessages.value.length, store.interrupt, store.isStreaming],
  async () => {
    if (!props.open) return;
    await nextTick();
    if (streamRef.value) {
      streamRef.value.scrollTop = streamRef.value.scrollHeight;
    }
  },
);

async function handleResume(payload: unknown) {
  await props.runtime.resume(payload);
  if (!store.error) {
    emit("dataMutated");
  }
}

function sendDraft(text?: string) {
  const value = (text ?? draft.value).trim();
  if (!value || isBusy.value || interrupt.value) return;
  if (!text) draft.value = "";
  void props.runtime.send(value);
}

function handleKeydown(event: KeyboardEvent) {
  if (!shouldSendOnEnter(event, isComposing.value)) return;
  event.preventDefault();
  sendDraft();
}
</script>

<template>
  <aside
    class="copilot-drawer"
    :class="{ open: props.open, wide: wideMode }"
    aria-label="消防智能助手"
    :aria-hidden="!props.open"
  >
    <!-- 极简顶栏：会话 + 新对话 + 宽屏切换 + 更多(管理) + 收起 -->
    <header class="drawer-head">
      <div class="head-left">
        <button
          type="button"
          class="session-trigger"
          :class="{ active: showSessions }"
          @click="showSessions = !showSessions; showMoreMenu = false"
        >
          <span>{{ showSettings ? "接口与模型设置" : "智能助手" }}</span>
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <polyline points="6 9 12 15 18 9" />
          </svg>
        </button>
        <span v-if="isBusy" class="busy-badge">分析中</span>
      </div>

      <div class="head-actions">
        <button
          v-if="!showSettings"
          type="button"
          class="icon-btn"
          title="新对话"
          @click="runtime.newSession(); showSessions = false"
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <line x1="12" y1="5" x2="12" y2="19" />
            <line x1="5" y1="12" x2="19" y2="12" />
          </svg>
          <span>新对话</span>
        </button>

        <button
          type="button"
          class="icon-btn"
          :class="{ active: wideMode }"
          :title="wideMode ? '还原标准宽度' : '展开宽屏查看表格'"
          @click="wideMode = !wideMode"
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <polyline points="15 3 21 3 21 9" />
            <polyline points="9 21 3 21 3 15" />
            <line x1="21" y1="3" x2="14" y2="10" />
            <line x1="3" y1="21" x2="10" y2="14" />
          </svg>
          <span>{{ wideMode ? "标准" : "宽屏" }}</span>
        </button>

        <div v-if="isAdmin" class="more-wrap">
          <button
            type="button"
            class="icon-btn icon-only"
            title="更多选项"
            aria-label="更多选项"
            @click="showMoreMenu = !showMoreMenu; showSessions = false"
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <circle cx="12" cy="12" r="1" />
              <circle cx="19" cy="12" r="1" />
              <circle cx="5" cy="12" r="1" />
            </svg>
          </button>
          <div v-if="showMoreMenu" class="more-menu">
            <button type="button" @click="showDetails = !showDetails; showMoreMenu = false">
              {{ showDetails ? "隐藏工具调用过程" : "显示工具调用过程" }}
            </button>
            <button type="button" @click="showSettings = !showSettings; showMoreMenu = false">
              {{ showSettings ? "返回智能对话" : "模型与接口设置" }}
            </button>
          </div>
        </div>

        <button type="button" class="icon-btn icon-only" title="收起面板" aria-label="收起面板" @click="emit('close')">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <line x1="18" y1="6" x2="6" y2="18" />
            <line x1="6" y1="6" x2="18" y2="18" />
          </svg>
        </button>
      </div>
    </header>

    <!-- 历史会话下拉 -->
    <div v-if="showSessions && !showSettings" class="session-dropdown">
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

    <div v-if="showSettings && isAdmin" class="settings-body">
      <ApiSettings />
    </div>

    <template v-else>
      <!-- 文档流对话区：AI 回复去外框，表格独立滚动 -->
      <div ref="streamRef" class="chat-stream" aria-live="polite">
        <div v-if="visibleMessages.length === 0 && !interrupt" class="empty-stage">
          <p class="empty-title">消防智能助手</p>
          <div class="empty-chips">
            <button type="button" class="prompt-chip" @click="sendDraft('生成今日消防值班简报')">今日值班简报</button>
            <button type="button" class="prompt-chip" @click="sendDraft('分析当前高风险楼栋并给出优先处置顺序')">高风险楼栋分析</button>
            <button type="button" class="prompt-chip" @click="sendDraft('汇总各点位配备缺口并帮我起草采购申请')">按缺口起草采购申请</button>
          </div>
        </div>

        <article
          v-for="msg in visibleMessages"
          :key="msg.id"
          class="msg-block"
          :class="`role-${msg.role}`"
        >
          <template v-if="msg.role === 'user'">
            <div class="user-pill">{{ msg.content }}</div>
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
            <div class="assistant-doc">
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

      <!-- 一体化底部输入区 -->
      <footer class="drawer-footer">
        <div class="composer">
          <textarea
            v-model="draft"
            rows="2"
            class="composer-input"
            placeholder="输入查询或业务指令，Enter 发送，Shift+Enter 换行…"
            :disabled="isBusy || Boolean(interrupt)"
            @compositionstart="isComposing = true"
            @compositionend="isComposing = false"
            @keydown="handleKeydown"
          />
          <button
            type="button"
            class="composer-send"
            :disabled="!draft.trim() || isBusy || Boolean(interrupt)"
            @click="sendDraft()"
          >发送</button>
        </div>
      </footer>
    </template>
  </aside>
</template>

<style scoped>
.copilot-drawer {
  position: fixed;
  top: 64px;
  right: 16px;
  bottom: 16px;
  width: min(560px, calc(100vw - 32px));
  background: var(--surface-solid);
  border: 1px solid var(--border-strong);
  border-radius: 14px;
  box-shadow: var(--shadow-lg);
  display: flex;
  flex-direction: column;
  z-index: 25;
  transform: translateX(calc(100% + 28px));
  opacity: 0;
  pointer-events: none;
  transition: transform 0.24s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.2s ease, width 0.22s ease;
  overflow: hidden;
}
.copilot-drawer.open {
  transform: translateX(0);
  opacity: 1;
  pointer-events: auto;
}
.copilot-drawer.wide {
  width: min(780px, calc(100vw - 32px));
}

.drawer-head {
  height: 48px;
  padding: 0 14px;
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
.session-trigger {
  border: 0;
  background: transparent;
  color: var(--text-1);
  font-size: 13.5px;
  font-weight: 600;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 7px;
  border-radius: 6px;
  cursor: pointer;
}
.session-trigger:hover,
.session-trigger.active {
  background: var(--surface-2);
}
.busy-badge {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent);
}
.head-actions {
  display: flex;
  align-items: center;
  gap: 4px;
}
.icon-btn {
  border: 0;
  background: transparent;
  color: var(--text-2);
  padding: 5px 8px;
  border-radius: 6px;
  font-size: 12px;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  transition: background 0.15s, color 0.15s;
}
.icon-btn:hover,
.icon-btn.active {
  background: var(--surface-2);
  color: var(--text-1);
}
.icon-btn.icon-only {
  padding: 6px;
}

.more-wrap {
  position: relative;
}
.more-menu {
  position: absolute;
  top: calc(100% + 6px);
  right: 0;
  min-width: 152px;
  background: var(--surface-solid);
  border: 1px solid var(--border-strong);
  border-radius: 8px;
  padding: 4px;
  box-shadow: var(--shadow-lg);
  display: flex;
  flex-direction: column;
  z-index: 30;
}
.more-menu button {
  border: 0;
  background: transparent;
  color: var(--text-1);
  text-align: left;
  padding: 7px 10px;
  border-radius: 6px;
  font-size: 12px;
  cursor: pointer;
}
.more-menu button:hover {
  background: var(--surface-2);
}

.session-dropdown {
  max-height: 190px;
  overflow-y: auto;
  border-bottom: 1px solid var(--border);
  padding: 8px 12px;
  display: flex;
  flex-direction: column;
  gap: 3px;
  background: var(--surface-2);
}
.session-item {
  border: 0;
  background: transparent;
  color: var(--text-2);
  text-align: left;
  padding: 6px 9px;
  border-radius: 6px;
  font-size: 12.5px;
  cursor: pointer;
}
.session-item:hover,
.session-item.current {
  background: var(--surface-solid);
  color: var(--text-1);
}

.settings-body {
  flex: 1;
  overflow-y: auto;
  padding: 16px;
}

.chat-stream {
  flex: 1;
  overflow-y: auto;
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  scrollbar-width: thin;
}
.chat-stream::-webkit-scrollbar { width: 6px; }
.chat-stream::-webkit-scrollbar-thumb {
  background: var(--border-strong);
  border-radius: 999px;
}

.empty-stage {
  margin: auto 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 24px 0;
}
.empty-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--text-1);
}
.empty-chips {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
}
.prompt-chip {
  border: 1px solid var(--border);
  background: var(--surface-2);
  color: var(--text-2);
  padding: 6px 12px;
  border-radius: 999px;
  font-size: 12px;
  cursor: pointer;
}
.prompt-chip:hover {
  border-color: var(--border-strong);
  color: var(--text-1);
}
.empty-note {
  margin: 8px 0;
  text-align: center;
  font-size: 12px;
  color: var(--text-3);
}

.msg-block {
  display: flex;
  flex-direction: column;
}
.msg-block.role-user {
  align-items: flex-end;
}
.user-pill {
  max-width: 82%;
  padding: 8px 13px;
  border-radius: 12px 12px 4px 12px;
  background: var(--accent-soft);
  color: var(--text-1);
  font-size: 13px;
  line-height: 1.55;
  word-break: break-word;
}
/* 文档流排版：去掉多余外框，最大化阅读宽度 */
.assistant-doc {
  width: 100%;
  padding: 2px 0 8px;
  border-bottom: 1px solid var(--border);
}
.msg-block:last-of-type .assistant-doc {
  border-bottom: 0;
}

.tool-card {
  width: 100%;
  background: var(--surface-2);
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 7px 11px;
  font-size: 12px;
}
.tool-card summary {
  cursor: pointer;
  display: flex;
  justify-content: space-between;
  color: var(--text-2);
}
.tool-state { color: var(--accent); }
.tool-pre {
  margin: 6px 0 0;
  font-size: 11px;
  color: var(--text-2);
  white-space: pre-wrap;
  overflow-x: auto;
}
.tool-result {
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px solid var(--border);
}

.chat-error {
  margin: 0;
  padding: 9px 12px;
  border-radius: 8px;
  background: var(--c-danger-soft);
  color: var(--c-danger);
  font-size: 12.5px;
}

.drawer-footer {
  padding: 12px 16px 14px;
  border-top: 1px solid var(--border);
  background: var(--surface-solid);
  flex-shrink: 0;
}
.composer {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 8px 10px 8px 12px;
  border: 1px solid var(--border-strong);
  border-radius: 10px;
  background: var(--surface-2);
}
.composer:focus-within {
  border-color: var(--accent);
}
.composer-input {
  flex: 1;
  border: 0;
  background: transparent;
  color: var(--text-1);
  font-family: inherit;
  font-size: 13px;
  line-height: 1.5;
  resize: none;
  outline: none;
  max-height: 120px;
}
.composer-input::placeholder { color: var(--text-3); }
.composer-send {
  border: 0;
  background: var(--accent);
  color: #fff;
  padding: 6px 14px;
  border-radius: 7px;
  font-size: 12.5px;
  font-weight: 500;
  cursor: pointer;
  flex-shrink: 0;
}
.composer-send:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
</style>
