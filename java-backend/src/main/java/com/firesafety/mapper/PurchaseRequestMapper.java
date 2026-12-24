package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.dto.PurchaseRequestView;
import com.firesafety.entity.PurchaseRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 采购申请 Mapper 接口
 */
@Mapper
public interface PurchaseRequestMapper extends BaseMapper<PurchaseRequest> {

    /**
     * 审批列表用的视图查询：一次 JOIN 取齐型号名、申请人名、目标点位名。
     *
     * <p>申请人取 real_name，落空时退回 username——审批时"谁提的"必须能显示出来，
     * 显示成空或一串数字都等于没有留痕。
     */
    default IPage<PurchaseRequestView> selectViewPage(Page<PurchaseRequestView> page,
                                                      Integer status,
                                                      Long modelId,
                                                      Long requestId,
                                                      List<Long> locationIds) {
        return selectViewPageWithKeyword(page, status, modelId, requestId, null, locationIds);
    }

    @Select("<script>"
            + "SELECT r.*, m.name AS model_name, "
            + "       COALESCE(u.real_name, u.username) AS applicant_name, "
            + "       l.name AS location_name "
            + "FROM purchase_request r "
            + "LEFT JOIN equipment_model m ON m.id = r.model_id AND m.deleted = 0 "
            + "LEFT JOIN app_user u ON u.id = r.applicant_id "
            + "LEFT JOIN placement_location l ON l.id = r.target_location_id AND l.deleted = 0 "
            + "WHERE r.deleted = 0 "
            + "<if test='status != null'> AND r.status = #{status} </if>"
            + "<if test='modelId != null'> AND r.model_id = #{modelId} </if>"
            + "<if test='requestId != null'> AND r.id = #{requestId} </if>"
            + "<if test='keyword != null and keyword != \"\"'>"
            + " AND (r.request_no ILIKE CONCAT('%', #{keyword}, '%') "
            + "      OR m.name ILIKE CONCAT('%', #{keyword}, '%') "
            + "      OR l.name ILIKE CONCAT('%', #{keyword}, '%')) </if>"
            + "<if test='locationIds != null'>"
            + "  <choose><when test='locationIds.isEmpty()'>AND 1 = 0</when>"
            + "  <otherwise>AND r.target_location_id IN "
            + "    <foreach collection='locationIds' item='locationId' open='(' separator=',' close=')'>"
            + "    #{locationId}</foreach></otherwise></choose></if>"
            + " ORDER BY r.status ASC, r.create_time DESC "
            + "</script>")
    IPage<PurchaseRequestView> selectViewPageWithKeyword(Page<PurchaseRequestView> page,
                                                         @Param("status") Integer status,
                                                         @Param("modelId") Long modelId,
                                                         @Param("requestId") Long requestId,
                                                         @Param("keyword") String keyword,
                                                         @Param("locationIds") List<Long> locationIds);

    /**
     * 条件审批：只有状态仍是"待审批"时才能落审批结论。
     *
     * <p>并发 approve / reject 时，两个事务都会先读到 PENDING，
     * 但只有先提交的那条 UPDATE 能命中 1 行；另一条必须放弃，
     * 否则后提交者会覆盖审批人和审批结果，审计链断裂。
     */
    @Update("UPDATE purchase_request SET status = #{targetStatus}, approver_id = #{approverId}, "
            + "approved_at = now(), reject_reason = #{rejectReason}, update_time = now() "
            + "WHERE id = #{requestId} AND deleted = 0 AND status = #{pendingStatus}")
    int decideIfPending(@Param("requestId") Long requestId,
                        @Param("pendingStatus") Integer pendingStatus,
                        @Param("targetStatus") Integer targetStatus,
                        @Param("approverId") Long approverId,
                        @Param("rejectReason") String rejectReason);
}
