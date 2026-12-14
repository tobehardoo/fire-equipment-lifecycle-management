<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from "vue";
import ApiSettings from "./components/ApiSettings.vue";
import InterruptPanel from "./components/InterruptPanel.vue";
import MarkdownContent from "./components/MarkdownContent.vue";
import MessageArtifacts from "./components/MessageArtifacts.vue";
import type { Session } from "./api/chat";
import { useChatStore, type ChatMessage } from "./stores/chat";
import { useChatRuntime } from "./composables/useChatRuntime";
import { isInternalAgentNarration, shouldSendOnEnter, userVisibleAssistantContent } from "./chat/chatState";

const store = useChatStore();
const runtime = useChatRuntime();
const draft = ref("");
const detailed = ref(false);
const settingsOpen = ref(false);
const sessionMenu = ref<string | null>(null);
const sessionAction = ref<{ kind: "rename" | "delete"; session: Session } | null>(null);
const titleDraft = ref("");
const titleInput = ref<HTMLInputElement | null>(null);

const THEME_STORAGE_KEY = "fe_agent_theme";
const isDark = ref(false);
try {
  isDark.value = typeof localStorage !== "undefined" && localStorage.getItem(THEME_STORAGE_KEY) === "dark";
} catch {
  isDark.value = false;
}

function toggleTheme() {
  isDark.value = !isDark.value;
  try {
    if (typeof localStorage !== "undefined") {
      localStorage.setItem(THEME_STORAGE_KEY, isDark.value ? "dark" : "light");
    }
  } catch {
    // 隐私模式忽略
  }
}

const quickPrompts = [
  "台账里哪台器材最急需要处理？",
  "汇总当前各楼栋的器材配备缺口",
  "帮我起草一份灭火器补采申请",
];

const interruptData = computed(() => store.interrupt as any);
// 模板里统一读这些 computed，避免 Pinia/composable 中 ref 的自动解包层级不一致
const sessions = computed(() => runtime.sessions.value);
const user = computed(() => runtime.currentUser.value);
const isAdmin = computed(() => user.value?.platformAdmin === true);
const showDetails = computed(() => isAdmin.value && detailed.value);
const thread = computed(() => runtime.threadId.value);
const checking = computed(() => runtime.isChecking.value);
const busy = computed(() => runtime.isBusy.value);
const chatting = computed(() => runtime.hasActiveChat.value);
const streaming = computed(() => store.isStreaming);
const resuming = computed(() => store.isResuming);
const messages = computed(() =>
  store.messages
    .filter((m) => m.role !== "assistant" || !isInternalAgentNarration(m.content))
    .filter((m) => {
      if (m.toolName === "check_async_task" || m.toolName === "list_async_tasks") return false;
      return showDetails.value || m.role !== "tool" || Boolean(m.visualization || m.report);
    })
    .map((m) =>
      m.role === "assistant"
        ? { ...m, content: userVisibleAssistantContent(m.content ?? "") }
        : m,
    ),
);
const errorText = computed(() => store.error);

const progressText = computed(() => {
  const pending = store.messages.filter((m) => m.toolStatus === "calling" || m.toolStatus === "pending").at(-1);
  if (pending?.asyncTaskId) return "后台分析正在生成";
  if (pending?.toolName?.includes("regulation")) return "正在查阅法规";
  if (pending?.toolName && /(?:equipment|inspection|risk_report|location)/.test(pending.toolName)) {
    return "正在查询台账";
  }
  if (streaming.value || chatting.value) return "Agent 正在处理…";
  if (busy.value) return "正在打开会话…";
  return user.value ? "就绪" : "未登录";
});

const statusKind = computed(() => {
  if (!user.value) return "idle";
  if (streaming.value || chatting.value || busy.value) return "working";
  return "ready";
});

const userInitial = computed(() => (user.value?.username ?? "U").slice(0, 1).toUpperCase());

function taskStatus(message: ChatMessage): string {
  if (message.deliveryStatus === "retryable") return "等待同步";
  if (message.deliveryStatus === "pending") return "生成中";
  if (message.toolStatus === "failed") return "失败";
  if (message.toolStatus === "done") return "完成";
  return "处理中";
}

