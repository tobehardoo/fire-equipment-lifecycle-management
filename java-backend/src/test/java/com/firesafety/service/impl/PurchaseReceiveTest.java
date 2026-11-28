package com.firesafety.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.firesafety.common.exception.GlobalExceptionHandler;
import com.firesafety.controller.PurchaseController;
import com.firesafety.dto.OrderLine;
import com.firesafety.dto.PurchaseReceiptRow;
import com.firesafety.entity.EquipmentItem;
import com.firesafety.entity.EquipmentModel;
import com.firesafety.entity.PurchaseOrder;
import com.firesafety.mapper.PurchaseFlowMapper;
import com.firesafety.mapper.PurchaseOrderMapper;
import com.firesafety.mapper.PurchaseRequestMapper;
import com.firesafety.mapper.SupplierMapper;
import com.firesafety.service.EquipmentItemService;
import com.firesafety.service.EquipmentModelService;
import com.firesafety.service.LifecycleEventService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@ExtendWith(MockitoExtension.class)
class PurchaseReceiveTest {

    @Mock private PurchaseRequestMapper requestMapper;
    @Mock private PurchaseOrderMapper orderMapper;
    @Mock private PurchaseFlowMapper flowMapper;
    @Mock private SupplierMapper supplierMapper;
    @Mock private EquipmentModelService modelService;
    @Mock private EquipmentItemService itemService;
    @Mock private LifecycleEventService eventService;
    @Spy private ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    @InjectMocks private PurchaseFlowServiceImpl service;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new PurchaseController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        PurchaseOrder order = new PurchaseOrder();
        order.setStatus(30);
        order.setOrderNumber("PO-TEST");
        when(orderMapper.selectForReceipt(1L)).thenReturn(order);

