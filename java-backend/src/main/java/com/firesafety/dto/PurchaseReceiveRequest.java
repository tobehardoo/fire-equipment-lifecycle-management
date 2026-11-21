package com.firesafety.dto;

import java.time.LocalDate;
import java.util.List;

/** 收货时按采购明细提供该批器材铭牌上的生产日期。 */
public record PurchaseReceiveRequest(List<Line> lines) {

    public record Line(Long lineId, LocalDate producedAt) {
    }
}