const canSend = computed(
  () => thread.value && draft.value.trim().length > 0 && !busy.value && !store.interrupt,
);

function recheckAuthOnFocus() {
  if (!user.value && !checking.value) {
    void runtime.bootstrap();
  }
}

onMounted(() => {
  void runtime.bootstrap();
  window.addEventListener("focus", recheckAuthOnFocus);
});
onUnmounted(() => {
  window.removeEventListener("focus", recheckAuthOnFocus);
});
watch([() => user.value?.userId, isAdmin], () => {
  detailed.value = false;
  settingsOpen.value = false;
  sessionAction.value = null;
  sessionMenu.value = null;
});

function openSessionAction(kind: "rename" | "delete", session: Session) {
  sessionMenu.value = null;
  store.error = "";
  sessionAction.value = { kind, session };
  titleDraft.value = session.title;
  if (kind === "rename") void nextTick(() => titleInput.value?.select());
}

async function confirmSessionAction() {
  const action = sessionAction.value;
  if (!action || busy.value) return;
  const ok = action.kind === "rename"
    ? await runtime.renameSession(action.session.threadId, titleDraft.value)
    : await runtime.deleteSession(action.session.threadId);
  if (ok) sessionAction.value = null;
}

function chooseSession(id: string) {
  sessionMenu.value = null;
  settingsOpen.value = false;
  return runtime.selectSession(id);
}

function newSession() {
  sessionMenu.value = null;
  settingsOpen.value = false;
  return runtime.newSession();
}

function submit() {
  if (!canSend.value) return;
  const content = draft.value.trim();
  draft.value = "";
  runtime.send(content);
}

function useQuickPrompt(prompt: string) {
  if (!thread.value || busy.value || store.interrupt) return;
  draft.value = "";
  runtime.send(prompt);
}

function onKeydown(event: KeyboardEvent) {
  if (!shouldSendOnEnter(event, event.isComposing)) return;
  event.preventDefault();
  submit();
}
</script>

