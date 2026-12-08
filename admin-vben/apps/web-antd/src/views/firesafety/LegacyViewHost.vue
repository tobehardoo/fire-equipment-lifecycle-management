<script lang="ts" setup>
import type { Component } from 'vue';

import { Page } from '@vben/common-ui';

import '@shared/styles/design-tokens.css';
import '@legacy-admin/styles/enterprise.css';

defineProps<{
  component: Component;
  description?: string;
  title?: string;
}>();
</script>

<template>
  <Page :description="description" :title="title">
    <div class="firesafety-vben-host">
      <component :is="component" />
    </div>
  </Page>
</template>

<style scoped>
.firesafety-vben-host {
  min-width: 0;
}
</style>
