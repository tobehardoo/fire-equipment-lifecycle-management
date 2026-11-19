package com.firesafety.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.firesafety.entity.EquipmentModel;

import java.util.List;

/**
 * 器材型号服务接口。
 *
 * <p>型号是检验周期与使用年限的配置载体，因此不提供删除能力：
 * 已被器材引用的型号一旦删除，到期计算就会失去依据。停用应通过业务状态表达，
 * 而不是逻辑删除。
 */
public interface EquipmentModelService extends IService<EquipmentModel> {

    /**
     * 分页查询型号。
     *
     * @param page     分页参数
     * @param keyword  型号编码或名称关键字（可选）
     * @param category 器材类别（可选）
     * @return 分页结果
     */
    Page<EquipmentModel> pageModels(Page<EquipmentModel> page, String keyword, String category);

    /**
     * 按类别查询型号，用于采购申请与点位配置时的下拉选项。
     */
    List<EquipmentModel> listByCategory(String category);

    /**
     * 判断型号编码是否已存在。
     *
     * @param modelCode 型号编码
     * @param excludeId 需要排除的ID，新增时传 null
     */
    boolean existsModelCode(String modelCode, Long excludeId);

    /**
     * 按型号编码查询，不存在时返回 null。
     */
    EquipmentModel getByModelCode(String modelCode);
}
