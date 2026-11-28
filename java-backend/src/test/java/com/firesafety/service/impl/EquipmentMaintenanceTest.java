package com.firesafety.service.impl;

import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.enums.EquipmentStatusEnum;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.EquipmentModel;
import com.firesafety.entity.PlacementLocation;
import com.firesafety.mapper.EquipmentItemMapper;
import com.firesafety.mapper.LifecycleEventMapper;
import com.firesafety.mapper.MaintenanceRecordMapper;
import com.firesafety.service.EquipmentModelService;
import com.firesafety.service.LifecycleEventService;
import com.firesafety.service.PlacementLocationService;
import com.firesafety.service.TodoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EquipmentMaintenanceTest {

    @Mock private EquipmentItemMapper itemMapper;
    @Mock private LifecycleEventMapper eventMapper;
    @Mock private MaintenanceRecordMapper maintenanceMapper;
    @Mock private LifecycleEventService eventService;
    @Mock private EquipmentModelService modelService;
    @Mock private PlacementLocationService locationService;
    @Mock private TodoService todoService;
    @InjectMocks private EquipmentItemServiceImpl service;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "baseMapper", itemMapper);
    }

    @Test
    void cannotCompleteMaintenanceForAnItemInStock() {
        when(itemMapper.selectById(1L)).thenReturn(item(EquipmentStatusEnum.IN_STOCK));

        assertThrows(BusinessException.class, () -> service.finishMaintenance(1L, null));
        verifyNoInteractions(modelService, maintenanceMapper, eventService, todoService);
    }

    @Test
    void finishingMaintenanceAdvancesOnlyItsOwnDueDate() {
        LocalDate inspectionDue = LocalDate.now().plusDays(5);
        EquipmentItem item = item(EquipmentStatusEnum.UNDER_MAINTENANCE);
        item.setNextInspectionAt(inspectionDue);
        when(itemMapper.selectById(1L)).thenReturn(item);
        when(itemMapper.updateById(item)).thenReturn(1);

        EquipmentModel model = new EquipmentModel();
        model.setInspectionCycleDays(30);
        model.setMaintenanceCycleDays(90);
        when(modelService.getById(2L)).thenReturn(model);

        EquipmentItem finished = service.finishMaintenance(1L, null);

        assertEquals(EquipmentStatusEnum.IN_USE, finished.currentStatus());
        assertEquals(inspectionDue, finished.getNextInspectionAt());
        assertEquals(finished.getLastMaintenanceAt().toLocalDate().plusDays(90), finished.getNextMaintenanceAt());
    }

    @Test
    void canEnableStockAssignedToAPurchaseDestinationInScope() {
        var item = item(EquipmentStatusEnum.IN_STOCK);
        item.setLocationId(null);
        item.setPurchaseOrderId(20L);
        var point = new PlacementLocation();
        point.setLocationCode("P-8");
        when(itemMapper.selectById(1L)).thenReturn(item);
        when(itemMapper.selectStockTargetLocation(20L)).thenReturn(8L);
        when(locationService.getById(8L)).thenReturn(point);
        when(itemMapper.updateById(item)).thenReturn(1);
        var request = new MockHttpServletRequest();
        request.setAttribute(BusinessDataScope.class.getName(), new BusinessDataScope(true, List.of(8L)));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            assertEquals(EquipmentStatusEnum.IN_USE, service.enable(1L, 8L).currentStatus());
            assertEquals(8L, item.getLocationId());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    void cannotEnableAnotherBuildingsStockIntoAnInScopePoint() {
        var item = item(EquipmentStatusEnum.IN_STOCK);
        item.setLocationId(null);
        item.setPurchaseOrderId(20L);
        when(itemMapper.selectById(1L)).thenReturn(item);
        when(itemMapper.selectStockTargetLocation(20L)).thenReturn(9L);
        when(locationService.getById(8L)).thenReturn(new PlacementLocation());
        var request = new MockHttpServletRequest();
        request.setAttribute(BusinessDataScope.class.getName(), new BusinessDataScope(true, List.of(8L)));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        try {
            assertEquals(403, assertThrows(BusinessException.class, () -> service.enable(1L, 8L)).getCode());
            verify(itemMapper, never()).updateById(any(EquipmentItem.class));
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    private EquipmentItem item(EquipmentStatusEnum status) {
        EquipmentItem item = new EquipmentItem();
        item.setId(1L);
        item.setModelId(2L);
        item.setLocationId(8L);
        item.setStatus(status.getCode());
        return item;
    }
}
