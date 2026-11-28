package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.firesafety.auth.BusinessDataScope;
import com.firesafety.entity.PlacementLocation;
import com.firesafety.mapper.PlacementLocationMapper;
import com.firesafety.service.PlacementLocationService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 点位服务实现。
 */
@Service
public class PlacementLocationServiceImpl extends ServiceImpl<PlacementLocationMapper, PlacementLocation>
        implements PlacementLocationService {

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
