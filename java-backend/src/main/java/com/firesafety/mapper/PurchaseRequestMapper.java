package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.dto.PurchaseRequestView;
import com.firesafety.entity.PurchaseRequest;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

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
            + "ORDER BY r.status ASC, r.create_time DESC"
            + "</script>")
    IPage<PurchaseRequestView> selectViewPage(Page<PurchaseRequestView> page,
                                              @Param("status") Integer status,
                                              @Param("modelId") Long modelId);
}