<template>
  <div class="app" :data-theme="isDark ? 'dark' : 'light'">
    <aside class="sidebar">
      <div class="brand">
        <span class="brand-logo" aria-hidden="true">
          <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
            <path d="M12 8c1.5 1.8 2.5 3.1 2.5 4.7a2.5 2.5 0 1 1-5 0c0-1.6 1-2.9 2.5-4.7z" />
          </svg>
        </span>
        <div class="brand-text">
          <strong>消防器材 Agent</strong>
          <span>合规问答 · 台账助手</span>
        </div>
      </div>

      <button class="new-chat" type="button" :disabled="!user || busy" @click="newSession">
        ＋ 新会话
      </button>

      <div class="sessions-heading">历史会话</div>
      <nav class="sessions" aria-label="历史会话" @keydown.esc="sessionMenu = null">
        <div v-for="session in sessions" :key="session.threadId" :class="['session-row', { active: session.threadId === thread }]">
          <button
            type="button"
            class="session"
            :aria-current="session.threadId === thread ? 'true' : undefined"
            :disabled="checking || chatting"
            @click="chooseSession(session.threadId)"
          >
            <span :title="session.title || session.threadId">{{ session.title || session.threadId }}</span>
            <small>{{ session.createdAt?.slice(0, 10) }}</small>
          </button>
          <button
            class="session-menu-button" type="button" aria-label="会话操作" :disabled="busy"
            :aria-expanded="sessionMenu === session.threadId"
            @click="sessionMenu = sessionMenu === session.threadId ? null : session.threadId"
          >⋯</button>
          <div v-if="sessionMenu === session.threadId" class="session-menu">
            <button type="button" @click="openSessionAction('rename', session)">重命名</button>
            <button type="button" class="destructive" @click="openSessionAction('delete', session)">删除</button>
          </div>
        </div>
      </nav>

      <div class="user">
        <div class="user-info">
          <span class="user-avatar">{{ userInitial }}</span>
          <span class="user-name">{{ user?.username ?? (checking ? '检查登录…' : '未登录') }}</span>
        </div>
        <a class="admin-portal-link" href="/admin/" target="_blank" rel="noopener noreferrer" title="打开管理后台">
          管理后台
        </a>
      </div>
    </aside>

    <main class="main">
      <header class="topbar">
        <div class="topbar-left">
          <h1>{{ settingsOpen ? 'API 设置' : '智能对话' }}</h1>
          <span v-if="!settingsOpen" class="status-text" :data-kind="statusKind" role="status">
            <i class="status-dot" aria-hidden="true" />
            {{ progressText }}
          </span>
        </div>
        <div class="header-actions">
          <button
            v-if="isAdmin && !settingsOpen" class="quiet-button" type="button" aria-label="切换详细模式"
            :aria-pressed="showDetails" @click="detailed = !detailed"
          >{{ showDetails ? '详细模式' : '简洁模式' }}</button>
          <button v-if="isAdmin" class="quiet-button" type="button" @click="settingsOpen = !settingsOpen">
            {{ settingsOpen ? '返回对话' : 'API 设置' }}
          </button>
          <button
            class="quiet-button icon-only"
            type="button"
            :title="isDark ? '切换浅色模式' : '切换暗黑模式'"
            :aria-label="isDark ? '切换浅色模式' : '切换暗黑模式'"
            @click="toggleTheme"
          >
            <svg v-if="isDark" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <circle cx="12" cy="12" r="4" />
              <path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41" />
            </svg>
            <svg v-else width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z" />
            </svg>
          </button>
        </div>
      </header>

      <div v-if="settingsOpen && isAdmin" class="settings-wrap">
        <ApiSettings />
      </div>
      <template v-else>
      <section class="messages" aria-live="polite">
        <div class="messages-inner">
          <p v-if="checking" class="empty">正在恢复会话…</p>
          <div v-else-if="!user" class="signin">
            <h2>欢迎使用消防器材 Agent</h2>
            <p>登录后可查询台账、发起业务操作和查看会话。</p>
            <div class="actions">
              <a class="action-link primary-link" href="/admin/login" target="_blank" rel="noopener noreferrer">前往登录</a>
              <button class="quiet-button" type="button" @click="runtime.bootstrap()">已登录，重新检查</button>
            </div>
          </div>
          <div v-else-if="messages.length === 0" class="welcome-card">
            <div class="welcome-icon" aria-hidden="true">
              <svg width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z" />
                <path d="M12 8c1.5 1.8 2.5 3.1 2.5 4.7a2.5 2.5 0 1 1-5 0c0-1.6 1-2.9 2.5-4.7z" />
              </svg>
            </div>
            <h2>消防器材智能助手</h2>
            <p class="empty">
              {{ thread ? '问我台账里哪台器材最急，或者帮我发起采购申请。' : '新建一个会话开始对话。' }}
            </p>
            <div v-if="thread" class="quick-prompts">
              <button
                v-for="item in quickPrompts"
                :key="item"
                type="button"
                class="prompt-chip"
                :disabled="busy || !!store.interrupt"
                @click="useQuickPrompt(item)"
              >{{ item }}</button>
            </div>
          </div>

          <article
            v-for="message in messages"
            :key="message.id"
            :class="['message', message.role]"
          >
            <header>
              <strong>{{ message.role === 'user' ? (message.author ?? '我') : message.role === 'assistant' ? 'Agent' : message.asyncTaskId ? '后台分析' : message.role === 'delegation' && !showDetails ? '正在处理请求' : message.toolName ?? '工具' }}</strong>
              <span v-if="message.toolStatus" class="tool-status" :data-status="message.toolStatus">
                {{ taskStatus(message) }}
              </span>
            </header>
            <MarkdownContent v-if="message.role === 'assistant' && message.content" :content="message.content" />
            <p v-else-if="message.role === 'user' && message.content" class="content">{{ message.content }}</p>
            <p v-if="message.deliveryStatus === 'pending'" class="content">分析完成后将在这里显示图表和结论。</p>
            <MarkdownContent v-if="message.asyncTaskId && message.result" :content="message.result" />
            <details v-if="showDetails && message.args" class="detail">
              <summary>调用参数</summary>
              <pre>{{ message.args }}</pre>
            </details>
            <details v-if="showDetails && message.result && !message.asyncTaskId" class="detail">
              <summary>调用结果</summary>
              <pre>{{ message.result }}</pre>
            </details>
            <MessageArtifacts
              v-if="message.visualization || message.report"
              :visualization="message.visualization" :report="message.report" :user-id="user?.userId"
            />
            <div v-if="message.deliveryStatus === 'retryable'" class="retry">
              <span>后台任务未确认，可重试</span>
              <button type="button" @click="runtime.retryTask(message)">重试</button>
            </div>
          </article>

          <InterruptPanel
            v-if="interruptData"
            :interrupt-data="interruptData as any"
            :submitting="resuming"
            @resume="runtime.resume"
          />
        </div>
      </section>

      <p v-if="errorText && !sessionAction" class="error" role="alert">{{ errorText }}</p>

      <footer class="composer">
        <div class="composer-box">
          <textarea
            v-model="draft"
            rows="3"
            placeholder="输入问题，Enter 发送，Shift+Enter 换行"
            :disabled="!thread || busy || !!store.interrupt"
            aria-label="消息"
            @keydown="onKeydown"
          ></textarea>
          <button type="button" class="send-btn" :disabled="!canSend" @click="submit">发送</button>
        </div>
      </footer>
      </template>
    </main>

    <div v-if="sessionAction" class="dialog-scrim" @click.self="!busy && (sessionAction = null)">
      <section class="session-dialog" role="dialog" aria-modal="true" aria-labelledby="session-action-title" @keydown.esc="!busy && (sessionAction = null)">
        <h2 id="session-action-title">{{ sessionAction.kind === 'rename' ? '重命名会话' : '删除会话' }}</h2>
        <form @submit.prevent="confirmSessionAction">
          <label v-if="sessionAction.kind === 'rename'" for="session-title">会话标题</label>
          <input v-if="sessionAction.kind === 'rename'" id="session-title" ref="titleInput" v-model="titleDraft" maxlength="80" required />
          <p v-else>删除「{{ sessionAction.session.title }}」及其对话记录？</p>
          <p v-if="errorText" class="dialog-error" role="alert">{{ errorText }}</p>
          <div class="dialog-actions">
            <button class="quiet-button" type="button" :disabled="busy" @click="sessionAction = null">取消</button>
            <button
              type="submit" :class="{ danger: sessionAction.kind === 'delete' }"
              :disabled="busy || (sessionAction.kind === 'rename' && !titleDraft.trim())"
            >{{ sessionAction.kind === 'rename' ? '保存标题' : '确认删除' }}</button>
          </div>
        </form>
      </section>
    </div>
  </div>
