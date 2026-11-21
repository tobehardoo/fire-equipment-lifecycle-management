package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.firesafety.dto.EquipmentItemView;
import com.firesafety.entity.EquipmentItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * 器材个体 Mapper 接口。
 *
 * <p>这里刻意没有任何"数量字段"的读写方法：可用台数一律实时聚合，
 * 见 docs/adr/0003-equipment-item-replaces-quantity-inventory.md。
 */
@Mapper
public interface EquipmentItemMapper extends BaseMapper<EquipmentItem> {

    /**
     * 台账查询：器材 + 型号名 + 点位名，一次 JOIN 取齐一屏数据。
     *
     * <p>不用分页 SQL，是因为风险等级与剩余天数是算出来的、还要按它筛选与排序；
     * 在 ADR 0002 的千人以内规模下（器材以千计），一次取回、内存分页更简单，
     * 也保证"风险判定"只有 {@code ComplianceRisk} 一处实现。
     */
    @Select("<script>"
            + "SELECT i.*, m.name AS model_name, l.name AS location_name "
            + "FROM equipment_item i "
            + "LEFT JOIN equipment_model m ON m.id = i.model_id AND m.deleted = 0 "
            + "LEFT JOIN placement_location l ON l.id = i.location_id AND l.deleted = 0 "
            + "WHERE i.deleted = 0 "
            + "<if test='keyword != null and keyword != \"\"'>"
            + " AND (i.equipment_no LIKE CONCAT('%', #{keyword}, '%') "
            + "      OR i.serial_no LIKE CONCAT('%', #{keyword}, '%')) </if>"
            + "<if test='modelId != null'> AND i.model_id = #{modelId} </if>"
            + "<if test='locationId != null'> AND i.location_id = #{locationId} </if>"
            + "<if test='status != null'> AND i.status = #{status} </if>"
            + "ORDER BY i.equipment_no ASC"
            + "</script>")
    List<EquipmentItemView> selectViewList(@Param("keyword") String keyword,
                                          @Param("modelId") Long modelId,
                                          @Param("locationId") Long locationId,
                                          @Param("status") Integer status);

    /**
     * 统计某型号在指定阶段下的器材台数，用于"可用台数"聚合。
     *
     * @param modelId    型号ID
     * @param status     生命周期阶段编码
     * @param locationId 点位ID，为 null 时不限点位
     * @return 台数
     */
    @Select("<script>"
            + "SELECT COUNT(1) FROM equipment_item "
            + "WHERE deleted = 0 AND model_id = #{modelId} AND status = #{status} "
            + "<if test='locationId != null'> AND location_id = #{locationId} </if>"
            + "</script>")
    long countByModelAndStatus(@Param("modelId") Long modelId,
                              @Param("status") Integer status,
                              @Param("locationId") Long locationId);

    /**
     * 一次锁定所有到期待办的候选器材，再从锁定后的期限生成待办。
     * 同一顺序适用于定时与手动扫描。器材更新取得同一行锁，避免扫描复活旧待办。
     */
    @Select("SELECT * FROM equipment_item WHERE deleted = 0 AND ("
            + "(status = 30 AND (next_inspection_at <= #{horizon} OR next_maintenance_at <= #{horizon})) "
            + "OR (status NOT IN (50, 60) AND expire_at < #{today})) "
            + "ORDER BY id FOR UPDATE")
    List<EquipmentItem> lockDueItems(@Param("today") LocalDate today, @Param("horizon") LocalDate horizon);
}
