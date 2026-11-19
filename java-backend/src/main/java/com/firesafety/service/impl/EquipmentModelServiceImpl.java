package com.firesafety.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.firesafety.entity.EquipmentModel;
import com.firesafety.mapper.EquipmentModelMapper;
import com.firesafety.service.EquipmentModelService;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 器材型号服务实现。
 */
@Service
public class EquipmentModelServiceImpl extends ServiceImpl<EquipmentModelMapper, EquipmentModel>
        implements EquipmentModelService {

    @Override
    public Page<EquipmentModel> pageModels(Page<EquipmentModel> page, String keyword, String category) {
        LambdaQueryWrapper<EquipmentModel> wrapper = new LambdaQueryWrapper<>();

        if (StringUtils.hasText(keyword)) {
            // 编码与名称任一命中即可，前端只给一个搜索框
            wrapper.and(w -> w.like(EquipmentModel::getModelCode, keyword)
                    .or()
                    .like(EquipmentModel::getName, keyword));
        }

        if (StringUtils.hasText(category)) {
            wrapper.eq(EquipmentModel::getCategory, category);
        }

        wrapper.orderByAsc(EquipmentModel::getCategory)
                .orderByAsc(EquipmentModel::getModelCode);

        return baseMapper.selectPage(page, wrapper);
    }

    @Override
    public List<EquipmentModel> listByCategory(String category) {
        LambdaQueryWrapper<EquipmentModel> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(category)) {
            wrapper.eq(EquipmentModel::getCategory, category);
        }
        wrapper.orderByAsc(EquipmentModel::getModelCode);
        return baseMapper.selectList(wrapper);
    }

    @Override
    public boolean existsModelCode(String modelCode, Long excludeId) {
        if (!StringUtils.hasText(modelCode)) {
            return false;
        }
        LambdaQueryWrapper<EquipmentModel> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(EquipmentModel::getModelCode, modelCode);
        if (excludeId != null) {
            wrapper.ne(EquipmentModel::getId, excludeId);
        }
        return baseMapper.selectCount(wrapper) > 0;
    }

    @Override
    public EquipmentModel getByModelCode(String modelCode) {
        if (!StringUtils.hasText(modelCode)) {
            return null;
        }
        LambdaQueryWrapper<EquipmentModel> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(EquipmentModel::getModelCode, modelCode);
        return baseMapper.selectOne(wrapper);
    }
}
