<script setup lang="ts">
const props = withDefaults(defineProps<{
  total: number;
  current: number;
  pageSize: number;
  pageSizeOptions?: (string | number)[];
  compact?: boolean;
}>(), {
  pageSizeOptions: () => [10, 20, 50],
  compact: false,
});

const emit = defineEmits<{ page: [current: number]; size: [size: number] }>();

function changePage(current: number, pageSize: number) {
  if (pageSize !== props.pageSize) {
    emit("size", pageSize);
    return;
  }
  emit("page", current);
}
</script>

<template>
  <div class="pager">
    <a-pagination
      :current="current"
      :page-size="pageSize"
      :total="total"
      :size="compact ? 'small' : 'default'"
      :show-size-changer="!compact"
      :page-size-options="pageSizeOptions"
      :show-total="compact ? undefined : (value: number) => `共 ${value} 条`"
      @change="changePage"
    />
  </div>
</template>

<style scoped>
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--space-4);
}
</style>
