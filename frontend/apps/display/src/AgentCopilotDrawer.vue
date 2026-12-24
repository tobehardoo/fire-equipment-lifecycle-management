<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import {
  describeToolActivity,
  isInternalAgentNarration,
  shouldSendOnEnter,
} from "./agent/chat/chatState";
import InterruptPanel, { type InterruptData } from "./agent/components/InterruptPanel.vue";
import MarkdownContent from "./agent/components/MarkdownContent.vue";
import MessageArtifacts from "./agent/components/MessageArtifacts.vue";
import ApiSettings from "./agent/components/ApiSettings.vue";
import { useChatStore, type ChatMessage } from "./agent/stores/chat";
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
const showArchived = ref(false);
const showMoreMenu = ref(false);
const showSettings = ref(false);
const showDetails = ref(false);
const wideMode = ref(false);
const draft = ref("");
const isComposing = ref(false);

const isAdmin = computed(() => props.runtime.currentUser.value?.platformAdmin === true);
const isRunning = computed(() => props.runtime.hasActiveChat.value);
const interrupt = computed(() => store.interrupt as InterruptData | null);
const queued = computed(() => props.runtime.queuedMessages.value);
const queuePaused = computed(() => props.runtime.queuePaused.value);
const liveActivity = computed(() => props.runtime.liveActivity.value);

const visibleMessages = computed(() =>
  store.messages.filter((m) => {
    if (m.role === "assistant" && isInternalAgentNarration(m.content)) return false;
    return true;
  }),
);

interface TurnBlock {
  id: string;
  user: ChatMessage | null;
  steps: ChatMessage[];
  final: ChatMessage | null;
  artifacts: ChatMessage[];
  isActive: boolean;
  collapsed: boolean;
}

const turns = computed<TurnBlock[]>(() => {
  const list = visibleMessages.value;
  if (list.length === 0) return [];
  const groups: Array<{ user: ChatMessage | null; body: ChatMessage[] }> = [];
  for (const msg of list) {
    if (msg.role === "user") {
      groups.push({ user: msg, body: [] });
    } else if (groups.length === 0) {
      groups.push({ user: null, body: [msg] });
    } else {
      groups[groups.length - 1]!.body.push(msg);
    }
  }
  return groups.map((group, gIdx) => {
    const isActive = gIdx === groups.length - 1 && isRunning.value;
    const body = group.body;
    let finalMsg: ChatMessage | null = null;
    let steps = body;
    // 只有当前轮已输出完成（不再流式/执行）且末尾是助手正文时，才将前面的过程自动折叠。
    if (!isActive && body.length > 0) {
      const last = body[body.length - 1]!;
      if (last.role === "assistant") {
        finalMsg = last;
        steps = body.slice(0, -1);
      }
    }
    const artifacts = steps.filter(
      (m) => m.role === "delegation" && (m.result || m.visualization || m.report),
    );
    const hasUnfinishedOrFailedAsync = steps.some((m) => {
      if (m.role !== "delegation" || m.toolName !== "start_async_task") return false;
      if (m.toolStatus === "failed" || m.deliveryStatus === "retryable") return true;
      return !(m.deliveryStatus === "delivered" || m.result || m.report || m.visualization);
    });
    return {
      id: group.user?.id || body[0]?.id || `turn-${gIdx}`,
      user: group.user,
      steps,
      final: finalMsg,
      artifacts,
      isActive,
      // 有后台任务未完成或失败时保持展开，不把红点/进度藏在折叠里。
      collapsed: Boolean(finalMsg && steps.length > 0 && !hasUnfinishedOrFailedAsync),
    };
  });
});

function resolveStepStatus(
  msg: ChatMessage,
  idx: number,
  turn: TurnBlock,
): "calling" | "pending" | "done" | "failed" {
  if (msg.toolStatus === "failed" || msg.deliveryStatus === "retryable") return "failed";
  if (msg.role === "delegation" && msg.toolName === "start_async_task") {
    if (msg.deliveryStatus === "delivered" || msg.result || msg.report || msg.visualization) {
      return "done";
    }
    return "pending";
  }
  const hasLaterOutput = idx < turn.steps.length - 1 || Boolean(turn.final);
  if (hasLaterOutput || !turn.isActive) return "done";
  return msg.toolStatus === "pending" ? "pending" : "calling";
}

