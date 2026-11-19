package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.firesafety.entity.Todo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 待办 Mapper 接口
 */
@Mapper
public interface TodoMapper extends BaseMapper<Todo> {

    /**
     * 查询某器材当前未处理的待办，用于避免重复生成与判断是否需要升级优先级。
     */
    @Select("SELECT * FROM todo "
            + "WHERE deleted = 0 AND item_id = #{itemId} AND status = 0 "
            + "AND todo_type = #{todoType} "
            + "ORDER BY due_date ASC")
    List<Todo> selectPendingByItemAndType(@Param("itemId") Long itemId,
                                          @Param("todoType") String todoType);
}
