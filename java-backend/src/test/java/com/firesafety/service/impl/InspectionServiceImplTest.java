package com.firesafety.service.impl;

import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.InspectionRequest;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.InspectionRecord;
import com.firesafety.entity.Todo;
import com.firesafety.mapper.InspectionRecordMapper;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.InspectionRemediationService;
import com.firesafety.service.LifecycleEventService;
import com.firesafety.service.TodoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 巡检提交的校验规则测试。
 *
 * <p>这几条分支在演示时很难触发，但一旦放开就会写出脏数据——
 * 比如给待入库器材记一条巡检，或者在没写原因的情况下把器材判定为异常。
 */
@ExtendWith(MockitoExtension.class)
class InspectionServiceImplTest {

    @Mock
    private EquipmentItemService itemService;

    @Mock
    private LifecycleEventService eventService;

    @Mock
    private TodoService todoService;

    @Mock
    private InspectionRecordMapper recordMapper;

    @Mock
    private InspectionRemediationService remediationService;

    @InjectMocks
    private InspectionServiceImpl service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", recordMapper);
    }

    @Test
    @DisplayName("缺少器材ID直接拒绝")
    void rejectsMissingItemId() {
        InspectionRequest request = new InspectionRequest();
        request.setResult(InspectionRecord.RESULT_NORMAL);

        BusinessException e = assertThrows(BusinessException.class, () -> service.submit(request));
        assertTrue(e.getMessage().contains("器材ID"));
    }

    @Test
    @DisplayName("结果值只接受 1 和 2")
    void rejectsInvalidResultCode() {
        InspectionRequest request = new InspectionRequest();
        request.setItemId(1L);
        request.setResult(3);

        BusinessException e = assertThrows(BusinessException.class, () -> service.submit(request));
        assertTrue(e.getMessage().contains("1（正常）"));
    }

    @Test
    @DisplayName("判定异常必须填写描述")
    void rejectsAbnormalWithoutReason() {
        InspectionRequest request = new InspectionRequest();
        request.setItemId(1L);
        request.setResult(InspectionRecord.RESULT_ABNORMAL);

        when(itemService.getOne(any())).thenReturn(inUseItem());

        BusinessException e = assertThrows(BusinessException.class, () -> service.submit(request));
        assertTrue(e.getMessage().contains("异常描述"));
    }

    @Test
    void rejectsAnomalyDescriptionTooLongForStorageBeforeWriting() {
        InspectionRequest request = new InspectionRequest();
        request.setItemId(1L);
        request.setResult(InspectionRecord.RESULT_ABNORMAL);
        request.setAnomalyDesc("长".repeat(501));

        BusinessException error = assertThrows(BusinessException.class, () -> service.submit(request));
        assertTrue(error.getMessage().contains("500"));
        verifyNoInteractions(itemService, todoService, recordMapper);
    }

    @Test
    @DisplayName("非在用器材不接受巡检")
    void rejectsNonInUseItem() {
        InspectionRequest request = new InspectionRequest();
        request.setItemId(1L);
        request.setResult(InspectionRecord.RESULT_NORMAL);

        EquipmentItem item = new EquipmentItem();
        item.setId(1L);
        item.setStatus(10); // 待入库
        when(itemService.getOne(any())).thenReturn(item);

        BusinessException e = assertThrows(BusinessException.class, () -> service.submit(request));
        assertTrue(e.getMessage().contains("只有在用器材"));
    }

    @Test
    void completionLinksTheRecordAndClosesTheTaskWithTheInspector() {
        InspectionRequest request = requestForTodo();
        when(itemService.getOne(any())).thenReturn(inUseItem());
        when(todoService.getById(2L)).thenReturn(inspectionTodo(Todo.STATUS_PENDING));

        InspectionRecord record = service.submit(request);

        assertEquals(2L, record.getTodoId());
        assertEquals(9L, record.getInspectorId());
        verify(recordMapper).insert(record);
        verify(itemService).completeInspection(1L);
        verify(todoService).closePending(1L, "INSPECTION", 9L);
    }

    @Test
    void abnormalInspectionClosesItsTodoWithoutDecidingToScrap() {
        InspectionRequest request = requestForTodo();
        request.setResult(InspectionRecord.RESULT_ABNORMAL);
        request.setAnomalyDesc("压力指示异常");
        when(itemService.getOne(any())).thenReturn(inUseItem());
        when(todoService.getById(2L)).thenReturn(inspectionTodo(Todo.STATUS_PENDING));
        when(remediationService.register(any(), any(), isNull())).thenReturn(35L);

        InspectionRecord record = service.submit(request);

        assertEquals(2L, record.getTodoId());
        assertEquals(35L, record.getRemediationId());
        verify(remediationService).register(any(), eq(record), isNull());
        verify(itemService, never()).markPendingScrap(anyLong(), anyString(), anyLong());
        verify(todoService).closePending(1L, "INSPECTION", 9L);
    }

    @Test
    void aRepeatedSubmissionForAHandledTaskDoesNotWriteARecord() {
        InspectionRequest request = requestForTodo();
        when(itemService.getOne(any())).thenReturn(inUseItem());
        when(todoService.getById(2L)).thenReturn(inspectionTodo(Todo.STATUS_HANDLED));

        BusinessException error = assertThrows(BusinessException.class, () -> service.submit(request));

        assertTrue(error.getMessage().contains("已处理"));
        verifyNoInteractions(recordMapper, eventService);
    }

    private InspectionRequest requestForTodo() {
        InspectionRequest request = new InspectionRequest();
        request.setItemId(1L);
        request.setTodoId(2L);
        request.setInspectorId(9L);
        request.setResult(InspectionRecord.RESULT_NORMAL);
        return request;
    }

    private Todo inspectionTodo(int status) {
        Todo todo = new Todo();
        todo.setId(2L);
        todo.setItemId(1L);
        todo.setTodoType("INSPECTION");
        todo.setStatus(status);
        return todo;
    }

    private EquipmentItem inUseItem() {
        EquipmentItem item = new EquipmentItem();
        item.setId(1L);
        item.setStatus(30);
        return item;
    }
}
