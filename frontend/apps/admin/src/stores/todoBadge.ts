import { ref } from "vue";
import { defineStore } from "pinia";
import { fetchPendingCount } from "../api/todo";

/**
 * 待办角标。侧栏与待办页共用一个数字：
 * 处理完一条后由待办页调用 refresh()，角标不会与列表打架。
 */
export const useTodoBadgeStore = defineStore("todoBadge", () => {
  const pending = ref(0);
  const loading = ref(false);

  async function refresh(): Promise<void> {
    loading.value = true;
    try {
      pending.value = await fetchPendingCount();
    } catch {
      // 角标失败不该打断页面：保留上一次的数字，静默等待下一轮轮询
    } finally {
      loading.value = false;
    }
  }

  return { pending, loading, refresh };
});
