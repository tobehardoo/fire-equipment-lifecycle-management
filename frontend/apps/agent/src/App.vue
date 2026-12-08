<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from "vue";
import ApiSettings from "./components/ApiSettings.vue";
import InterruptPanel from "./components/InterruptPanel.vue";
import MarkdownContent from "./components/MarkdownContent.vue";
import MessageArtifacts from "./components/MessageArtifacts.vue";
import type { Session } from "./api/chat";
import { useChatStore, type ChatMessage } from "./stores/chat";
import { useChatRuntime } from "./composables/useChatRuntime";
import { isInternalAgentNarration, userVisibleAssistantContent } from "./chat/chatState";

const store = useChatStore();
const runtime = useChatRuntime();
const draft = ref("");
const detailed = ref(false);
const settingsOpen = ref(false);
const sessionMenu = ref<string | null>(null);
const sessionAction = ref<{ kind: "rename" | "delete"; session: Session } | null>(null);
const titleDraft = ref("");
const titleInput = ref<HTMLInputElement | null>(null);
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

onMounted(runtime.bootstrap);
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

function onKeydown(event: KeyboardEvent) {
  // 输入法组合期间的 Enter 是选词，不是发送（chatState 里已有断言）
  if (event.key !== "Enter" || event.shiftKey || event.isComposing || event.keyCode === 229) return;
  event.preventDefault();
  submit();
}
</script>

