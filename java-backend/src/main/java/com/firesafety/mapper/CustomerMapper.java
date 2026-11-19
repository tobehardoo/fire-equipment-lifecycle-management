package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.firesafety.entity.Customer;
import org.apache.ibatis.annotations.Mapper;

/**
 * 客户 Mapper 接口
 */
@Mapper
public interface CustomerMapper extends BaseMapper<Customer> {

}