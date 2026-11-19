package com.firesafety.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 待办档位与优先级规则测试。
 *
 * <p>这两条规则决定"谁先被处理"。边界一旦错位，最危险的超期器材会被排到
 * 一个月后才到期的器材后面，系统看起来在预警，实际上在误导。
 */
class TodoRuleTest {

    @Test
    @DisplayName("预警档位按 7/15/30 天分档，超期不设档位")
    void alertWindowBuckets() {
        assertNull(Todo.resolveAlertWindow(-1), "已超期不应有档位");
        assertEquals(7, Todo.resolveAlertWindow(0));
        assertEquals(7, Todo.resolveAlertWindow(7));
        assertEquals(15, Todo.resolveAlertWindow(8));
        assertEquals(15, Todo.resolveAlertWindow(15));
        assertEquals(30, Todo.resolveAlertWindow(16));
        assertEquals(30, Todo.resolveAlertWindow(30));
        assertNull(Todo.resolveAlertWindow(31), "超出一月视野不应预警");
    }

    @Test
    @DisplayName("超期优先级最高，剩余天数越少越急")
    void priorityFollowsRemainingDays() {
        assertEquals(1, Todo.resolvePriority(-1));
        assertEquals(1, Todo.resolvePriority(-100));
        assertEquals(2, Todo.resolvePriority(0));
        assertEquals(2, Todo.resolvePriority(7));
        assertEquals(3, Todo.resolvePriority(8));
        assertEquals(3, Todo.resolvePriority(15));
        assertEquals(4, Todo.resolvePriority(16));
        assertEquals(4, Todo.resolvePriority(30));
        assertEquals(5, Todo.resolvePriority(31));
    }

    @Test
    @DisplayName("超期判定用严格早于，今天到期不算超期")
    void overdueIsStrictlyBeforeToday() {
        Todo todo = new Todo();
        todo.setStatus(Todo.STATUS_PENDING);
        todo.setDueDate(java.time.LocalDate.of(2026, 11, 19));

        assertEquals(false, todo.isOverdue(java.time.LocalDate.of(2026, 11, 19)),
                "当天到期不应算超期");
        assertEquals(true, todo.isOverdue(java.time.LocalDate.of(2026, 11, 20)));
    }

    @Test
    @DisplayName("已处理的待办不再算超期")
    void handledTodoIsNeverOverdue() {
        Todo todo = new Todo();
        todo.setStatus(Todo.STATUS_HANDLED);
        todo.setDueDate(java.time.LocalDate.of(2020, 1, 1));

        assertEquals(false, todo.isOverdue(java.time.LocalDate.of(2026, 11, 19)));
    }
}
