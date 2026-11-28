package com.firesafety.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record PurchaseReceiptView(Long id, LocalDateTime receivedAt, Long receivedBy,
                                  int orderStatus, List<Batch> batches) {

    public record Batch(Long lineId, LocalDate producedAt, int acceptedQuantity,
                        int rejectedQuantity, String rejectionReason, List<String> equipmentNumbers) {
    }
}
