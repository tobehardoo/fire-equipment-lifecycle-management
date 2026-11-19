package com.firesafety.config;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.firesafety.entity.EquipmentModel;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 自动填充处理器回归测试。
 *
 * <p>背景：插入时必须填 {@code deleted = 0}。这个字段一旦留空，逻辑删除的查询条件
 * （{@code deleted = 0}）就会把刚写入的行排除掉，表现为"新增成功但列表里没有"，
 * 而且不抛任何异常。
 */
class MetaObjectHandlerTest {

    /**
     * {@code strictFill} 依赖 TableInfo，而 TableInfo 只在 MyBatis 初始化实体时注册。
     * 纯单元测试里没有 SqlSessionFactory，需要手动初始化一次。
     */
    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""),
                EquipmentModel.class);
    }

    @Test
    @DisplayName("插入时填充逻辑删除标记与时间戳")
    void insertFillsLogicDeleteFlagAndTimestamps() {
        MetaObjectHandler handler = new MyBatisPlusConfig().metaObjectHandler();
        EquipmentModel model = new EquipmentModel();

        handler.insertFill(SystemMetaObject.forObject(model));

        assertEquals(0, model.getDeleted(), "deleted 必须为 0，否则新行对查询不可见");
        assertNotNull(model.getCreateTime(), "create_time 应被填充");
        assertNotNull(model.getUpdateTime(), "update_time 应被填充");
    }

    @Test
    @DisplayName("更新时刷新更新时间")
    void updateFillsUpdateTime() {
        MetaObjectHandler handler = new MyBatisPlusConfig().metaObjectHandler();
        EquipmentModel model = new EquipmentModel();
        model.setId(1L);

        handler.updateFill(SystemMetaObject.forObject(model));

        assertNotNull(model.getUpdateTime(), "update_time 应被刷新");
    }
}
