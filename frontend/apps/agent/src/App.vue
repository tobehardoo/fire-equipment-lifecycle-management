<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import InterruptPanel from "./components/InterruptPanel.vue";
import { useChatStore, type ChatMessage } from "./stores/chat";
import { useChatRuntime } from "./composables/useChatRuntime";
import { isInternalAgentNarration, userVisibleAssistantContent } from "./chat/chatState";
import { reportDownloadUrl } from "./chat/artifacts";

const store = useChatStore();
const runtime = useChatRuntime();
const draft = ref("");
const interruptData = computed(() => store.interrupt as any);
// 模板里统一读这些 computed，避免 Pinia/composable 中 ref 的自动解包层级不一致
const sessions = computed(() => runtime.sessions.value);
const user = computed(() => runtime.currentUser.value);
const thread = computed(() => runtime.threadId.value);
const checking = computed(() => runtime.isChecking.value);
const busy = computed(() => runtime.isBusy.value);
const chatting = computed(() => runtime.hasActiveChat.value);
const streaming = computed(() => store.isStreaming);
const resuming = computed(() => store.isResuming);
const messages = computed(() =>
  store.messages
    .filter((m) => m.role !== "assistant" || !isInternalAgentNarration(m.content))
    .map((m) =>
      m.role === "assistant"
        ? { ...m, content: userVisibleAssistantContent(m.content ?? "") }
        : m,
    ),
);
const errorText = computed(() => store.error);

/** 模型旁白过滤 + 限额错误改写只在这里接一次，不让坏文案流到界面。 */
function displayContent(message: ChatMessage): string {
  return message.role === "assistant"
    ? userVisibleAssistantContent(message.content ?? "")
    : (message.content ?? "");
}

const canSend = computed(
  () => thread.value && draft.value.trim().length > 0 && !busy.value && !store.interrupt,
);

