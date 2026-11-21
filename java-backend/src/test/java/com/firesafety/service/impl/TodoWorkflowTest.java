package com.firesafety.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.firesafety.common.PageResult;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.TodoView;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.Todo;
import com.firesafety.mapper.EquipmentItemMapper;
import com.firesafety.mapper.TodoMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TodoWorkflowTest {

    @Mock private EquipmentItemMapper itemMapper;
    @Mock private TodoMapper todoMapper;
    @InjectMocks private TodoServiceImpl service;

    @BeforeAll
    static void initializeMapping() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), Todo.class);
    }

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", todoMapper);
    }

    @Test
    void inspectionTodoCannotBeClosedWithTheGenericAction() {
        Todo todo = new Todo();
        todo.setStatus(Todo.STATUS_PENDING);
        todo.setTodoType("INSPECTION");
        when(todoMapper.selectById(42L)).thenReturn(todo);

        BusinessException error = assertThrows(BusinessException.class, () -> service.handle(42L, 5L));

        assertTrue(error.getMessage().contains("提交巡检记录"));
        verify(todoMapper).selectById(42L);
        verifyNoMoreInteractions(todoMapper);
    }

    @Test
    void overduePageUsesTheDatabaseTotalAndFiltersByDueDate() {
        Page<TodoView> page = new Page<>(2, 50, 75);
        page.setRecords(List.of(new TodoView()));
        when(todoMapper.selectViewPage(any(), eq(Todo.STATUS_PENDING), isNull(), isNull(), eq(LocalDate.now())))
                .thenReturn(page);

        PageResult<TodoView> result = service.pageTodos(2, 50, null, null, null, true);

        assertEquals(75L, result.getTotal());
        assertEquals(1, result.getRecords().size());
    }

    @Test
    void scanReplacesAnOutdatedPendingDeadline() {
        LocalDate newDue = LocalDate.now().plusDays(13);
        EquipmentItem item = new EquipmentItem();
        item.setId(3L);
        item.setStatus(EquipmentStatusEnum.IN_USE.getCode());
        item.setNextInspectionAt(newDue);
        when(itemMapper.lockDueItems(any(), any())).thenReturn(List.of(item));

        Todo oldTodo = new Todo();
        oldTodo.setId(4L);
        oldTodo.setDueDate(newDue.minusDays(4));
        when(todoMapper.selectPendingByItemAndType(3L, "INSPECTION")).thenReturn(List.of(oldTodo));
        when(todoMapper.insertIgnoreDuplicate(any())).thenReturn(1);

        assertEquals(1, service.scanAndGenerate());

        verify(todoMapper).update(isNull(), any());
        ArgumentCaptor<Todo> inserted = ArgumentCaptor.forClass(Todo.class);
        verify(todoMapper).insertIgnoreDuplicate(inserted.capture());
        assertEquals(newDue, inserted.getValue().getDueDate());
    }

    @Test
    void aDueMaintenanceDoesNotResurrectAnInspectionThatHasAdvancedPastTheWindow() {
        LocalDate today = LocalDate.now();
        EquipmentItem item = new EquipmentItem();
        item.setId(3L);
        item.setStatus(EquipmentStatusEnum.IN_USE.getCode());
        item.setNextInspectionAt(today.plusDays(Todo.ALERT_WINDOW_DAYS + 1));
        item.setNextMaintenanceAt(today.plusDays(1));
        when(itemMapper.lockDueItems(today, today.plusDays(Todo.ALERT_WINDOW_DAYS))).thenReturn(List.of(item));
        when(todoMapper.insertIgnoreDuplicate(any())).thenReturn(1);

        assertEquals(1, service.scanAndGenerate());

        ArgumentCaptor<Todo> inserted = ArgumentCaptor.forClass(Todo.class);
        verify(todoMapper).insertIgnoreDuplicate(inserted.capture());
        assertEquals("MAINTENANCE", inserted.getValue().getTodoType());
    }
}
