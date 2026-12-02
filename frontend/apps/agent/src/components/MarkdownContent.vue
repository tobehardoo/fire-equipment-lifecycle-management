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
  return container.innerHTML;
});
</script>

<template>
  <div class="markdown" v-html="html"></div>
</template>

<style scoped>
.markdown { max-width: 100%; overflow-x: auto; font-size: var(--text-base); line-height: 1.65; overflow-wrap: anywhere; }
.markdown :deep(> :first-child) { margin-top: 0; }
.markdown :deep(> :last-child) { margin-bottom: 0; }
.markdown :deep(p) { margin: 0.65em 0; }
.markdown :deep(h1), .markdown :deep(h2), .markdown :deep(h3), .markdown :deep(h4) { margin: 0.95em 0 0.35em; font-size: 1.12em; }
.markdown :deep(ul), .markdown :deep(ol) { padding-inline-start: 1.5em; }
.markdown :deep(a[href]) { color: var(--color-brand); text-underline-offset: 0.16em; }
.markdown :deep(code) { padding: 0.13em 0.28em; border-radius: var(--radius-sm); background: var(--color-bg-sunken); font-family: var(--font-mono); }
.markdown :deep(pre) { padding: 10px 12px; border: 1px solid var(--color-line); border-radius: var(--radius-sm); overflow-x: auto; }
.markdown :deep(pre code) { padding: 0; background: transparent; white-space: pre; }
.markdown :deep(blockquote) { margin: 0.6em 0; padding-left: 12px; border-left: 3px solid var(--color-brand-line); color: var(--color-ink-3); }
.markdown :deep(table) { border-collapse: collapse; width: max-content; min-width: 100%; margin: 0.65em 0; overflow-wrap: normal; }
.markdown :deep(th), .markdown :deep(td) { padding: 6px 10px; border: 1px solid var(--color-line); text-align: left; }
.markdown :deep(th) { background: var(--color-bg-sunken); font-weight: 650; }
.markdown :deep(tbody tr:nth-child(even)) { background: var(--color-bg-page); }
</style>
