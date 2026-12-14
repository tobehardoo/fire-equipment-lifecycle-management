package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.entity.PurchaseOrder;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 采购订单 Mapper 接口
 */
@Mapper
public interface PurchaseOrderMapper extends BaseMapper<PurchaseOrder> {

    @Select("SELECT * FROM purchase_order WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    PurchaseOrder selectForReceipt(@Param("id") Long id);

    @Select("""
            <script>
            SELECT o.*, r.target_location_id AS target_location_id FROM purchase_order o
            LEFT JOIN purchase_request r ON r.id = o.request_id AND r.deleted = 0
            WHERE o.deleted = 0
            <if test='status != null'>AND o.status = #{status}</if>
            <if test='requestId != null'>AND o.request_id = #{requestId}</if>
            <if test='keyword != null and keyword != ""'>
                AND (o.order_number ILIKE CONCAT('%', #{keyword}, '%')
                     OR r.request_no ILIKE CONCAT('%', #{keyword}, '%'))
            </if>
            <if test='locationIds != null'>
            <choose>
                <when test='locationIds.isEmpty()'>AND 1 = 0</when>
                <otherwise>
                    AND r.target_location_id IN
                    <foreach collection='locationIds' item='locationId' open='(' separator=',' close=')'>
                        #{locationId}
                    </foreach>
                </otherwise>
            </choose>
            </if>
            ORDER BY o.order_time DESC, o.id DESC
            </script>
            """)
    Page<PurchaseOrder> selectPageWithTargetAndKeyword(Page<PurchaseOrder> page, @Param("status") Integer status,
                                                       @Param("requestId") Long requestId, @Param("locationIds") List<Long> locationIds,
                                                       @Param("keyword") String keyword);

    default Page<PurchaseOrder> selectPageWithTarget(Page<PurchaseOrder> page, Integer status,
                                                     Long requestId, List<Long> locationIds) {
        return selectPageWithTargetAndKeyword(page, status, requestId, locationIds, null);
    }

    /**
     * 物理删除订单（绕过 @TableLogic 软删除，直接从数据库删除）
     */
    @Delete("DELETE FROM purchase_order WHERE id = #{id}")
    int physicalDeleteById(@Param("id") Long id);
}
