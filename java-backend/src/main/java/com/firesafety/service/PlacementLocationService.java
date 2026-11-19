package com.firesafety.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.firesafety.entity.PlacementLocation;

import java.util.List;

/**
 * 点位服务接口。
 *
 * <p>点位是器材的归属位置，删除点位会让在用器材失去归属，
 * 因此这里不提供删除能力，停用应由业务状态表达。
 */
public interface PlacementLocationService extends IService<PlacementLocation> {

    /**
     * 分页查询点位。
     *
     * @param page     分页参数
     * @param keyword  点位编码或名称关键字（可选）
     * @param building 楼栋（可选）
     * @return 分页结果
     */
    Page<PlacementLocation> pageLocations(Page<PlacementLocation> page, String keyword, String building);

    /**
     * 查询全部点位，用于器材启用与调拨时的下拉选项。
     */
    List<PlacementLocation> listAll();

    /**
     * 判断点位编码是否已存在。
     *
     * @param locationCode 点位编码
     * @param excludeId    需要排除的ID，新增时传 null
     */
    boolean existsLocationCode(String locationCode, Long excludeId);

    /**
     * 按点位编码查询，不存在时返回 null。
     */
    PlacementLocation getByLocationCode(String locationCode);
}