function stepCountLabel(turn: TurnBlock): string {
  const toolCount = turn.steps.filter((m) => m.role === "tool" || m.role === "delegation").length;
  const count = toolCount || turn.steps.length;
  const hasFailed = turn.steps.some((m, i) => resolveStepStatus(m, i, turn) === "failed");
  if (hasFailed) return `任务未完成 · ${count} 步`;
  const hasPendingAsync = turn.steps.some(
    (m, i) =>
      m.role === "delegation"
      && m.toolName === "start_async_task"
      && resolveStepStatus(m, i, turn) === "pending",
  );
  return hasPendingAsync ? `执行过程 · ${count} 步（后台任务生成中）` : `已完成 · ${count} 步`;
}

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
  if (!value) return;
  if (!text) draft.value = "";
  if (interrupt.value && !isRunning.value) {
    void props.runtime.discardInterruptAndSend(value);
    return;
  }
  void props.runtime.send(value);
}

function editQueuedItem(id: string) {
  const text = props.runtime.editQueued(id);
  if (text) draft.value = text;
}

function toggleArchived(next: boolean) {
  showArchived.value = next;
  if (next) {
    void props.runtime.loadArchivedSessions();
  }
}

function handleKeydown(event: KeyboardEvent) {
  if (!shouldSendOnEnter(event, isComposing.value)) return;
  event.preventDefault();
  if (!draft.value.trim()) return;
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
    <!-- 极简顶栏 -->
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
        <span v-if="liveActivity" class="activity-pill" role="status">
          <i v-if="isRunning" class="spinner-dot" aria-hidden="true" />
          <span>{{ liveActivity }}</span>
        </span>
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

    <!-- 历史会话下拉（支持归档与恢复，前台不提供物理删除） -->
    <div v-if="showSessions && !showSettings" class="session-dropdown">
      <div class="session-tabs">
        <button type="button" class="session-tab" :class="{ active: !showArchived }" @click="toggleArchived(false)">
          进行中 ({{ runtime.sessions.value.length }})
        </button>
        <button type="button" class="session-tab" :class="{ active: showArchived }" @click="toggleArchived(true)">
          已归档
        </button>
      </div>
      <template v-if="!showArchived">
        <div
          v-for="item in runtime.sessions.value"
          :key="item.threadId"
          class="session-row"
          :class="{ current: item.threadId === runtime.threadId.value }"
        >
          <button
            type="button"
            class="session-item"
            @click="runtime.selectSession(item.threadId); showSessions = false"
          >
            <span>{{ item.title || "未命名会话" }}</span>
          </button>
          <button
            type="button"
            class="session-action"
            title="归档会话"
            :disabled="isRunning"
            @click.stop="runtime.archiveSession(item.threadId)"
          >
            归档
          </button>
        </div>
        <p v-if="runtime.sessions.value.length === 0" class="empty-note">暂无进行中会话</p>
      </template>
      <template v-else>
        <div
          v-for="item in runtime.archivedSessions.value"
          :key="item.threadId"
          class="session-row"
        >
          <span class="session-item archived-title">{{ item.title || "未命名会话" }}</span>
          <button
            type="button"
            class="session-action restore"
            title="恢复会话"
            :disabled="isRunning"
            @click.stop="runtime.restoreSession(item.threadId)"
          >
            恢复
          </button>
        </div>
        <p v-if="runtime.archivedSessions.value.length === 0" class="empty-note">暂无已归档会话</p>
      </template>
    </div>

    <div v-if="showSettings && isAdmin" class="settings-body">
      <ApiSettings />
    </div>

    <template v-else>
      <!-- 文档流对话区：默认用极简活动时间线替代 raw JSON 工具卡片 -->
      <div ref="streamRef" class="chat-stream" aria-live="polite">
        <div v-if="visibleMessages.length === 0 && !interrupt" class="empty-stage">
          <p class="empty-title">消防智能助手</p>
          <div class="empty-chips">
            <button type="button" class="prompt-chip" @click="sendDraft('生成今日消防值班简报')">今日值班简报</button>
            <button type="button" class="prompt-chip" @click="sendDraft('分析当前高风险楼栋并给出优先处置顺序')">高风险楼栋分析</button>
            <button type="button" class="prompt-chip" @click="sendDraft('汇总各点位配备缺口并帮我起草采购申请')">按缺口起草采购申请</button>
          </div>
        </div>

        <section v-for="turn in turns" :key="turn.id" class="turn-block">
          <div v-if="turn.user" class="msg-block role-user">
            <div class="user-pill">{{ turn.user.content }}</div>
          </div>

          <!-- 完成后自动折叠前面的过程步骤；执行中按真实时序逐条展开 -->
          <details
            v-if="turn.collapsed"
            class="turn-steps"
            :open="showDetails"
          >
            <summary class="turn-steps-summary">
              <span class="steps-label">{{ stepCountLabel(turn) }}</span>
            </summary>
            <div class="turn-steps-body">
              <template v-for="(msg, sIdx) in turn.steps" :key="msg.id">
                <details
                  v-if="msg.role === 'tool' || msg.role === 'delegation'"
                  class="activity-row"
                  :class="resolveStepStatus(msg, sIdx, turn)"
                  :open="showDetails && Boolean(msg.args)"
                >
                  <summary class="activity-summary">
                    <i
                      class="activity-dot"
                      :class="{
                        running: resolveStepStatus(msg, sIdx, turn) === 'calling' || resolveStepStatus(msg, sIdx, turn) === 'pending',
                        failed: resolveStepStatus(msg, sIdx, turn) === 'failed',
                        done: resolveStepStatus(msg, sIdx, turn) === 'done',
                      }"
                      aria-hidden="true"
                    />
                    <span class="activity-text">
                      {{ describeToolActivity(msg.toolName, resolveStepStatus(msg, sIdx, turn), msg.subagentName) }}
                    </span>
                    <button
                      v-if="msg.deliveryStatus === 'retryable'"
                      type="button"
                      class="inline-retry"
                      @click.prevent="runtime.retryTask(msg)"
                    >重试</button>
                  </summary>
                  <div class="activity-detail">
                    <div v-if="showDetails && msg.toolName" class="detail-meta">工具：{{ msg.toolName }}</div>
                    <pre v-if="showDetails && msg.args" class="tool-pre">{{ msg.args }}</pre>
                    <div v-if="showDetails && msg.result && msg.role !== 'delegation'" class="tool-result">
                      <MarkdownContent :content="msg.result" />
                    </div>
                    <MessageArtifacts v-if="msg.role !== 'delegation'" :visualization="msg.visualization" :report="msg.report" />
                  </div>
                </details>
                <div v-else class="assistant-step-note">
                  <MarkdownContent v-if="msg.content" :content="msg.content" />
                </div>
              </template>
            </div>
          </details>

          <template v-else>
            <template v-for="(msg, sIdx) in turn.steps" :key="msg.id">
              <details
                v-if="msg.role === 'tool' || msg.role === 'delegation'"
                class="activity-row"
                :class="resolveStepStatus(msg, sIdx, turn)"
                :open="showDetails && Boolean(msg.args)"
              >
                <summary class="activity-summary">
                  <i
                    class="activity-dot"
                    :class="{
                      running: resolveStepStatus(msg, sIdx, turn) === 'calling' || resolveStepStatus(msg, sIdx, turn) === 'pending',
                      failed: resolveStepStatus(msg, sIdx, turn) === 'failed',
                      done: resolveStepStatus(msg, sIdx, turn) === 'done',
                    }"
                    aria-hidden="true"
                  />
                  <span class="activity-text">
                    {{ describeToolActivity(msg.toolName, resolveStepStatus(msg, sIdx, turn), msg.subagentName) }}
                  </span>
                  <span v-if="msg.turnState" class="turn-tag">
                    {{ msg.turnState === "stopped" ? "已停止" : "已打断" }}
                  </span>
                  <button
                    v-if="msg.deliveryStatus === 'retryable'"
                    type="button"
                    class="inline-retry"
                    @click.prevent="runtime.retryTask(msg)"
                  >重试</button>
                </summary>
                <div class="activity-detail">
                  <div v-if="showDetails && msg.toolName" class="detail-meta">工具：{{ msg.toolName }}</div>
                  <pre v-if="showDetails && msg.args" class="tool-pre">{{ msg.args }}</pre>
                  <div v-if="showDetails && msg.result && msg.role !== 'delegation'" class="tool-result">
                    <MarkdownContent :content="msg.result" />
                  </div>
                  <MessageArtifacts v-if="msg.role !== 'delegation'" :visualization="msg.visualization" :report="msg.report" />
                </div>
              </details>
              <div v-else class="assistant-doc">
                <MarkdownContent v-if="msg.content" :content="msg.content" />
                <MessageArtifacts :visualization="msg.visualization" :report="msg.report" />
                <div v-if="msg.turnState" class="turn-state-line">
                  {{ msg.turnState === "stopped" ? "已停止" : "已打断" }}
                </div>
              </div>
            </template>
          </template>

          <!-- 异步任务交付的正文、图表和报告始终平铺在主流程中，不随过程折叠隐藏 -->
          <div
            v-for="art in turn.artifacts"
            :key="`art-${art.id}`"
            class="artifact-inline assistant-doc"
          >
            <MarkdownContent v-if="art.result" :content="art.result" />
            <MessageArtifacts :visualization="art.visualization" :report="art.report" />
          </div>

          <div v-if="turn.final" class="assistant-doc">
            <MarkdownContent v-if="turn.final.content" :content="turn.final.content" />
            <MessageArtifacts :visualization="turn.final.visualization" :report="turn.final.report" />
            <div v-if="turn.final.turnState" class="turn-state-line">
              {{ turn.final.turnState === "stopped" ? "已停止" : "已打断" }}
            </div>
          </div>
        </section>

        <!-- 实时活动提示行 -->
        <div v-if="isRunning" class="live-line" role="status">
          <i class="spinner-dot" aria-hidden="true" />
          <span>{{ liveActivity || "正在处理…" }}</span>
        </div>

        <InterruptPanel
          v-if="interrupt"
          :interrupt-data="interrupt"
          :submitting="store.isResuming"
          @resume="handleResume"
        />

        <p v-if="store.error" class="chat-error" role="alert">{{ store.error }}</p>
      </div>

      <!-- 一体化底部输入区：排队托盘 + Codex/Antigravity 动态发送/停止按钮 -->
      <footer class="drawer-footer">
        <!-- 排队托盘 -->
        <div v-if="queued.length > 0" class="queue-tray" aria-label="待发送消息队列">
          <div class="queue-head">
            <span>{{ queuePaused ? `队列已暂停（${queued.length}）` : `排队中（${queued.length}）` }}</span>
            <button v-if="queuePaused && !isRunning" type="button" class="queue-resume" @click="runtime.resumeQueue()">
              继续发送
            </button>
          </div>
          <div v-for="(item, idx) in queued" :key="item.id" class="queue-item">
            <div class="queue-order">
              <span class="queue-index">{{ idx + 1 }}</span>
              <button type="button" class="q-icon" title="上移" :disabled="idx === 0" @click="runtime.moveQueued(item.id, -1)">↑</button>
              <button type="button" class="q-icon" title="下移" :disabled="idx === queued.length - 1" @click="runtime.moveQueued(item.id, 1)">↓</button>
            </div>
            <span class="queue-text">{{ item.content }}</span>
            <div class="queue-actions">
              <button type="button" class="q-btn accent" @click="runtime.sendQueuedNow(item.id)">立即发送</button>
              <button type="button" class="q-btn" @click="editQueuedItem(item.id)">编辑</button>
              <button type="button" class="q-btn" @click="runtime.removeQueued(item.id)">移除</button>
            </div>
          </div>
        </div>

        <div v-if="interrupt && !isRunning && draft.trim()" class="interrupt-hint">
          <span>当前有待确认操作，直接发送将放弃上一操作并开启新回合。</span>
        </div>

        <div class="composer">
          <textarea
            v-model="draft"
            rows="2"
            class="composer-input"
            :placeholder="isRunning ? '输入新指令可加入排队…' : '输入查询或业务指令，Enter 发送，Shift+Enter 换行…'"
            @compositionstart="isComposing = true"
            @compositionend="isComposing = false"
            @keydown="handleKeydown"
          />

          <div class="composer-controls">
            <!-- 执行中且输入框有文字：左侧额外显示轻量「■ 停止」按钮 -->
            <button
              v-if="isRunning && draft.trim()"
              type="button"
              class="round-btn stop-btn subtle"
              title="停止当前任务"
              aria-label="停止当前任务"
              @click="runtime.stop('stopped')"
            >
              <svg width="11" height="11" viewBox="0 0 12 12" fill="currentColor" aria-hidden="true">
                <rect x="2" y="2" width="8" height="8" rx="1.6" />
              </svg>
            </button>

            <!-- 执行中且输入框为空：主按钮变为「■ 停止」 -->
            <button
              v-if="isRunning && !draft.trim()"
              type="button"
              class="round-btn stop-btn"
              title="停止当前任务"
              aria-label="停止当前任务"
              @click="runtime.stop('stopped')"
            >
              <svg width="12" height="12" viewBox="0 0 12 12" fill="currentColor" aria-hidden="true">
                <rect x="2" y="2" width="8" height="8" rx="1.6" />
              </svg>
            </button>

            <!-- 空闲态或输入中：主按钮为「↑ 发送 / 加入队列」 -->
            <button
              v-else
              type="button"
              class="round-btn send-btn"
              :title="isRunning ? '加入排队' : interrupt ? '放弃待确认并发送' : '发送'"
              :aria-label="isRunning ? '加入排队' : interrupt ? '放弃待确认并发送' : '发送'"
              :disabled="!draft.trim()"
              @click="sendDraft()"
            >
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                <line x1="12" y1="19" x2="12" y2="5" />
                <polyline points="5 12 12 5 19 12" />
              </svg>
            </button>
          </div>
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
.copilot-drawer.open { transform: translateX(0); opacity: 1; pointer-events: auto; }
.copilot-drawer.wide { width: min(780px, calc(100vw - 32px)); }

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
.head-left { display: flex; align-items: center; gap: 8px; min-width: 0; }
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
  flex-shrink: 0;
}
.session-trigger:hover, .session-trigger.active { background: var(--surface-2); }

