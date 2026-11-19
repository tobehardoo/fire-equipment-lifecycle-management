<script setup lang="ts">
import { computed } from "vue";
import type { RiskLevel } from "@shared/src/risk";
import { RISK_LABELS } from "@shared/src/risk";

const props = defineProps<{ risk: RiskLevel | null | undefined }>();

// 五态的唯一渲染入口：颜色与形状由 design-tokens.css 的 .risk 负责
const code = computed(() => props.risk ?? "ok");
const label = computed(() => RISK_LABELS[code.value] ?? "正常");
</script>

<template>
  <span class="risk" :data-risk="code">{{ label }}</span>
</template>
