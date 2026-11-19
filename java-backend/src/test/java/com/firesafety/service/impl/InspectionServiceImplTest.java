package com.firesafety.service.impl;

import com.firesafety.common.exception.BusinessException;
import com.firesafety.dto.InspectionRequest;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.InspectionRecord;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.LifecycleEventService;
import com.firesafety.service.TodoService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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

    @InjectMocks
    private InspectionServiceImpl service;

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

        when(itemService.getById(1L)).thenReturn(inUseItem());

        BusinessException e = assertThrows(BusinessException.class, () -> service.submit(request));
        assertTrue(e.getMessage().contains("异常描述"));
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
        when(itemService.getById(1L)).thenReturn(item);

        BusinessException e = assertThrows(BusinessException.class, () -> service.submit(request));
        assertTrue(e.getMessage().contains("只有在用器材"));
    }

    private EquipmentItem inUseItem() {
        EquipmentItem item = new EquipmentItem();
        item.setId(1L);
        item.setStatus(30);
        return item;
    }
}