onMounted(runtime.bootstrap);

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
      <button class="new-chat" type="button" :disabled="!user || busy" @click="runtime.newSession()">
        ＋ 新会话
      </button>
      <nav class="sessions">
        <button
          v-for="session in sessions"
          :key="session.threadId"
          type="button"
          :class="['session', { active: session.threadId === thread }]"
          :aria-current="session.threadId === thread ? 'true' : undefined"
          :disabled="checking || chatting"
          @click="runtime.selectSession(session.threadId)"
        >
          <span>{{ session.title || session.threadId }}</span>
          <small>{{ session.createdAt?.slice(0, 10) }}</small>
        </button>
      </nav>
      <div class="user">
        {{ user?.username ?? (checking ? '检查登录…' : '未登录') }}
      </div>
    </aside>

    <main class="main">
      <header class="topbar">
        <h1>对话</h1>
        <span class="status-text">
          {{ streaming ? '流式输出' : chatting ? 'Agent 正在处理…' : busy ? '正在打开会话…' : user ? '就绪' : '未登录' }}
        </span>
      </header>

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
          问我台账里哪台器材最急、或者帮我发起采购申请。
        </p>

        <article
          v-for="message in messages"
          :key="message.id"
          :class="['message', message.role]"
        >
          <header>
            <strong>{{ message.role === 'user' ? (message.author ?? '我') : message.role === 'assistant' ? 'Agent' : message.role === 'delegation' ? '后台任务' : message.toolName ?? '工具' }}</strong>
            <span v-if="message.toolStatus" class="tool-status" :data-status="message.toolStatus">
              {{ message.toolStatus }}
            </span>
          </header>
          <p v-if="message.content" class="content">{{ displayContent(message) }}</p>
          <details v-if="message.args" class="detail">
            <summary>调用参数</summary>
            <pre>{{ message.args }}</pre>
          </details>
          <p v-if="message.result" class="result">{{ message.result }}</p>
          <img
            v-if="message.visualization?.kind === 'image'"
            class="visualization"
            :src="message.visualization.src"
            alt="分析图表"
            loading="lazy"
          />
          <div
            v-if="message.visualization?.kind === 'link' || (message.report && user)"
            class="actions artifacts"
          >
            <template v-if="message.visualization?.kind === 'link'">
              <a class="action-link" :href="message.visualization.src" target="_blank" rel="noopener noreferrer">
                打开图表
              </a>
              <a class="action-link" :href="message.visualization.downloadSrc" target="_blank" rel="noopener noreferrer">
                下载图表
              </a>
            </template>
            <a
              v-if="message.report && user"
              class="action-link"
              :href="reportDownloadUrl(message.report, user.userId)"
              target="_blank"
              rel="noopener noreferrer"
            >
              {{ message.report.label }}
            </a>
          </div>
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

      <p v-if="errorText" class="error" role="alert">{{ errorText }}</p>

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
    </main>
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
.session { display: flex; flex-direction: column; gap: 2px; width: 100%; padding: 9px 16px; text-align: left; color: var(--color-nav-ink); background: transparent; border: none; border-left: 3px solid transparent; cursor: pointer; font-family: var(--font-sans); font-size: var(--text-sm); }
.session:hover, .session.active { color: var(--color-nav-ink-active); background: var(--color-nav-active-bg); }
.session.active { border-left-color: var(--color-nav-active-bar); }
.session small { color: #6b7c99; font-size: 10px; }
.user { padding: 12px 16px 0; font-size: var(--text-xs); color: var(--color-nav-ink); border-top: 1px solid var(--color-nav-line); }
.main { flex: 1; min-width: 0; display: flex; flex-direction: column; }
.topbar { display: flex; align-items: center; justify-content: space-between; padding: 16px 24px; border-bottom: 1px solid var(--color-line); }
.topbar h1 { margin: 0; font-size: var(--text-lg); }
.status-text { font-size: var(--text-xs); color: var(--color-ink-4); }
.messages { flex: 1; overflow: auto; display: flex; flex-direction: column; gap: 12px; padding: 20px 24px; }
.empty { color: var(--color-ink-4); font-size: var(--text-sm); }
.signin { align-self: flex-start; padding: 16px; border: 1px solid var(--color-line); border-radius: var(--radius-md); background: var(--color-surface); }
.signin p { margin: 0 0 12px; font-size: var(--text-sm); }
.actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.artifacts { margin-top: 10px; }
.action-link, .quiet-button { display: inline-flex; padding: 5px 10px; border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); color: var(--color-ink-2); background: var(--color-surface); font-size: var(--text-sm); text-decoration: none; }
.action-link:hover, .quiet-button:hover { border-color: var(--color-brand); color: var(--color-brand); }
.visualization { display: block; max-width: 100%; height: auto; margin-top: 10px; }
.message { max-width: 760px; padding: 12px 16px; background: var(--color-surface); border: 1px solid var(--color-line); border-radius: var(--radius-md); }
.message.user { align-self: flex-end; background: var(--color-brand-soft); border-color: var(--color-brand-line); }
.message header { display: flex; gap: 8px; align-items: center; margin-bottom: 6px; font-size: var(--text-xs); color: var(--color-ink-3); }
.content, .result { margin: 0; font-size: var(--text-base); line-height: var(--leading-base); white-space: pre-wrap; }
.result { margin-top: 8px; padding-top: 8px; border-top: 1px dashed var(--color-line); }
.tool-status { color: var(--color-ink-4); font-family: var(--font-mono); }
.tool-status[data-status="failed"] { color: var(--risk-over); }
.tool-status[data-status="done"] { color: var(--risk-ok); }
.detail { margin-top: 8px; font-size: var(--text-xs); color: var(--color-ink-3); }
.retry { display: flex; align-items: center; gap: 10px; margin-top: 8px; font-size: var(--text-xs); color: var(--risk-over); }
.retry button { padding: 4px 10px; font-size: var(--text-xs); }
pre { font-family: var(--font-mono); font-size: var(--text-xs); white-space: pre-wrap; }
.error { margin: 0 24px 8px; color: var(--risk-over); font-size: var(--text-sm); }
.composer { display: flex; gap: 12px; align-items: flex-end; padding: 12px 24px 20px; border-top: 1px solid var(--color-line); background: var(--color-surface); }
textarea { flex: 1; padding: 10px 12px; font: inherit; font-size: var(--text-base); color: var(--color-ink-2); background: var(--color-bg-page); border: 1px solid var(--color-line-strong); border-radius: var(--radius-sm); resize: vertical; }
textarea:focus { outline: none; border-color: var(--color-brand); }
button { padding: 9px 18px; font: inherit; font-size: var(--text-sm); color: #fff; background: var(--color-brand); border: none; border-radius: var(--radius-sm); cursor: pointer; }
button:disabled { opacity: 0.5; cursor: not-allowed; }
</style>