</template>

<style scoped>
* { box-sizing: border-box; }

.app {
  --v-primary: #1677ff;
  --v-primary-hover: #4096ff;
  --v-primary-soft: #e6f4ff;
  --v-bg-canvas: #f4f6f9;
  --v-bg-surface: #ffffff;
  --v-bg-subtle: #f8fafc;
  --v-border: #e5e7eb;
  --v-border-soft: #eef0f4;
  --v-ink-1: #18181b;
  --v-ink-2: #3f3f46;
  --v-ink-3: #71717a;
  --v-ink-4: #a1a1aa;
  --v-shadow-card: 0 1px 2px rgba(15, 23, 42, 0.04), 0 1px 3px rgba(15, 23, 42, 0.02);
  --v-shadow-float: 0 4px 16px rgba(15, 23, 42, 0.06);
  display: flex;
  height: 100vh;
  font-family: "Inter", "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", system-ui, -apple-system, sans-serif;
  color: var(--v-ink-2);
  background: var(--v-bg-canvas);
  -webkit-font-smoothing: antialiased;
}

.app[data-theme="dark"] {
  --v-primary: #3b82f6;
  --v-primary-hover: #60a5fa;
  --v-primary-soft: rgba(59, 130, 246, 0.16);
  --v-bg-canvas: #111215;
  --v-bg-surface: #1c1d21;
  --v-bg-subtle: #23252b;
  --v-border: #2c2f37;
  --v-border-soft: #24272f;
  --v-ink-1: #f4f4f5;
  --v-ink-2: #d4d4d8;
  --v-ink-3: #a1a1aa;
  --v-ink-4: #71717a;
  --v-shadow-card: 0 1px 3px rgba(0, 0, 0, 0.3);
  --v-shadow-float: 0 6px 20px rgba(0, 0, 0, 0.35);
  --color-bg-page: #111215;
  --color-surface: #1c1d21;
  --color-line: #2c2f37;
  --color-line-strong: #3a3e49;
  --color-ink-1: #f4f4f5;
  --color-ink-2: #d4d4d8;
  --color-ink-3: #a1a1aa;
  --color-ink-4: #8b95a5;
  --color-brand: #3b82f6;
  --color-brand-soft: rgba(59, 130, 246, 0.16);
}

