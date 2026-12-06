package com.firesafety.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.firesafety.dto.TodoView;
import com.firesafety.entity.Todo;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * 待办 Mapper 接口
 */
@Mapper
public interface TodoMapper extends BaseMapper<Todo> {

    /**
     * 待办列表：一次 JOIN 带出器材编号、型号名与点位名。
     *
     * <p>先急后缓：优先级升序（1 最高），同日到期按到期日升序；
     * 已处理的排在后面，避免处理完一条就跳位。
     */
    String LOCATION_FILTER = "<if test='locationIds != null'>"
            + "<choose><when test='locationIds.isEmpty()'> AND 1 = 0 </when>"
            + "<otherwise> AND i.location_id IN "
            + "<foreach collection='locationIds' item='locationId' separator=',' open='(' close=')'>"
            + "#{locationId}</foreach></otherwise></choose></if>";
    String VIEW_QUERY = "SELECT t.*, i.equipment_no AS equipment_no, m.name AS model_name, "
            + "i.location_id AS location_id, l.name AS location_name "
            + "FROM todo t "
            + "LEFT JOIN equipment_item i ON i.id = t.item_id "
            + "LEFT JOIN equipment_model m ON m.id = i.model_id AND m.deleted = 0 "
            + "LEFT JOIN placement_location l ON l.id = i.location_id AND l.deleted = 0 "
            + "WHERE t.deleted = 0 "
            + "<if test='status != null'> AND t.status = #{status} </if>"
            + "<if test='todoType != null'> AND t.todo_type = #{todoType} </if>"
            + "<if test='priority != null'> AND t.priority = #{priority} </if>"
            + "<if test='dueBefore != null'> AND t.due_date &lt; #{dueBefore} </if>";
    String VIEW_ORDER = " ORDER BY t.status ASC, t.priority ASC, t.due_date ASC, t.id ASC ";

    @Select("<script>" + VIEW_QUERY + VIEW_ORDER + "</script>")
    IPage<TodoView> selectViewPage(Page<TodoView> page,
                                   @Param("status") Integer status,
                                   @Param("todoType") String todoType,
                                   @Param("priority") Integer priority,
                                   @Param("dueBefore") LocalDate dueBefore);

    @Select("<script>" + VIEW_QUERY + LOCATION_FILTER + VIEW_ORDER + "</script>")
    IPage<TodoView> selectViewPageInLocations(Page<TodoView> page,
                                              @Param("status") Integer status,
                                              @Param("todoType") String todoType,
                                              @Param("priority") Integer priority,
                                              @Param("dueBefore") LocalDate dueBefore,
                                              @Param("locationIds") List<Long> locationIds);

    @Select("<script>SELECT count(*) FROM todo t JOIN equipment_item i ON i.id = t.item_id "
            + "WHERE t.deleted = 0 AND t.status = 0 AND i.deleted = 0 " + LOCATION_FILTER + "</script>")
    long countPendingInLocations(@Param("locationIds") List<Long> locationIds);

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
    @Insert("INSERT INTO todo (item_id, location_at_creation, todo_type, due_date, alert_window, priority, status, source, "
            + "deleted, create_time, update_time) "
            + "VALUES (#{itemId}, #{locationAtCreation}, #{todoType}, #{dueDate}, #{alertWindow}, #{priority}, 0, "
            + "#{source}, 0, now(), now()) "
            + "ON CONFLICT (item_id, todo_type, due_date) DO NOTHING")
    int insertIgnoreDuplicate(Todo todo);
}
