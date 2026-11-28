package com.firesafety.dto;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class PurchaseReceiptRow {
    private Long id;
    private Long orderId;
    private String receiptKey;
    private String requestHash;
    private LocalDateTime receivedAt;
    private Long receivedBy;
    private int orderStatus;
    private String batchesJson;
}