/* ---- Vben v5 白底侧边栏 ---- */
.sidebar {
  width: 248px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  background: var(--v-bg-surface);
  border-right: 1px solid var(--v-border-soft);
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 52px;
  padding: 0 16px;
  border-bottom: 1px solid var(--v-border-soft);
}

.brand-logo {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: linear-gradient(135deg, #1677ff 0%, #3b82f6 100%);
  color: #ffffff;
  box-shadow: 0 2px 8px rgba(22, 119, 255, 0.28);
  flex-shrink: 0;
}

.brand-text {
  display: flex;
  flex-direction: column;
  line-height: 1.2;
}

.brand-text strong {
  font-size: 14px;
  font-weight: 650;
  color: var(--v-ink-1);
}

.brand-text span {
  margin-top: 2px;
  font-size: 11px;
  color: var(--v-ink-3);
}

.new-chat {
  margin: 12px 12px 10px;
  height: 36px;
  padding: 0 14px;
  font-size: 13px;
  font-weight: 500;
  color: #ffffff;
  background: var(--v-primary);
  border: none;
  border-radius: 8px;
  box-shadow: 0 2px 6px rgba(22, 119, 255, 0.22);
  cursor: pointer;
  transition: background-color 140ms ease;
}

.new-chat:hover:not(:disabled) {
  background: var(--v-primary-hover);
}

.sessions-heading {
  padding: 4px 16px 6px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--v-ink-4);
}

.sessions {
  flex: 1;
  overflow-y: auto;
  padding: 0 8px 10px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.session-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  border-radius: 8px;
  transition: background-color 140ms ease;
}

.session-row:hover {
  background: var(--v-bg-subtle);
}

.session-row.active {
  background: var(--v-primary-soft);
}

.session {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 2px;
  padding: 8px 10px;
  text-align: left;
  color: var(--v-ink-2);
  background: transparent;
  border: none;
  cursor: pointer;
  font-family: inherit;
  font-size: 13px;
}

.session span {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 450;
}

.session-row.active .session {
  color: var(--v-primary);
}

.session-row.active .session span {
  font-weight: 600;
}

.session small {
  color: var(--v-ink-4);
  font-size: 11px;
}

.session-menu-button {
  margin-right: 4px;
  padding: 2px 7px;
  color: var(--v-ink-3);
  background: transparent;
  border: none;
  border-radius: 6px;
  font-size: 16px;
}

.session-menu-button:hover,
.session-menu-button[aria-expanded='true'] {
  color: var(--v-ink-1);
  background: var(--v-border-soft);
}

.session-menu {
  grid-column: 1 / -1;
  display: flex;
  gap: 6px;
  padding: 0 10px 8px;
}

.session-menu button {
  padding: 4px 10px;
  color: var(--v-ink-2);
  background: var(--v-bg-surface);
  border: 1px solid var(--v-border);
  border-radius: 6px;
  font-size: 12px;
}

.session-menu button:hover {
  border-color: var(--v-primary);
  color: var(--v-primary);
  background: var(--v-bg-surface);
}

.session-menu .destructive {
  color: #dc2626;
}

.session-menu .destructive:hover {
  border-color: #dc2626;
  color: #dc2626;
}

.user {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 12px;
  border-top: 1px solid var(--v-border-soft);
}

.user-info {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.user-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 26px;
  height: 26px;
  border-radius: 999px;
  background: var(--v-primary);
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
  flex-shrink: 0;
}

.user-name {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--v-ink-1);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.admin-portal-link {
  font-size: 12px;
  color: var(--v-primary);
  text-decoration: none;
  white-space: nowrap;
}

