package com.firesafety.common;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 分页计算的边界断言。
 *
 * <p>这些值不会出现在正常操作里，但分页接口是公开的：
 * 传两个极大的 long 不能把接口打成 500，也不能给出负的总页数。
 */
class PageResultTest {

    @Test
    @DisplayName("总页数用先减一再加一计算，极大值不溢出")
    void totalPagesDoNotOverflow() {
        PageResult<String> page = PageResult.of(1L, Long.MAX_VALUE, Long.MAX_VALUE, List.of("x"));
        assertEquals(1L, page.getPages());
    }

    @Test
    @DisplayName("正常分页结果不变")
    void normalPagingIsUnchanged() {
        PageResult<String> page = PageResult.of(2L, 10L, 25L, List.of("x"));
        assertEquals(3L, page.getPages());
    }

    @Test
    @DisplayName("空列表总页数为 0，不出现 0/0")
    void emptyResultHasZeroPages() {
        assertEquals(0L, PageResult.of(1L, 10L, 0L, List.of()).getPages());
    }

    @Test
    @DisplayName("size 为 0 或 null 时不除零")
    void zeroSizeIsSafe() {
        assertEquals(0L, PageResult.of(1L, 0L, 5L, List.of()).getPages());
        assertEquals(0L, PageResult.of(1L, null, 5L, List.of()).getPages());
    }
}
