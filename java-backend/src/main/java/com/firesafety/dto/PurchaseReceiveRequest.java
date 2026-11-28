package com.firesafety.dto;

import java.time.LocalDate;
import java.util.List;

/** 支持按批次收货，并接受旧客户端的整单入库格式。 */
public record PurchaseReceiveRequest(List<Line> lines, String receiptKey, List<Batch> batches) {

    public PurchaseReceiveRequest(List<Line> lines) {
        this(lines, null, null);
    }

    public record Line(Long lineId, LocalDate producedAt) {
    }

    public record Batch(Long lineId, LocalDate producedAt, Integer acceptedQuantity,
                        Integer rejectedQuantity, String rejectionReason) {
    }
}