.activity-pill {
  font-size: 11px;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--accent-soft);
  color: var(--accent);
  display: inline-flex;
  align-items: center;
  gap: 5px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

@keyframes spin { to { transform: rotate(360deg); } }
.spinner-dot {
  width: 10px;
  height: 10px;
  border: 1.6px solid currentColor;
  border-right-color: transparent;
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
  flex-shrink: 0;
}

.head-actions { display: flex; align-items: center; gap: 4px; flex-shrink: 0; }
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
}
.icon-btn:hover, .icon-btn.active { background: var(--surface-2); color: var(--text-1); }
.icon-btn.icon-only { padding: 6px; }

.more-wrap { position: relative; }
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
.more-menu button:hover { background: var(--surface-2); }

.session-dropdown {
  max-height: 240px;
  overflow-y: auto;
  border-bottom: 1px solid var(--border);
  padding: 8px 12px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  background: var(--surface-2);
}
.session-tabs {
  display: flex;
  gap: 6px;
  padding-bottom: 6px;
  margin-bottom: 2px;
  border-bottom: 1px solid var(--border);
}
.session-tab {
  border: 0;
  background: transparent;
  color: var(--text-2);
  font-size: 11.5px;
  padding: 3px 8px;
  border-radius: 5px;
  cursor: pointer;
}
.session-tab.active {
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 600;
}
.session-row {
  display: flex;
  align-items: center;
  gap: 6px;
  border-radius: 6px;
  padding-right: 4px;
}
.session-row:hover { background: var(--surface-3, rgba(128, 128, 128, 0.08)); }
.session-row.current { background: var(--accent-soft); }
.session-action {
  border: 0;
  background: transparent;
  color: var(--text-3);
  font-size: 11px;
  padding: 3px 6px;
  border-radius: 4px;
  cursor: pointer;
  flex-shrink: 0;
  opacity: 0.72;
}
.session-action:hover { background: var(--surface-2); color: var(--text-1); opacity: 1; }
.session-action.restore { color: var(--accent); opacity: 1; }
.session-action:disabled { opacity: 0.35; cursor: not-allowed; }
.archived-title { color: var(--text-2); cursor: default; }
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
.session-item:hover, .session-item.current { background: var(--surface-solid); color: var(--text-1); }

