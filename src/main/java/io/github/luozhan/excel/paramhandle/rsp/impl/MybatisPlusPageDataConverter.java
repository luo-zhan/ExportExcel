package io.github.luozhan.excel.paramhandle.rsp.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import io.github.luozhan.excel.paramhandle.rsp.ExcelDataConverter;
import io.github.luozhan.excel.paramhandle.rsp.ExcelTotalAware;

import java.util.List;

/**
 * MybatisPlus分页对象转List
 *
 * @author luozhan
 * @since 2026-05-03
 */
public class MybatisPlusPageDataConverter implements ExcelDataConverter<IPage<?>>, ExcelTotalAware {

    @Override
    public List<?> convert(IPage<?> source) {
        return source.getRecords();
    }

    @Override
    public long total(Object result) {
        return result instanceof IPage ? ((IPage<?>) result).getTotal() : -1;
    }
}