        OrderLine line = new OrderLine();
        line.setId(2L);
        line.setModelId(3L);
        line.setQuantity(2);
        when(flowMapper.selectLines(1L)).thenReturn(List.of(line));
    }

    @Test
    void recordsTheActualProductionDateForBothUnits() throws Exception {
        LocalDate today = LocalDate.now();
        LocalDate produced = today.minusYears(2);
        EquipmentModel model = new EquipmentModel();
        model.setServiceLifeYears(10);
        when(modelService.getById(3L)).thenReturn(model);
        when(flowMapper.completeReceipt(1L, 30, 40, today)).thenReturn(1);
        when(flowMapper.nextEquipmentSeq()).thenReturn(101L, 102L);
        when(flowMapper.addInboundQuantity(2L, 2)).thenReturn(1);
        when(itemService.save(any(EquipmentItem.class))).thenReturn(true);
        when(flowMapper.insertReceipt(any(PurchaseReceiptRow.class))).thenReturn(1);

        mvc.perform(post("/api/purchase-orders/1/receive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(produced)))
                .andExpect(jsonPath("$.data.generated").value(2))
                .andExpect(jsonPath("$.data.equipmentNumbers.length()").value(2));

        ArgumentCaptor<EquipmentItem> items = ArgumentCaptor.forClass(EquipmentItem.class);
        verify(itemService, times(2)).save(items.capture());
        for (EquipmentItem item : items.getAllValues()) {
            assertEquals(produced, item.getProducedAt());
            assertEquals(produced.plusYears(10), item.getExpireAt());
        }
    }

    @Test
    void missingProductionDatesDoNotClaimTheOrder() throws Exception {
        mvc.perform(post("/api/purchase-orders/1/receive"))
                .andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(itemService);
        verify(flowMapper, never()).completeReceipt(eq(1L), eq(30), eq(40), any());
    }

    @Test
    void futureProductionDatesDoNotClaimTheOrder() throws Exception {
        mvc.perform(post("/api/purchase-orders/1/receive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(LocalDate.now().plusDays(1))))
                .andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(itemService);
        verify(flowMapper, never()).completeReceipt(eq(1L), eq(30), eq(40), any());
    }

    @Test
    void expiredUnitsAreRejectedBeforeClaimingTheOrder() throws Exception {
        EquipmentModel model = new EquipmentModel();
        model.setServiceLifeYears(10);
        when(modelService.getById(3L)).thenReturn(model);

        mvc.perform(post("/api/purchase-orders/1/receive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(LocalDate.now().minusYears(11))))
                .andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(itemService);
        verify(flowMapper, never()).completeReceipt(eq(1L), eq(30), eq(40), any());
    }

    @Test
    void aLosingClaimNeverCreatesEquipment() throws Exception {
        EquipmentModel model = new EquipmentModel();
        model.setServiceLifeYears(10);
        when(modelService.getById(3L)).thenReturn(model);
        when(flowMapper.completeReceipt(1L, 30, 40, LocalDate.now())).thenReturn(0);

        mvc.perform(post("/api/purchase-orders/1/receive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(receipt(LocalDate.now())))
                .andExpect(jsonPath("$.code").value(600));
        verifyNoInteractions(itemService, eventService);
    }

    @Test
    void aShipmentCanAcceptOneUnitAndReturnTheOtherWithoutClosingTheOrder() throws Exception {
        EquipmentModel model = new EquipmentModel();
        model.setServiceLifeYears(10);
        when(modelService.getById(3L)).thenReturn(model);
        when(flowMapper.nextEquipmentSeq()).thenReturn(103L);
        when(flowMapper.addInboundQuantity(2L, 1)).thenReturn(1);
        when(itemService.save(any(EquipmentItem.class))).thenReturn(true);
        when(flowMapper.insertReceipt(any(PurchaseReceiptRow.class))).thenAnswer(invocation -> {
            invocation.<PurchaseReceiptRow>getArgument(0).setId(16L);
            return 1;
        });

        mvc.perform(post("/api/purchase-orders/1/receive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"receiptKey":"delivery-1","batches":[{
                                  "lineId":2,"producedAt":"%s","acceptedQuantity":1,
                                  "rejectedQuantity":1,"rejectionReason":"铭牌损坏"
                                }]}
                                """.formatted(LocalDate.now())))
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value(30))
                .andExpect(jsonPath("$.data.generated").value(1))
                .andExpect(jsonPath("$.data.rejected").value(1))
                .andExpect(jsonPath("$.data.receiptId").value(16));
        verify(flowMapper, never()).completeReceipt(eq(1L), eq(30), eq(40), any());
        verify(flowMapper).addInboundQuantity(2L, 1);
        verify(itemService).save(any(EquipmentItem.class));
        ArgumentCaptor<PurchaseReceiptRow> row = ArgumentCaptor.forClass(PurchaseReceiptRow.class);
        verify(flowMapper).insertReceipt(row.capture());
        assertEquals("铭牌损坏", json.readTree(row.getValue().getBatchesJson()).get(0).get("rejectionReason").asText());
    }

    @Test
    void aSingleLineCanBeReceivedInTwoProductionBatches() throws Exception {
        LocalDate today = LocalDate.now();
        LocalDate earlier = today.minusMonths(3);
        EquipmentModel model = new EquipmentModel();
        model.setServiceLifeYears(10);
        when(modelService.getById(3L)).thenReturn(model);
        when(flowMapper.completeReceipt(1L, 30, 40, today)).thenReturn(1);
        when(flowMapper.nextEquipmentSeq()).thenReturn(104L, 105L);
        when(flowMapper.addInboundQuantity(2L, 1)).thenReturn(1);
        when(itemService.save(any(EquipmentItem.class))).thenReturn(true);
        when(flowMapper.insertReceipt(any(PurchaseReceiptRow.class))).thenReturn(1);

        mvc.perform(post("/api/purchase-orders/1/receive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"receiptKey":"delivery-2","batches":[
                                  {"lineId":2,"producedAt":"%s","acceptedQuantity":1},
                                  {"lineId":2,"producedAt":"%s","acceptedQuantity":1}
                                ]}
                                """.formatted(earlier, today)))
                .andExpect(jsonPath("$.data.status").value(40))
                .andExpect(jsonPath("$.data.equipmentNumbers.length()").value(2));

        ArgumentCaptor<EquipmentItem> items = ArgumentCaptor.forClass(EquipmentItem.class);
        verify(itemService, times(2)).save(items.capture());
        assertEquals(List.of(earlier, today), items.getAllValues().stream().map(EquipmentItem::getProducedAt).toList());
    }

    @Test
    void exceedsOutstandingWhenArrivalCountIncludesReturnedUnits() throws Exception {
        mvc.perform(post("/api/purchase-orders/1/receive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"receiptKey":"delivery-3","batches":[{
                                  "lineId":2,"producedAt":"%s","acceptedQuantity":2,
                                  "rejectedQuantity":1,"rejectionReason":"铭牌损坏"
                                }]}
                                """.formatted(LocalDate.now())))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("到货数量超过明细待收数量：2"));
        verifyNoInteractions(itemService);
        verify(flowMapper, never()).insertReceipt(any());
    }

    private String receipt(LocalDate producedAt) {
        return "{\"lines\":[{\"lineId\":2,\"producedAt\":\"" + producedAt + "\"}]}";
    }
}
