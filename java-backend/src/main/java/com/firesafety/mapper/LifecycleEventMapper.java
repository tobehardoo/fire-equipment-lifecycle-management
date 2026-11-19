package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.firesafety.entity.LifecycleEvent;
import org.apache.ibatis.annotations.Mapper;

/**
 * 器材履历 Mapper 接口。
 *
 * <p>只暴露基础查询与插入：履历不支持更新与删除。
 */
@Mapper
public interface LifecycleEventMapper extends BaseMapper<LifecycleEvent> {

}
