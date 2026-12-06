package com.firesafety.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.exception.GlobalExceptionHandler;
import com.firesafety.controller.PurchaseController;
import com.firesafety.entity.PurchaseOrder;
import com.firesafety.entity.PurchaseRequest;
import com.firesafety.mapper.PurchaseFlowMapper;
import com.firesafety.mapper.PurchaseOrderMapper;
import com.firesafety.mapper.PurchaseRequestMapper;
import com.firesafety.mapper.SupplierMapper;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.EquipmentModelService;
import com.firesafety.service.LifecycleEventService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@ExtendWith(MockitoExtension.class)
class PurchaseScopeTest {
    @Mock private PurchaseRequestMapper requestMapper;
    @Mock private PurchaseOrderMapper orderMapper;
    @Mock private PurchaseFlowMapper flowMapper;
    @Mock private SupplierMapper supplierMapper;
    @Mock private EquipmentModelService models;
    @Mock private EquipmentItemService equipment;
    @Mock private LifecycleEventService events;
    @Spy private ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    @InjectMocks private PurchaseFlowServiceImpl service;

    private final BusinessDataScope scope = new BusinessDataScope(true, List.of(10L));

    @Test
    void cannotReceiveAnOrderOutsideTheAssignedLocations() throws Exception {
        var order = outsideOrder();
        when(orderMapper.selectForReceipt(4L)).thenReturn(order);
        MockMvcBuilders.standaloneSetup(new PurchaseController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(post("/api/purchase-orders/4/receive")
                        .requestAttr(BusinessDataScope.class.getName(), scope)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"receiptKey":"foreign-order","batches":[{
                                  "lineId":2,"producedAt":"%s","acceptedQuantity":1
                                }]}
                                """.formatted(LocalDate.now())))
                .andExpect(jsonPath("$.code").value(403));
        verifyNoInteractions(flowMapper, equipment);
    }

    @Test
    void cannotReadReceiptHistoryOutsideTheAssignedLocations() throws Exception {
        var order = outsideOrder();
        when(orderMapper.selectById(4L)).thenReturn(order);
        MockMvcBuilders.standaloneSetup(new PurchaseController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(get("/api/purchase-orders/4/receipts")
                        .requestAttr(BusinessDataScope.class.getName(), scope))
                .andExpect(jsonPath("$.code").value(403));
        verifyNoInteractions(flowMapper);
    }

    @Test
    void cannotCreateARequestForAnUnassignedLocation() throws Exception {
        MockMvcBuilders.standaloneSetup(new PurchaseController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(post("/api/purchase-requests/create")
                        .requestAttr(BusinessDataScope.class.getName(), scope)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"modelId":2,"quantity":1,"targetLocationId":20}
                                """))
                .andExpect(jsonPath("$.code").value(403));
        verifyNoInteractions(models, flowMapper, requestMapper);
    }

    @Test
    void workbenchLookupKeepsRequestFilterAndLocationScopeOnBothQueries() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new PurchaseController(service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        when(requestMapper.selectViewPage(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq(6L), org.mockito.ArgumentMatchers.eq(List.of(10L))))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        when(orderMapper.selectPageWithTarget(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.eq(6L),
                org.mockito.ArgumentMatchers.eq(List.of(10L))))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>());
        for (String path : List.of("/api/purchase-requests/page", "/api/purchase-orders/page")) {
            mvc.perform(get(path).param("requestId", "6").requestAttr(BusinessDataScope.class.getName(), scope))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(0));
        }
    }

    private PurchaseOrder outsideOrder() {
        var request = new PurchaseRequest();
        request.setTargetLocationId(20L);
        when(requestMapper.selectById(6L)).thenReturn(request);
        var order = new PurchaseOrder();
        order.setId(4L);
        order.setRequestId(6L);
        order.setStatus(30);
        return order;
    }
}
