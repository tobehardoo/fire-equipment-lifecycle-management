package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.common.enums.ResultCode;
import com.firesafety.common.exception.BusinessException;
import com.firesafety.entity.PlacementLocation;
import com.firesafety.mapper.PlacementLocationMapper;
import com.firesafety.service.PlacementLocationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

/**
 * 点位服务实现。
 */
@Service
public class PlacementLocationServiceImpl extends ServiceImpl<PlacementLocationMapper, PlacementLocation>
        implements PlacementLocationService {

    private final JdbcTemplate jdbc;

    public PlacementLocationServiceImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public boolean updateById(PlacementLocation location) {
        var buildings = jdbc.queryForList("SELECT building FROM placement_location WHERE id = ? AND deleted = 0 FOR UPDATE",
                String.class, location.getId());
        if (buildings.isEmpty()) {
            return false;
        }
        if (location.getBuilding() != null && !Objects.equals(location.getBuilding(), buildings.get(0))
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM facility_system WHERE location_id = ?)", Boolean.class, location.getId()))) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "已登记消防设施的点位不能改变所属楼栋");
        }
        return super.updateById(location);
    }

    @Override
    public Page<PlacementLocation> pageLocations(Page<PlacementLocation> page, String keyword, String building) {
        LambdaQueryWrapper<PlacementLocation> wrapper = new LambdaQueryWrapper<>();
        BusinessDataScope.current().filter(wrapper, PlacementLocation::getId);

        if (StringUtils.hasText(keyword)) {
            wrapper.and(w -> w.like(PlacementLocation::getLocationCode, keyword)
                    .or()
                    .like(PlacementLocation::getName, keyword));
        }

        if (StringUtils.hasText(building)) {
            wrapper.eq(PlacementLocation::getBuilding, building);
        }

        wrapper.orderByAsc(PlacementLocation::getLocationCode);

        return baseMapper.selectPage(page, wrapper);
    }

    @Override
    public List<PlacementLocation> listAll() {
        LambdaQueryWrapper<PlacementLocation> wrapper = new LambdaQueryWrapper<>();
        BusinessDataScope.current().filter(wrapper, PlacementLocation::getId);
        wrapper.orderByAsc(PlacementLocation::getLocationCode);
        return baseMapper.selectList(wrapper);
    }

    @Override
    public boolean existsLocationCode(String locationCode, Long excludeId) {
        if (!StringUtils.hasText(locationCode)) {
            return false;
        }
        LambdaQueryWrapper<PlacementLocation> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PlacementLocation::getLocationCode, locationCode);
        if (excludeId != null) {
            wrapper.ne(PlacementLocation::getId, excludeId);
        }
        return baseMapper.selectCount(wrapper) > 0;
    }

    @Override
    public PlacementLocation getByLocationCode(String locationCode) {
        if (!StringUtils.hasText(locationCode)) {
            return null;
        }
        LambdaQueryWrapper<PlacementLocation> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(PlacementLocation::getLocationCode, locationCode);
        return baseMapper.selectOne(wrapper);
    }
}
