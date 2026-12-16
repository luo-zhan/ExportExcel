package io.github.luozhan.excel.paramhandle.req.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * {@link MybatisPlusPageParamHandler} 单元测试。
 */
class MybatisPlusPageParamHandlerTest {

    private final MybatisPlusPageParamHandler handler = new MybatisPlusPageParamHandler();

    @Test
    @DisplayName("应将页码/页大小设置到 IPage，并禁用 count 查询")
    void shouldApplyPageNumAndSizeAndDisableCount() {
        IPage<?> page = mock(IPage.class);

        int pageNum = 1;
        int pageSize = 10;

        // 执行
        handler.accept(page, pageNum, pageSize);

        // 验证 3 个行为 100% 覆盖
        verify(page).setCurrent(pageNum);    // 验证设置页码
        verify(page).setSize(pageSize);      // 验证设置页大小
        verify(page).setTotal(-1);           // 验证设置 total=-1 关闭 count
    }

    @Test
    @DisplayName("countTotal=true 时应恢复 count 查询，用于异步导出统计总数")
    void shouldEnableCountWhenTotalRequired() {
        Page<Object> page = new Page<>();

        handler.accept(page, 1, 10, true);
        assertEquals(1L, page.getCurrent());
        assertEquals(10L, page.getSize());
        assertEquals(0L, page.getTotal(), "total 置 0 表示需要执行 count 查询");
        assertTrue(page.searchCount(), "MyBatis-Plus 应以 total>=0 判定需要 count");

        // 首批统计完成后，后续批次应重新关闭 count
        handler.accept(page, 2, 10, false);
        assertEquals(-1L, page.getTotal());
        assertFalse(page.searchCount());
    }

    @Test
    @DisplayName("应能读到分页对象上的总条数，关闭 count 后为 -1")
    void shouldExposeTotalFromPage() {
        Page<Object> page = new Page<>();

        handler.accept(page, 1, 10);
        assertEquals(-1L, handler.getTotal(page), "关闭 count 时 total 为 -1，表示总数未知");

        page.setTotal(66L);
        assertEquals(66L, handler.getTotal(page), "count 查询完成后应能读到真实总数");
    }
}
