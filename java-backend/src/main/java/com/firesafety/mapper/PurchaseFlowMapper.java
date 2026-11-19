package com.firesafety.mapper;

import com.firesafety.dto.OrderLine;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.List;

/**
 * 采购履约链路的专有 SQL。
 *
 * <p>这里不建 order_detail 实体：行只需要按型号读写，用 DTO 承接比维护一个
 * 只服务单条链路的实体更直接。旧域那套以 part_id 计量的实体已随领域改造移除。
 */
@Mapper
public interface PurchaseFlowMapper {

    /**
     * 写入采购单行。小计在 SQL 内计算，避免应用层与数据库两处各算一遍。
     */
    @Insert("INSERT INTO order_detail (order_id, model_id, quantity, unit_price, subtotal, "
            + "inbound_quantity, deleted, create_time, update_time) "
            + "VALUES (#{orderId}, #{modelId}, #{quantity}, #{unitPrice}, "
            + "#{unitPrice} * #{quantity}, 0, 0, now(), now())")
    int insertOrderLine(@Param("orderId") Long orderId,
                        @Param("modelId") Long modelId,
                        @Param("quantity") Integer quantity,
                        @Param("unitPrice") BigDecimal unitPrice);

    /**
     * 查询某采购单的全部行。
     */
    @Select("SELECT id, order_id AS orderId, model_id AS modelId, quantity, unit_price AS unitPrice, "
            + "subtotal, inbound_quantity AS inboundQuantity "
            + "FROM order_detail WHERE order_id = #{orderId} AND deleted = 0 ORDER BY id")
    List<OrderLine> selectLines(@Param("orderId") Long orderId);

    /**
     * 原子抢占收货权：只有状态仍为"采购中"时才能改成"已入库"。
     *
     * <p>返回 1 表示本事务抢到了独占权，可以继续生成器材；
     * 返回 0 说明另一个并发收货已经抢先，调用方必须整体放弃。
     * 仅靠"先 SELECT 判断再 updateById"在 READ COMMITTED 下挡不住并发双收。
     */
    @Update("UPDATE purchase_order SET status = #{receivedStatus}, "
            + "actual_delivery_date = #{today}, update_time = now() "
            + "WHERE id = #{orderId} AND deleted = 0 AND status = #{purchasingStatus}")
    int claimForReceive(@Param("orderId") Long orderId,
                        @Param("purchasingStatus") Integer purchasingStatus,
                        @Param("receivedStatus") Integer receivedStatus,
                        @Param("today") java.time.LocalDate today);

    /**
     * 累加已入库数量。
     */
    @Update("UPDATE order_detail SET inbound_quantity = inbound_quantity + #{delta}, "
            + "update_time = now() WHERE id = #{lineId} AND deleted = 0")
    int addInboundQuantity(@Param("lineId") Long lineId, @Param("delta") int delta);

    /**
     * 取下一个器材编号序号。
     *
     * <p>用数据库序列而不是"查最大值 +1"：并发收货时后者会撞号，
     * 而编号唯一是器材台账的底线。
     */
    @Select("SELECT nextval('equipment_no_seq')")
    Long nextEquipmentSeq();

    /**
     * 取下一个采购申请号序号。
     */
    @Select("SELECT nextval('purchase_request_no_seq')")
    Long nextRequestSeq();

    /**
     * 取下一个采购单号序号。
     */
    @Select("SELECT nextval('purchase_order_no_seq')")
    Long nextOrderSeq();
}
