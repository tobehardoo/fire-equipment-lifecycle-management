<script setup lang="ts">
// B6 之前这里只是空壳。旧聊天前端仍由 frontend/ 根目录提供（端口 19000），
// B6 会把 App.vue 921 行的职责按 store / composable 拆到本应用。
const batches = [
  { id: "B6-1", label: "拆 App.vue：会话、消息流、中断、异步轮询各自成 store" },
  { id: "B6-2", label: "SSE 八分支断言先写，再动模板" },
  { id: "B6-3", label: "中断恢复 / HITL 面板组件级断言" },
];
</script>

<template>
  <div class="page">
    <h1>Agent 侧空壳</h1>
    <p class="lead">
      本应用在 B6 接管对话界面。在此之前，可用功能仍是旧前端（frontend 根目录，端口 19000），
      两者互不影响，B1 不触碰旧 <code>src/</code>。
    </p>
    <ul>
      <li v-for="b in batches" :key="b.id">
        <span class="id">{{ b.id }}</span>{{ b.label }}
      </li>
    </ul>
  </div>
</template>

<style scoped>
.page {
  max-width: 640px;
  margin: 0 auto;
  padding: 64px 24px;
  font-family: var(--font-sans);
  color: var(--color-ink-2);
}
h1 {
  margin: 0 0 8px;
  font-size: var(--text-xl);
  font-weight: 600;
  color: var(--color-ink-1);
}
.lead {
  margin: 0 0 24px;
  font-size: var(--text-base);
  line-height: var(--leading-base);
  color: var(--color-ink-3);
}
code {
  font-family: var(--font-mono);
  font-size: var(--text-sm);
  padding: 1px 5px;
  background: var(--color-bg-sunken);
  border-radius: var(--radius-xs);
}
ul {
  margin: 0;
  padding: 0;
  list-style: none;
}
li {
  padding: 10px 0;
  font-size: var(--text-base);
  border-top: 1px solid var(--color-line);
}
.id {
  margin-right: 10px;
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--color-brand);
}
</style>