.admin-portal-link:hover {
  text-decoration: underline;
}

/* ---- 右侧主区域 ---- */
.main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: var(--v-bg-canvas);
}

.topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: 52px;
  padding: 0 20px;
  background: var(--v-bg-surface);
  border-bottom: 1px solid var(--v-border-soft);
  flex-shrink: 0;
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 10px;
}

.topbar h1 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--v-ink-1);
}

.header-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.status-text {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  color: var(--v-ink-3);
  background: var(--v-bg-subtle);
  border: 1px solid var(--v-border-soft);
}

.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: #a1a1aa;
}

.status-text[data-kind="ready"] .status-dot { background: #16a34a; }
.status-text[data-kind="working"] .status-dot { background: var(--v-primary); }

.settings-wrap {
  flex: 1;
  overflow: auto;
  padding: 20px;
}

/* ---- 对话流 ---- */
.messages {
  flex: 1;
  overflow-y: auto;
  padding: 20px 24px 16px;
}

.messages-inner {
  max-width: 860px;
  margin: 0 auto;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.empty {
  margin: 0;
  color: var(--v-ink-3);
  font-size: 13.5px;
}

.signin,
.welcome-card {
  margin: 32px auto 0;
  width: min(100%, 540px);
  padding: 28px 28px 24px;
  border: 1px solid var(--v-border-soft);
  border-radius: 16px;
  background: var(--v-bg-surface);
  box-shadow: var(--v-shadow-card);
  text-align: center;
}

.welcome-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 46px;
  height: 46px;
  margin-bottom: 12px;
  border-radius: 12px;
  background: linear-gradient(135deg, #1677ff 0%, #3b82f6 100%);
  color: #ffffff;
  box-shadow: 0 4px 12px rgba(22, 119, 255, 0.25);
}

.signin h2,
.welcome-card h2 {
  margin: 0 0 8px;
  font-size: 17px;
  font-weight: 650;
  color: var(--v-ink-1);
}

.signin p {
  margin: 0 0 16px;
  font-size: 13.5px;
  color: var(--v-ink-3);
}

.actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  align-items: center;
  gap: 10px;
}

.quick-prompts {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  margin-top: 18px;
}

.prompt-chip {
  padding: 7px 13px;
  border: 1px solid var(--v-border);
  border-radius: 999px;
  background: var(--v-bg-subtle);
  color: var(--v-ink-2);
  font-size: 12.5px;
  cursor: pointer;
  transition: all 140ms ease;
}

.prompt-chip:hover:not(:disabled) {
  border-color: var(--v-primary);
  color: var(--v-primary);
  background: var(--v-primary-soft);
}

.action-link,
.quiet-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--v-border);
  border-radius: 8px;
  color: var(--v-ink-2);
  background: var(--v-bg-surface);
  font-size: 13px;
  font-weight: 500;
  text-decoration: none;
  cursor: pointer;
  transition: all 140ms ease;
}

.icon-only {
  width: 32px;
  padding: 0;
}

.primary-link {
  color: #ffffff;
  background: var(--v-primary);
  border-color: var(--v-primary);
}

.primary-link:hover {
  color: #ffffff !important;
  background: var(--v-primary-hover);
  border-color: var(--v-primary-hover);
}

.action-link:hover,
.quiet-button:hover {
  border-color: var(--v-primary);
  color: var(--v-primary);
  background: var(--v-primary-soft);
}

.quiet-button[aria-pressed='true'] {
  border-color: color-mix(in srgb, var(--v-primary) 35%, transparent);
  background: var(--v-primary-soft);
  color: var(--v-primary);
}

/* ---- 消息卡片 ---- */
.message {
  width: 100%;
  min-width: 0;
  padding: 14px 18px;
  background: var(--v-bg-surface);
  border: 1px solid var(--v-border-soft);
  border-radius: 12px;
  box-shadow: var(--v-shadow-card);
}

.message.delegation {
  border-left: 3px solid var(--v-primary);
}

.message.user {
  align-self: flex-end;
  width: fit-content;
  max-width: min(84%, 720px);
  background: var(--v-primary-soft);
  border-color: color-mix(in srgb, var(--v-primary) 24%, transparent);
}

