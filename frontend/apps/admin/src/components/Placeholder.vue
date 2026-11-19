<script setup lang="ts">
defineProps<{
  /** 该页面由哪个批次交付，例如 B3 */
  batch: string;
  /** 本页要解决的问题，一句话 */
  detail: string;
}>();
</script>

<template>
  <section class="placeholder">
    <span class="batch">{{ batch }}</span>
    <p class="detail">{{ detail }}</p>
    <slot />
  </section>
</template>

<style scoped>
.placeholder {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-3);
  padding: var(--space-7);
  background: var(--color-surface);
  border: 1px dashed var(--color-line-strong);
  border-radius: var(--radius-md);
}

.batch {
  padding: 1px 8px;
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  color: var(--color-brand);
  background: var(--color-brand-soft);
  border: 1px solid var(--color-brand-line);
  border-radius: var(--radius-pill);
}

.detail {
  margin: 0;
  font-size: var(--text-base);
  color: var(--color-ink-3);
  max-width: 60ch;
  line-height: var(--leading-base);
}
</style>
