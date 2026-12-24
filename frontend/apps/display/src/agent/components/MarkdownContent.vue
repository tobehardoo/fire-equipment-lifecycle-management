<script setup lang="ts">
import { computed } from "vue";
import DOMPurify from "dompurify";
import { marked } from "marked";

const props = defineProps<{ content: string }>();

const html = computed(() => {
  const markup = marked.parse(props.content, { async: false, gfm: true });
  const safe = DOMPurify.sanitize(markup, {
    ALLOWED_TAGS: ["a", "blockquote", "br", "code", "del", "em", "h1", "h2", "h3", "h4", "h5", "h6",
      "hr", "li", "ol", "p", "pre", "strong", "table", "tbody", "td", "th", "thead", "tr", "ul"],
    ALLOWED_ATTR: ["href", "title", "start"],
    ALLOW_DATA_ATTR: false,
    ALLOW_ARIA_ATTR: false,
    ALLOWED_URI_REGEXP: /^(?:https?:\/\/[^\s\\]+|\/(?![/\\])[^\\]*|#[^\s]*)$/i,
    RETURN_DOM_FRAGMENT: true,
  });
  for (const link of safe.querySelectorAll<HTMLAnchorElement>("a[href]")) {
    if (link.getAttribute("href")?.match(/^https?:\/\//i)) {
      link.target = "_blank";
      link.rel = "noopener noreferrer";
    }
  }
  const container = document.createElement("div");
  container.append(safe);
  // 将每个表格独立包裹进圆角滚动容器，防止宽表撑破整段对话排版。
  for (const table of Array.from(container.querySelectorAll("table"))) {
    const wrap = document.createElement("div");
    wrap.className = "md-table-wrap";
    table.parentNode?.insertBefore(wrap, table);
    wrap.append(table);
  }
  return container.innerHTML;
});
</script>

<template>
  <div class="markdown" v-html="html"></div>
</template>

<style scoped>
.markdown {
  max-width: 100%;
  font-size: 13px;
  line-height: 1.68;
  color: var(--text-1);
  overflow-wrap: anywhere;
}
.markdown :deep(> :first-child) { margin-top: 0; }
.markdown :deep(> :last-child) { margin-bottom: 0; }
.markdown :deep(p) { margin: 0.55em 0; }
.markdown :deep(h1),
.markdown :deep(h2) {
  margin: 1.05em 0 0.45em;
  font-size: 14px;
  font-weight: 600;
  color: var(--text-1);
}
.markdown :deep(h3),
.markdown :deep(h4) {
  margin: 0.9em 0 0.35em;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-1);
}
.markdown :deep(ul),
.markdown :deep(ol) {
  margin: 0.45em 0;
  padding-inline-start: 1.35em;
}
.markdown :deep(li) { margin: 0.25em 0; }
.markdown :deep(hr) {
  border: 0;
  border-top: 1px solid var(--border);
  margin: 0.9em 0;
}
.markdown :deep(a[href]) {
  color: var(--accent);
  text-underline-offset: 0.16em;
}
.markdown :deep(code) {
  padding: 0.12em 0.32em;
  border-radius: 4px;
  background: var(--surface-2);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12px;
}
.markdown :deep(pre) {
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--surface-2);
  overflow-x: auto;
  margin: 0.65em 0;
}
.markdown :deep(pre code) { padding: 0; background: transparent; white-space: pre; }
.markdown :deep(blockquote) {
  margin: 0.6em 0;
  padding: 2px 0 2px 11px;
  border-left: 2.5px solid var(--accent);
  color: var(--text-2);
}
.markdown :deep(.md-table-wrap) {
  max-width: 100%;
  overflow-x: auto;
  margin: 0.7em 0;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--surface-solid);
  scrollbar-width: thin;
}
.markdown :deep(.md-table-wrap::-webkit-scrollbar) { height: 5px; }
.markdown :deep(.md-table-wrap::-webkit-scrollbar-thumb) {
  background: var(--border-strong);
  border-radius: 999px;
}
.markdown :deep(table) {
  border-collapse: collapse;
  width: 100%;
  min-width: max-content;
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: normal;
  font-variant-numeric: tabular-nums;
}
.markdown :deep(th),
.markdown :deep(td) {
  padding: 6px 10px;
  border-bottom: 1px solid var(--border);
  text-align: left;
  white-space: nowrap;
}
.markdown :deep(th) {
  background: var(--surface-2);
  color: var(--text-2);
  font-weight: 600;
  font-size: 11.5px;
}
.markdown :deep(tbody tr:last-child td) { border-bottom: 0; }
.markdown :deep(tbody tr:hover td) { background: var(--surface-2); }
</style>
