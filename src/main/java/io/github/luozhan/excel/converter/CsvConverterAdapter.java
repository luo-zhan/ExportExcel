package io.github.luozhan.excel.converter;

import org.apache.fesod.sheet.converters.Converter;
import org.apache.fesod.sheet.converters.ReadConverterContext;
import org.apache.fesod.sheet.converters.WriteConverterContext;
import org.apache.fesod.sheet.enums.CellDataTypeEnum;
import org.apache.fesod.sheet.metadata.data.WriteCellData;

/**
 * CSV 转换器注册 key 适配器
 * <p>
 * Fesod 写 CSV 时会强制把目标单元格类型设为 STRING，并按 (JavaType, STRING) 查找转换器
 * （见 AbstractExcelWriteExecutor#doConvert 的 "csv is converted to string by default" 分支）；
 * 而自定义转换器通常以 supportExcelTypeKey()=null 注册（key 为 (JavaType, null)，供 xlsx 命中），
 * CSV 下会被 Fesod 内置的 String 转换器取代而失效（如 Boolean 输出 true/false 而非「是/否」）。
 * <p>
 * 本适配器将注册 key 强制改为 STRING，转换逻辑全部委托原转换器，使自定义转换器在 CSV 下同样生效。
 *
 * @author luozhan
 * @since 2026-07-27
 */
public class CsvConverterAdapter<T> implements Converter<T> {

    private final Converter<T> delegate;

    public CsvConverterAdapter(Converter<T> delegate) {
        this.delegate = delegate;
    }

    @Override
    public Class<?> supportJavaTypeKey() {
        return delegate.supportJavaTypeKey();
    }

    @Override
    public CellDataTypeEnum supportExcelTypeKey() {
        // CSV 写入时 Fesod 固定以 STRING 作为查找 key
        return CellDataTypeEnum.STRING;
    }

    @Override
    public WriteCellData<?> convertToExcelData(WriteConverterContext<T> context) throws Exception {
        WriteCellData<?> cellData = delegate.convertToExcelData(context);
        if (cellData == null || cellData.getType() == null) {
            // 兜底：委托转换器返回 null 或无类型时写空单元格，避免 Fesod 抛出
            // "Convert data: return is null or return type is null" 导致整个导出失败
            return new WriteCellData<>(CellDataTypeEnum.EMPTY);
        }
        return cellData;
    }

    @Override
    public T convertToJavaData(ReadConverterContext<?> context) throws Exception {
        return delegate.convertToJavaData(context);
    }
}
