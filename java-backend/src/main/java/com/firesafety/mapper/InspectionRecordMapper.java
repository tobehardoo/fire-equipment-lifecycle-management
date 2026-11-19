package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.firesafety.entity.InspectionRecord;
import org.apache.ibatis.annotations.Mapper;

/**
 * 巡检记录 Mapper 接口
 */
@Mapper
public interface InspectionRecordMapper extends BaseMapper<InspectionRecord> {

}
