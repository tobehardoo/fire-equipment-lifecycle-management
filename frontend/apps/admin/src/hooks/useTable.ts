import { ref, shallowRef } from "vue";
import type { Ref } from "vue";
import type { PageResult } from "@shared/src/result";

/**
 * 列表页的取数三件套：分页、查询、加载态。
 *
 * <p>只封装这四件在 5 个页面里完全一样的事；表格列与行内动作留给页面自己写，
 * 因为那些恰是每个页面不同的地方（见 docs/前端与大屏/2026/2026-11/2026-11-19/前端重构实施计划.md 的取舍）。
 *
 * <p>查询参数保持后端原名（current/size/keyword/...），不做命名翻译，
 * 也不同步到 URL——P0 没有"把台账链接发给别人"的需求。
 */
export function useTable<T, Q extends object>(
  fetcher: (query: Q & { current: number; size: number }) => Promise<PageResult<T>>,
  initialQuery: Q,
  initialSize = 10,
) {
  const rows = shallowRef<T[]>([]);
  const total = ref(0);
  const page = ref(1);
  const size = ref(initialSize);
  const query: Ref<Q> = ref({ ...initialQuery }) as Ref<Q>;
  const loading = ref(false);
  const error = ref("");
  // 快速翻页/连续查询时，先发后到的旧响应不能覆盖新结果：只有最后一次请求有权写状态。
  let requestSeq = 0;

  async function load(): Promise<void> {
    const seq = ++requestSeq;
    loading.value = true;
    error.value = "";
    try {
      const result = await fetcher({ ...query.value, current: page.value, size: size.value });
      if (seq !== requestSeq) return;
      rows.value = result.records ?? [];
      total.value = result.total ?? 0;
    } catch (cause) {
      if (seq !== requestSeq) return;
      rows.value = [];
      total.value = 0;
      error.value = cause instanceof Error ? cause.message : "加载失败";
    } finally {
      if (seq === requestSeq) loading.value = false;
    }
  }

  function search(): Promise<void> {
    page.value = 1;
    return load();
  }

  function reset(): Promise<void> {
    query.value = { ...initialQuery } as Q;
    page.value = 1;
    return load();
  }

  function goPage(next: number): Promise<void> {
    page.value = next;
    return load();
  }

  function changeSize(next: number): Promise<void> {
    size.value = next;
    page.value = 1;
    return load();
  }

  return { rows, total, page, size, query, loading, error, load, search, reset, goPage, changeSize };
}
