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
     * 查询在某日期之前需要检验的在用器材，供到期引擎与主动巡检使用。
     *
     * <p>只取"在用"阶段：在库器材尚未启用，不产生检验义务。
     */
    @Select("SELECT * FROM equipment_item "
            + "WHERE deleted = 0 AND status = 30 "
            + "AND next_inspection_at IS NOT NULL AND next_inspection_at <= #{deadline} "
            + "ORDER BY next_inspection_at ASC")
    List<EquipmentItem> selectInspectionDueBefore(@Param("deadline") LocalDate deadline);

    /**
     * 查询在某日期之前需要维保的在用器材。
     */
    @Select("SELECT * FROM equipment_item "
            + "WHERE deleted = 0 AND status = 30 "
            + "AND next_maintenance_at IS NOT NULL AND next_maintenance_at <= #{deadline} "
            + "ORDER BY next_maintenance_at ASC")
    List<EquipmentItem> selectMaintenanceDueBefore(@Param("deadline") LocalDate deadline);

    /**
     * 查询已超过报废期限但尚未进入待报废的器材。
     *
     * <p>阶段过滤掉 50/60，避免对已在报废流程中的器材重复生成待办。
     */
    @Select("SELECT * FROM equipment_item "
            + "WHERE deleted = 0 AND status NOT IN (50, 60) "
            + "AND expire_at IS NOT NULL AND expire_at < #{today} "
            + "ORDER BY expire_at ASC")
    List<EquipmentItem> selectBeyondServiceLife(@Param("today") LocalDate today);
}