<template>
  <div class="app">
    <aside class="sidebar">
      <div class="brand">
        <strong>消防器材 Agent</strong>
        <span>合规问答 · 台账助手</span>
      </div>
      <button class="new-chat" type="button" :disabled="!user || busy" @click="newSession">
        ＋ 新会话
      </button>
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
        {{ user?.username ?? (checking ? '检查登录…' : '未登录') }}
      </div>
    </aside>

    <main class="main">
      <header class="topbar">
        <h1>{{ settingsOpen ? 'API 设置' : '对话' }}</h1>
        <div class="header-actions">
          <span v-if="!settingsOpen" class="status-text" role="status">{{ progressText }}</span>
          <button
            v-if="isAdmin && !settingsOpen" class="quiet-button" type="button" aria-label="切换详细模式"
            :aria-pressed="showDetails" @click="detailed = !detailed"
          >{{ showDetails ? '详细模式' : '简洁模式' }}</button>
          <button v-if="isAdmin" class="quiet-button" type="button" @click="settingsOpen = !settingsOpen">
            {{ settingsOpen ? '返回对话' : 'API 设置' }}
          </button>
        </div>
      </header>

      <ApiSettings v-if="settingsOpen && isAdmin" />
      <template v-else>
      <section class="messages" aria-live="polite">
        <p v-if="checking" class="empty">正在恢复会话…</p>
        <div v-else-if="!user" class="signin">
          <p>登录后可查询台账、发起业务操作和查看会话。</p>
          <div class="actions">
            <a class="action-link" href="/admin/login" target="_blank" rel="noopener noreferrer">前往登录</a>
            <button class="quiet-button" type="button" @click="runtime.bootstrap()">已登录，重新检查</button>
          </div>
        </div>
        <p v-else-if="messages.length === 0" class="empty">
          {{ thread ? '问我台账里哪台器材最急，或者帮我发起采购申请。' : '新建一个会话开始对话。' }}
        </p>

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
      </section>

      <p v-if="errorText && !sessionAction" class="error" role="alert">{{ errorText }}</p>

      <footer class="composer">
        <textarea
          v-model="draft"
          rows="3"
          placeholder="输入问题，Enter 发送，Shift+Enter 换行"
          :disabled="!thread || busy || !!store.interrupt"
          aria-label="消息"
          @keydown="onKeydown"
        ></textarea>
        <button type="button" :disabled="!canSend" @click="submit">发送</button>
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
.app { display: flex; height: 100vh; font-family: var(--font-sans); color: var(--color-ink-2); background: var(--color-bg-page); }
.sidebar { width: 220px; flex-shrink: 0; display: flex; flex-direction: column; padding: 16px 0; background: var(--color-nav-bg); color: var(--color-nav-ink); }
.brand { display: flex; flex-direction: column; gap: 4px; padding: 0 16px 14px; color: var(--color-nav-ink-active); border-bottom: 1px solid var(--color-nav-line); }
.brand span { font-size: var(--text-xs); color: var(--color-nav-ink); }
.new-chat { margin: 12px 16px; padding: 7px; color: var(--color-nav-ink-active); background: var(--color-nav-active-bg); border: 1px solid var(--color-nav-line); border-radius: var(--radius-sm); cursor: pointer; }
.sessions { flex: 1; overflow: auto; }
.session-row { display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: center; border-left: 3px solid transparent; }
.session-row:hover, .session-row.active { background: var(--color-nav-active-bg); }
.session-row.active { border-left-color: var(--color-nav-active-bar); }
.session { display: flex; min-width: 0; flex-direction: column; gap: 2px; padding: 9px 12px; text-align: left; color: var(--color-nav-ink); background: transparent; cursor: pointer; font-family: var(--font-sans); font-size: var(--text-sm); }
.session:focus-visible, .session-menu-button:focus-visible { outline-offset: -2px; }
.session span { max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.session:hover, .session-row.active .session { color: var(--color-nav-ink-active); }
.session-menu-button { margin-right: 7px; padding: 1px 7px; color: var(--color-nav-ink); background: transparent; font-size: 20px; }
.session-menu-button:hover, .session-menu-button[aria-expanded='true'] { color: var(--color-nav-ink-active); background: var(--color-nav-bg); }
.session-menu { grid-column: 1 / -1; display: flex; gap: 7px; padding: 0 9px 8px; }
.session-menu button { padding: 4px 8px; color: var(--color-nav-ink-active); background: var(--color-nav-bg); font-size: var(--text-xs); }
.session-menu .destructive { color: var(--color-nav-destructive); }
.session small { color: var(--color-nav-ink-muted); font-size: var(--text-xs); }
.user { padding: 12px 16px 0; font-size: var(--text-xs); color: var(--color-nav-ink); border-top: 1px solid var(--color-nav-line); }
.main { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.topbar { display: flex; align-items: center; justify-content: space-between; padding: 16px 24px; border-bottom: 1px solid var(--color-line); }
.topbar h1 { margin: 0; font-size: var(--text-lg); }
.header-actions { display: flex; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 8px; }
.status-text { font-size: var(--text-xs); color: var(--color-ink-4); }
.messages { flex: 1; overflow: auto; display: flex; flex-direction: column; gap: 12px; padding: 20px 24px; }
.empty { color: var(--color-ink-4); font-size: var(--text-sm); }
.signin { align-self: flex-start; padding: 16px; border: 1px solid var(--color-line); border-radius: var(--radius-md); background: var(--color-surface); }
.signin p { margin: 0 0 12px; font-size: var(--text-sm); }
.actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.action-link, .quiet-button { display: inline-flex; padding: 5px 10px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); color: var(--color-ink-2); background: var(--color-surface); font-size: var(--text-sm); text-decoration: none; }
.action-link:hover, .quiet-button:hover { border-color: var(--color-brand); color: var(--color-brand); }
.quiet-button[aria-pressed='true'] { border-color: var(--color-brand-line); background: var(--color-brand-soft); color: var(--color-brand); }
.message { width: min(100%, 850px); min-width: 0; padding: 12px 16px; background: var(--color-surface); border: 1px solid var(--color-line); border-radius: var(--radius-md); box-shadow: var(--shadow-xs); }
.message.delegation { border-left: 3px solid var(--color-brand-line); }
.message.user { align-self: flex-end; width: fit-content; max-width: min(85%, 760px); background: var(--color-brand-soft); border-color: var(--color-brand-line); }
.message header { display: flex; gap: 8px; align-items: center; margin-bottom: 6px; font-size: var(--text-xs); color: var(--color-ink-3); }
.content { margin: 0; font-size: var(--text-base); line-height: var(--leading-base); white-space: pre-wrap; overflow-wrap: anywhere; }
.tool-status { color: var(--color-ink-4); font-family: var(--font-mono); }
.tool-status[data-status="failed"] { color: var(--risk-over); }
.tool-status[data-status="done"] { color: var(--risk-ok); }
.detail { margin-top: 8px; font-size: var(--text-xs); color: var(--color-ink-3); }
.retry { display: flex; align-items: center; gap: 10px; margin-top: 8px; font-size: var(--text-xs); color: var(--risk-over); }
.retry button { padding: 4px 10px; font-size: var(--text-xs); }
pre { font-family: var(--font-mono); font-size: var(--text-xs); white-space: pre-wrap; overflow-wrap: anywhere; }
.dialog-scrim { position: fixed; z-index: 2; inset: 0; display: grid; place-items: center; padding: 16px; background: rgb(13 25 41 / 44%); }
.session-dialog { width: min(100%, 410px); padding: 20px; border: 1px solid var(--color-line); border-radius: var(--radius-lg); background: var(--color-surface); box-shadow: var(--shadow-md); }
.session-dialog h2 { margin: 0 0 14px; font-size: var(--text-lg); }
.session-dialog label, .session-dialog p { font-size: var(--text-sm); overflow-wrap: anywhere; }
.session-dialog input { display: block; width: 100%; margin-top: 6px; padding: 8px 10px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); font: inherit; }
.dialog-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 16px; }
.dialog-error { color: var(--risk-over); }
.danger { background: var(--risk-over); }
.error { margin: 0 24px 8px; color: var(--risk-over); font-size: var(--text-sm); }
.composer { display: flex; gap: 12px; align-items: flex-end; padding: 12px 24px 20px; border-top: 1px solid var(--color-line); background: var(--color-surface); }
textarea { flex: 1; padding: 10px 12px; font: inherit; font-size: var(--text-base); color: var(--color-ink-2); background: var(--color-bg-page); border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); resize: vertical; transition: border-color var(--duration-fast) var(--ease-standard), box-shadow var(--duration-fast) var(--ease-standard); }
textarea:focus { border-color: var(--color-brand); box-shadow: 0 0 0 3px var(--focus-ring-soft); }
button { padding: 9px 18px; font: inherit; font-size: var(--text-sm); color: #fff; background: var(--color-brand); border: none; border-radius: var(--radius-sm); cursor: pointer; transition: background-color var(--duration-fast) var(--ease-standard); }
button:hover:not(:disabled) { background: var(--color-brand-hover); }
button:disabled { opacity: 0.5; cursor: not-allowed; }
@media (max-width: 680px) {
  .sidebar { width: clamp(118px, 28vw, 168px); }
  .session { padding-inline: 7px; }
  .topbar, .messages, .composer { padding-inline: 12px; }
  .topbar { align-items: flex-start; gap: 8px; }
  .composer { flex-wrap: wrap; }
  .composer textarea { min-width: 100%; }
}
</style>
