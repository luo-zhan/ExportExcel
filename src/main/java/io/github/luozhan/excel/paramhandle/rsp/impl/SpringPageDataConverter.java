package io.github.luozhan.excel.paramhandle.rsp.impl;

import io.github.luozhan.excel.paramhandle.rsp.ExcelDataConverter;
import io.github.luozhan.excel.paramhandle.rsp.ExcelTotalAware;
import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Spring page对象转List
 *
 * @author luozhan
 * @since 2026-05-03
 */
public class SpringPageDataConverter implements ExcelDataConverter<Page<?>>, ExcelTotalAware {

    @Override
    public List<?> convert(Page<?> source) {
        return source.getContent();
    }

    @Override
    public long total(Object result) {
        return result instanceof Page ? ((Page<?>) result).getTotalElements() : -1;
    }
}
