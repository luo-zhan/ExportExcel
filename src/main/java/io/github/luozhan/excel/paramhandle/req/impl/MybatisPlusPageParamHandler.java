package io.github.luozhan.excel.paramhandle.req.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import io.github.luozhan.excel.paramhandle.req.PageParamHandler;

/**
 * Mybatis-Plus 分页对象处理器
 * <p>
 * 默认关闭 count 查询以提升性能；异步导出需要总条数计算进度时，
 * 由组件以 {@code countTotal=true} 调用四参方法开启 count。
 *
 * @author luozhan
 * @since 2026-04-30
 */
public class MybatisPlusPageParamHandler extends PageParamHandler<IPage<?>> {

    @Override
    public void accept(IPage<?> page, int pageNumber, int pageSize) {
        accept(page, pageNumber, pageSize, false);
    }

    @Override
    public void accept(IPage<?> page, int pageNumber, int pageSize, boolean countTotal) {
        page.setCurrent(pageNumber);
        page.setSize(pageSize);
        // MyBatis-Plus 以 total < 0 作为「不执行 count」的标记，置 0 恢复总数查询。
        // 这里只写不读：项目启用 Spring Data Web 时，接口类型入参会被投影代理（backing map），
        // 读取 getTotal() 可能因拆箱失败，因此不先读旧值。
        page.setTotal(countTotal ? 0 : -1);
    }

    @Override
    public long getTotal(IPage<?> page) {
        return page.getTotal();
    }
}
