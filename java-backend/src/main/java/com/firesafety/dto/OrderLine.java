package com.firesafety.dto;

import java.math.BigDecimal;

/**
 * 采购单行。
 *
 * <p>新域的行以型号计量（model_id），与旧域的"零部件 + 数量"不同：
 * 型号确定检验周期，收货时才知道每台器材该多久检一次。
 */
public class OrderLine {

    private Long id;

    private Long orderId;

    private Long modelId;

    private Integer quantity;

    private BigDecimal unitPrice;

    private BigDecimal subtotal;

    /**
     * 已实体化入库数量：收货时按台生成器材，这里记录进度
     */
    private Integer inboundQuantity;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public Long getModelId() {
        return modelId;
    }

    public void setModelId(Long modelId) {
        this.modelId = modelId;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }

    public BigDecimal getUnitPrice() {
        return unitPrice;
    }

    public void setUnitPrice(BigDecimal unitPrice) {
        this.unitPrice = unitPrice;
    }

    public BigDecimal getSubtotal() {
        return subtotal;
    }

    public void setSubtotal(BigDecimal subtotal) {
        this.subtotal = subtotal;
    }

    public Integer getInboundQuantity() {
        return inboundQuantity;
    }

    public void setInboundQuantity(Integer inboundQuantity) {
        this.inboundQuantity = inboundQuantity;
    }
}
