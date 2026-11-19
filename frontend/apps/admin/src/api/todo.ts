import { postJson, requestResult } from "@shared/src/http";
import type { ApiResult, PageResult } from "@shared/src/result";
import { toQuery, unwrap } from "@shared/src/result";

/** 与 Java 侧 TodoView 对应：待办 + 器材编号/型号名/点位名。 */
export interface TodoView {
  id: number;
  itemId: number;
  todoType: string;
  dueDate?: string | null;
  alertWindow?: number | null;
  priority: number;
  status: number;
  source?: string | null;
  handledAt?: string | null;
  handledBy?: number | null;
  equipmentNo?: string | null;
  modelName?: string | null;
  locationName?: string | null;
}

/** todoType 取值来自 TodoTypeEnum。 */
export const TODO_TYPE_LABELS: Record<string, string> = {
  INSPECTION: "检验到期",
  MAINTENANCE: "维保到期",
  SCRAP: "超龄未报废",
};

export const TODO_STATUS_LABELS: Record<number, string> = {
  0: "待处理",
  1: "已处理",
};

/** 优先级 1 最高；标签里的天数与到期引擎的 30/15/7 档位一致。 */
export const PRIORITY_LABELS: Record<number, string> = {
  1: "P1 已超期",
  2: "P2 ≤7 天",
  3: "P3 ≤15 天",
  4: "P4 ≤30 天",
  5: "P5 观察",
};

export interface TodoQuery {
  current: number;
  size: number;
  status?: number | null;
  todoType?: string | null;
  priority?: number | null;
}

export function fetchTodos(query: TodoQuery): Promise<PageResult<TodoView>> {
  const params = toQuery({
    current: query.current,
    size: query.size,
    status: query.status,
    todoType: query.todoType,
    priority: query.priority,
  });
  return requestResult<PageResult<TodoView>>(`/api/todos/page?${params}`);
}

/** 角标数字：只统计"待处理"，与列表默认筛选一致。 */
export async function fetchPendingCount(): Promise<number> {
  const data = await requestResult<{ pending?: number }>("/api/todos/count");
  return data.pending ?? 0;
}

export async function handleTodo(id: number, handledBy: number | null): Promise<TodoView> {
  const result = await postJson<ApiResult<TodoView>>(
    `/api/todos/${id}/handle?${toQuery({ handledBy })}`,
  );
  return unwrap(result);
}
