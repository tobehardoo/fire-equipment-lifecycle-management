<script setup lang="ts">
import { onMounted, reactive } from "vue";
import { ElMessage } from "element-plus";
import type { TodoView } from "../api/todo";
import {
  fetchTodos,
  handleTodo,
  PRIORITY_LABELS,
  TODO_STATUS_LABELS,
  TODO_TYPE_LABELS,
} from "../api/todo";
import { sourceLabel } from "@shared/src/role";
import { useAuthStore } from "../stores/auth";
import { useTodoBadgeStore } from "../stores/todoBadge";
import { useRole } from "../hooks/useRole";
import { useTable } from "../hooks/useTable";

const auth = useAuthStore();
const badge = useTodoBadgeStore();
const { can } = useRole();

// 默认只看待处理：待办页的第一屏应该是"现在该做什么"
const INITIAL_QUERY = {
  status: 0 as number | null,
  todoType: null as string | null,
  priority: null as number | null,
};

const { rows, total, page, size, query, loading, error, load, search, reset, goPage, changeSize } =
  useTable<TodoView, typeof INITIAL_QUERY>((params) => fetchTodos(params), INITIAL_QUERY, 10);

onMounted(async () => {
  await load();
  await badge.refresh();
});

const typeOptions = Object.entries(TODO_TYPE_LABELS).map(([value, label]) => ({ value, label }));
const priorityOptions = Object.entries(PRIORITY_LABELS).map(([code, label]) => ({
  value: Number(code),
  label,
}));
const statusOptions = Object.entries(TODO_STATUS_LABELS).map(([code, label]) => ({
  value: Number(code),
  label,
}));

const handling = reactive({ id: null as number | null });

async function handle(row: TodoView) {
  if (!can("todo.handle")) return;
  handling.id = row.id;
  try {
    await handleTodo(row.id, auth.user?.businessUserId ?? null);
    ElMessage.success("已处理");
    await load();
    await badge.refresh();
  } catch (cause) {
    ElMessage.error(cause instanceof Error ? cause.message : "处理失败");
  } finally {
    handling.id = null;
  }
}

function dueText(row: TodoView) {
  if (!row.dueDate) return "—";
  return row.dueDate;
}
</script>

<template>
  <section>
    <div class="toolbar">
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 120px">
        <el-option v-for="s in statusOptions" :key="s.value" :label="s.label" :value="s.value" />
      </el-select>
      <el-select v-model="query.todoType" placeholder="待办类型" clearable style="width: 150px">
        <el-option v-for="t in typeOptions" :key="t.value" :label="t.label" :value="t.value" />
      </el-select>
      <el-select v-model="query.priority" placeholder="优先级" clearable style="width: 150px">
        <el-option v-for="p in priorityOptions" :key="p.value" :label="p.label" :value="p.value" />
      </el-select>
      <el-button type="primary" plain @click="search()">查询</el-button>
      <el-button text @click="reset()">重置</el-button>
      <span class="hint">待处理 {{ badge.pending }} 条</span>
    </div>

    <p v-if="error" class="error">{{ error }}</p>

    <div class="table-wrap">
      <el-table v-loading="loading" :data="rows" style="width: 100%">
        <el-table-column label="优先级" width="108">
          <template #default="{ row }">
            <span class="priority" :data-priority="row.priority">{{ PRIORITY_LABELS[row.priority] ?? row.priority }}</span>
          </template>
        </el-table-column>
        <el-table-column label="器材编号" width="150">
          <template #default="{ row }"><span class="num">{{ row.equipmentNo ?? "—" }}</span></template>
        </el-table-column>
        <el-table-column prop="modelName" label="器材型号" min-width="180" show-overflow-tooltip />
        <el-table-column label="点位" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.locationName ?? "未绑定点位" }}</template>
        </el-table-column>
        <el-table-column label="应做处置" width="118">
          <template #default="{ row }">{{ TODO_TYPE_LABELS[row.todoType] ?? row.todoType }}</template>
        </el-table-column>
        <el-table-column label="截止日" width="116">
          <template #default="{ row }"><span class="num">{{ dueText(row) }}</span></template>
        </el-table-column>
        <el-table-column label="来源" width="92">
          <template #default="{ row }">{{ sourceLabel(row.source) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="92">
          <template #default="{ row }">
            <span class="status" :data-status="row.status">{{ TODO_STATUS_LABELS[row.status] ?? row.status }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="88" align="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 0 && can('todo.handle')"
              text
              type="primary"
              size="small"
              :loading="handling.id === row.id"
              @click="handle(row)"
            >
              处理
            </el-button>
            <span v-else class="no-action">—</span>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="pager">
      <el-pagination
        background
        layout="total, sizes, prev, pager, next"
        :total="total"
        :current-page="page"
        :page-size="size"
        :page-sizes="[10, 20, 50]"
        @current-change="goPage"
        @size-change="changeSize"
      />
    </div>
  </section>
</template>

<style scoped>
.toolbar {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin-bottom: var(--space-4);
}
.hint {
  margin-left: auto;
  font-size: var(--text-sm);
  color: var(--color-ink-4);
}
.error {
  margin: 0 0 var(--space-3);
  font-size: var(--text-sm);
  color: var(--risk-over);
}
.table-wrap {
  background: var(--color-surface);
  border: 1px solid var(--color-line);
  border-radius: var(--radius-md);
  overflow: hidden;
}
:deep(.el-table th.el-table__cell) {
  font-size: var(--text-xs);
  font-weight: 500;
  letter-spacing: var(--tracking-label);
  color: var(--color-ink-4);
}
:deep(.el-table td.el-table__cell) {
  padding: 11px 0;
}
.priority {
  font-size: var(--text-xs);
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  color: var(--color-ink-3);
  background: var(--color-bg-sunken);
  border: 1px solid var(--color-line);
}
.priority[data-priority="1"] {
  color: var(--risk-over);
  background: color-mix(in srgb, var(--risk-over) 8%, #fff);
  border-color: color-mix(in srgb, var(--risk-over) 28%, #fff);
}
.priority[data-priority="2"] {
  color: var(--risk-soon);
  background: color-mix(in srgb, var(--risk-soon) 8%, #fff);
  border-color: color-mix(in srgb, var(--risk-soon) 28%, #fff);
}
.status {
  font-size: var(--text-xs);
  padding: 1px 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--color-line-strong);
  color: var(--color-ink-3);
}
.status[data-status="0"] {
  color: var(--risk-soon);
  border-color: color-mix(in srgb, var(--risk-soon) 30%, #fff);
  background: color-mix(in srgb, var(--risk-soon) 8%, #fff);
}
.no-action {
  font-size: var(--text-sm);
  color: var(--color-ink-4);
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--space-4);
}
</style>