.message header {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-bottom: 6px;
  font-size: 12px;
  color: var(--v-ink-3);
}

.message header strong {
  color: var(--v-ink-1);
  font-weight: 600;
}

.content {
  margin: 0;
  font-size: 14px;
  line-height: 1.65;
  color: var(--v-ink-1);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.tool-status {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11px;
  color: var(--v-ink-3);
  background: var(--v-bg-subtle);
}

.tool-status[data-status="failed"] { color: #dc2626; background: rgba(220, 38, 38, 0.1); }
.tool-status[data-status="done"] { color: #16a34a; background: rgba(22, 163, 74, 0.1); }

.detail {
  margin-top: 8px;
  font-size: 12px;
  color: var(--v-ink-3);
}

.retry {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 8px;
  font-size: 12px;
  color: #dc2626;
}

.retry button {
  padding: 4px 10px;
  font-size: 12px;
}

pre {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

/* ---- 弹窗 ---- */
.dialog-scrim {
  position: fixed;
  z-index: 20;
  inset: 0;
  display: grid;
  place-items: center;
  padding: 16px;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(2px);
}

.session-dialog {
  width: min(100%, 420px);
  padding: 22px;
  border: 1px solid var(--v-border-soft);
  border-radius: 14px;
  background: var(--v-bg-surface);
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.18);
}

.session-dialog h2 {
  margin: 0 0 14px;
  font-size: 16px;
  color: var(--v-ink-1);
}

.session-dialog label,
.session-dialog p {
  font-size: 13px;
  color: var(--v-ink-2);
  overflow-wrap: anywhere;
}

.session-dialog input {
  display: block;
  width: 100%;
  margin-top: 6px;
  padding: 8px 11px;
  color: var(--v-ink-1);
  background: var(--v-bg-subtle);
  border: 1px solid var(--v-border);
  border-radius: 8px;
  font: inherit;
}

.dialog-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 16px;
}

.dialog-error { color: #dc2626; }
.danger { background: #dc2626; }
.danger:hover:not(:disabled) { background: #ef4444; }

.error {
  max-width: 860px;
  width: calc(100% - 48px);
  margin: 0 auto 8px;
  padding: 9px 14px;
  border-radius: 8px;
  background: rgba(254, 242, 242, 0.92);
  border: 1px solid rgba(220, 38, 38, 0.22);
  color: #b91c1c;
  font-size: 13px;
}

/* ---- 现代浮动圆角输入栏 ---- */
.composer {
  padding: 8px 24px 20px;
  background: var(--v-bg-canvas);
}

.composer-box {
  max-width: 860px;
  margin: 0 auto;
  display: flex;
  gap: 10px;
  align-items: flex-end;
  padding: 10px 12px 10px 14px;
  background: var(--v-bg-surface);
  border: 1px solid var(--v-border);
  border-radius: 14px;
  box-shadow: var(--v-shadow-float);
  transition: border-color 140ms ease, box-shadow 140ms ease;
}

.composer-box:focus-within {
  border-color: var(--v-primary);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--v-primary) 16%, transparent);
}

textarea {
  flex: 1;
  padding: 4px 2px;
  font: inherit;
  font-size: 14px;
  line-height: 1.55;
  color: var(--v-ink-1);
  background: transparent;
  border: none;
  outline: none;
  resize: none;
}

textarea::placeholder {
  color: var(--v-ink-4);
}

button {
  padding: 8px 18px;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  color: #ffffff;
  background: var(--v-primary);
  border: none;
  border-radius: 8px;
  cursor: pointer;
  transition: background-color 140ms ease;
}

button:hover:not(:disabled) {
  background: var(--v-primary-hover);
}

button:disabled {
  opacity: 0.48;
  cursor: not-allowed;
}

.send-btn {
  height: 36px;
  padding: 0 18px;
  border-radius: 10px;
  flex-shrink: 0;
}

@media (max-width: 680px) {
  .sidebar { width: clamp(132px, 32vw, 180px); }
  .session { padding-inline: 8px; }
  .topbar, .messages, .composer { padding-inline: 12px; }
  .admin-portal-link { display: none; }
}
</style>