.settings-body { flex: 1; overflow-y: auto; padding: 16px; }

.chat-stream {
  flex: 1;
  overflow-y: auto;
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  scrollbar-width: thin;
}
.chat-stream::-webkit-scrollbar { width: 6px; }
.chat-stream::-webkit-scrollbar-thumb { background: var(--border-strong); border-radius: 999px; }

.empty-stage {
  margin: auto 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 24px 0;
}
.empty-title { margin: 0; font-size: 15px; font-weight: 600; color: var(--text-1); }
.empty-chips { display: flex; flex-wrap: wrap; justify-content: center; gap: 8px; }
.prompt-chip {
  border: 1px solid var(--border);
  background: var(--surface-2);
  color: var(--text-2);
  padding: 6px 12px;
  border-radius: 999px;
  font-size: 12px;
  cursor: pointer;
}
.prompt-chip:hover { border-color: var(--border-strong); color: var(--text-1); }
.empty-note { margin: 8px 0; text-align: center; font-size: 12px; color: var(--text-3); }

.turn-block {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.turn-steps {
  border-left: 2px solid var(--border);
  padding-left: 10px;
}
.turn-steps-summary {
  cursor: pointer;
  color: var(--text-3);
  font-size: 12px;
  list-style: none;
  padding: 2px 6px;
  margin-left: -6px;
  border-radius: 5px;
  outline: none;
  user-select: none;
  width: fit-content;
}
.turn-steps-summary:focus-visible {
  box-shadow: 0 0 0 2px var(--accent-soft);
}
.turn-steps-summary::-webkit-details-marker { display: none; }
.turn-steps-summary::before {
  content: "▸ ";
  display: inline-block;
}
.turn-steps[open] > .turn-steps-summary::before {
  content: "▾ ";
}
.turn-steps-summary:hover { color: var(--text-1); }
.turn-steps-body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: 6px;
}
.assistant-step-note {
  font-size: 12.5px;
  color: var(--text-2);
  padding-left: 2px;
}

