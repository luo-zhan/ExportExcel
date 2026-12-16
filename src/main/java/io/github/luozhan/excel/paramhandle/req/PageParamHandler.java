package io.github.luozhan.excel.paramhandle.req;

import org.springframework.core.ResolvableType;

/**
 * 分页参数处理器接口
 * 实现该接口并注入spring
 *
 * @param <T> 你项目使用的分页DTO类
 */
public abstract class PageParamHandler<T> {

    public abstract void accept(T page, int pageNumber, int pageSize);

    /**
     * 设置分页参数，并声明是否需要统计总数（异步导出计算进度时需要）。
     * <p>
     * 默认忽略 countTotal，直接复用三参方法，保证已有实现无需修改；
     * 需要支持总数查询的实现（如 MybatisPlusPageParamHandler）应重写本方法。
     *
     * @param countTotal true=本次查询需填充总条数；false=关闭总数查询以提升性能
     */
    public void accept(T page, int pageNumber, int pageSize, boolean countTotal) {
        accept(page, pageNumber, pageSize);
    }

    /**
     * 读取分页对象上的总条数。
     *
     * @return 总条数，未知返回 -1
     */
    public long getTotal(T page) {
        return -1;
    }

    /**
     * 子类继承指定的泛型
     */
    @SuppressWarnings("unchecked")
    public Class<T> getSupportType() {
        ResolvableType handlerType = ResolvableType.forInstance(this).as(PageParamHandler.class);
        return (Class<T>) handlerType.getGeneric(0).resolve();
    }


}
