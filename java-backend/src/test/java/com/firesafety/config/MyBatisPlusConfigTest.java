package com.firesafety.config;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.InnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 拦截器注册回归测试。
 *
 * <p>背景：本项目自建 {@code sqlSessionFactory}，MyBatis-Plus 自动配置会退让。
 * 一旦忘记把拦截器挂到工厂上，分页会静默退化为全表查询、{@code @Version} 会静默失效，
 * 两者都不会报错，只能靠测试守住。
 */
class MyBatisPlusConfigTest {

    @Test
    @DisplayName("注册分页与乐观锁两个内部拦截器")
    void registersPaginationAndOptimisticLock() {
        MybatisPlusInterceptor interceptor = new MyBatisPlusConfig().mybatisPlusInterceptor();

        List<InnerInterceptor> inners = interceptor.getInterceptors();

        assertEquals(2, inners.size(), "内部拦截器数量应为 2");
        assertTrue(inners.stream().anyMatch(i -> i instanceof PaginationInnerInterceptor),
                "缺少分页拦截器，selectPage 将退化为全表查询");
        assertTrue(inners.stream().anyMatch(i -> i instanceof OptimisticLockerInnerInterceptor),
                "缺少乐观锁拦截器，@Version 将不会生效");
    }

    @Test
    @DisplayName("分页拦截器先于乐观锁，符合官方建议顺序")
    void paginationComesBeforeOptimisticLock() {
        MybatisPlusInterceptor interceptor = new MyBatisPlusConfig().mybatisPlusInterceptor();

        List<InnerInterceptor> inners = interceptor.getInterceptors();

        assertEquals(0, indexOfType(inners, PaginationInnerInterceptor.class));
        assertEquals(1, indexOfType(inners, OptimisticLockerInnerInterceptor.class));
    }

    private static int indexOfType(List<InnerInterceptor> inners, Class<?> type) {
        for (int i = 0; i < inners.size(); i++) {
            if (type.isInstance(inners.get(i))) {
                return i;
            }
        }
        return -1;
    }
}
