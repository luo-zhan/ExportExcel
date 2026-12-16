package io.github.luozhan.excel.paramhandle.req;

/**
 * 分页参数代理
 *
 * @param <T> 实际page类
 * @author luozhan
 * @since 2026-05-03
 */
public class PageParamProxy<T> {

    private final T pageDTO;
    private final PageParamHandler<T> pageParamHandler;

    public PageParamProxy(T pageDTO, PageParamHandler<T> pageParamHandler) {
        this.pageDTO = pageDTO;
        this.pageParamHandler = pageParamHandler;
    }

    public void setPageParam(int pageNum, int pageSize) {
        setPageParam(pageNum, pageSize, false);
    }

    /**
     * 设置分页参数。
     *
     * @param countTotal true=本次查询需填充总条数（异步导出采集进度用）
     */
    public void setPageParam(int pageNum, int pageSize, boolean countTotal) {
        pageParamHandler.accept(pageDTO, pageNum, pageSize, countTotal);
    }

    /**
     * 读取分页对象上的总条数，未知返回 -1。
     */
    public long getTotal() {
        return pageParamHandler.getTotal(pageDTO);
    }


}
