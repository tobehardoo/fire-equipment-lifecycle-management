package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.firesafety.entity.Todo;
import org.apache.ibatis.annotations.Insert;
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

    /**
     * 幂等插入：唯一键冲突时静默跳过。
     *
     * <p>这里不能用"捕获唯一键异常"来替代。PostgreSQL 在约束冲突后会中止整个事务，
     * 后续语句一律报 25P02「当前事务被终止」；在事务内 catch 住异常并不能让事务复活。
     * 只有让冲突在 SQL 层被吞掉，同一事务才能继续处理下一台器材。
     *
     * @return 1 表示确实插入，0 表示已存在而跳过
     */
    @Insert("INSERT INTO todo (item_id, todo_type, due_date, alert_window, priority, status, source, "
            + "deleted, create_time, update_time) "
            + "VALUES (#{itemId}, #{todoType}, #{dueDate}, #{alertWindow}, #{priority}, 0, "
            + "#{source}, 0, now(), now()) "
            + "ON CONFLICT (item_id, todo_type, due_date) DO NOTHING")
    int insertIgnoreDuplicate(Todo todo);
}