.msg-block { display: flex; flex-direction: column; }
.msg-block.role-user { align-items: flex-end; margin-top: 6px; }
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

/* 极简活动时间线 */
.activity-row {
  padding: 2px 0;
  font-size: 12.5px;
  color: var(--text-2);
}
.activity-summary {
  list-style: none;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 2px 4px;
  border-radius: 6px;
}
.activity-summary::-webkit-details-marker { display: none; }
.activity-summary:hover { background: var(--surface-2); color: var(--text-1); }

.activity-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--text-3);
  flex-shrink: 0;
}
.activity-dot.done { background: var(--c-ok); }
.activity-dot.failed { background: var(--c-danger); }
@keyframes pulseDot { 50% { opacity: 0.35; } }
.activity-dot.running {
  background: var(--accent);
  animation: pulseDot 1.1s ease-in-out infinite;
}
.activity-text { line-height: 1.4; }
.turn-tag {
  font-size: 11px;
  padding: 0 6px;
  border-radius: 4px;
  background: var(--surface-2);
  color: var(--text-3);
}
.inline-retry {
  border: 1px solid var(--border-strong);
  background: transparent;
  color: var(--accent);
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 4px;
  cursor: pointer;
}
.activity-detail {
  margin: 6px 0 4px 15px;
  padding: 8px 10px;
  border-left: 2px solid var(--border);
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.detail-meta { font-size: 11px; color: var(--text-3); }
.tool-pre {
  margin: 0;
  font-size: 11px;
  color: var(--text-2);
  white-space: pre-wrap;
  overflow-x: auto;
}
.tool-result { font-size: 12.5px; }
.artifact-inline { margin-top: 4px; }

.assistant-doc {
  width: 100%;
  padding: 2px 0 8px;
}
.turn-state-line {
  margin-top: 6px;
  font-size: 11.5px;
  color: var(--text-3);
}
.live-line {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: var(--text-2);
  padding: 2px 4px;
}

.chat-error {
  margin: 0;
  padding: 9px 12px;
  border-radius: 8px;
  background: var(--c-danger-soft);
  color: var(--c-danger);
  font-size: 12.5px;
}

/* 底部排队托盘 + 输入框 */
.drawer-footer {
  padding: 10px 14px 14px;
  border-top: 1px solid var(--border);
  background: var(--surface-solid);
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex-shrink: 0;
}
.queue-tray {
  border: 1px solid var(--border);
  border-radius: 9px;
  background: var(--surface-2);
  padding: 7px 9px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.queue-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 11px;
  color: var(--text-3);
}
.queue-resume {
  border: 0;
  background: var(--accent-soft);
  color: var(--accent);
  font-size: 11px;
  font-weight: 500;
  padding: 2px 8px;
  border-radius: 5px;
  cursor: pointer;
}
.queue-item {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  padding: 4px 6px;
  border-radius: 6px;
  background: var(--surface-solid);
  border: 1px solid var(--border);
}
.queue-order { display: inline-flex; align-items: center; gap: 2px; flex-shrink: 0; }
.queue-index { font-size: 11px; color: var(--text-3); min-width: 14px; text-align: center; }
.q-icon {
  border: 0;
  background: transparent;
  color: var(--text-2);
  cursor: pointer;
  padding: 0 3px;
  font-size: 11px;
}
.q-icon:disabled { opacity: 0.3; cursor: not-allowed; }
.queue-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--text-1);
}
.queue-actions { display: inline-flex; align-items: center; gap: 4px; flex-shrink: 0; }
.q-btn {
  border: 1px solid var(--border);
  background: transparent;
  color: var(--text-2);
  font-size: 11px;
  padding: 2px 6px;
  border-radius: 5px;
  cursor: pointer;
}
.q-btn:hover { border-color: var(--border-strong); color: var(--text-1); }
.q-btn.accent {
  border-color: transparent;
  background: var(--accent-soft);
  color: var(--accent);
  font-weight: 500;
}

.interrupt-hint {
  font-size: 11.5px;
  color: var(--c-warn);
  padding: 0 4px;
}

.composer {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  padding: 8px 10px 8px 12px;
  border: 1px solid var(--border-strong);
  border-radius: 12px;
  background: var(--surface-2);
}
.composer:focus-within { border-color: var(--accent); }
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

.composer-controls {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}
.round-btn {
  width: 32px;
  height: 32px;
  border-radius: 999px;
  border: 0;
  display: grid;
  place-items: center;
  cursor: pointer;
  transition: transform 0.12s ease, opacity 0.15s ease, background 0.15s ease;
}
.round-btn:active { transform: scale(0.94); }
.send-btn {
  background: var(--accent);
  color: #fff;
}
.send-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}
.stop-btn {
  background: var(--text-1);
  color: var(--surface-solid);
}
.stop-btn.subtle {
  background: var(--surface-solid);
  color: var(--text-1);
  border: 1px solid var(--border-strong);
}
</style>
