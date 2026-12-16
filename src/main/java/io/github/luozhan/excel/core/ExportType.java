package io.github.luozhan.excel.core;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.apache.fesod.sheet.support.ExcelTypeEnum;

/**
 * 历史导出格式枚举，仅保留用于兼容旧版本配置，实际导出统一为 XLSX。
 *
 * @author luozhan
 * @since 2026-07-27
 */
@Getter
@AllArgsConstructor
public enum ExportType {

    /**
     * Excel格式（.xlsx），全部数据写完后一次性输出
     */
    EXCEL(ExcelTypeEnum.XLSX, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx"),

    /**
     * 历史 CSV 配置值，不再用于选择实际导出格式
     */
    CSV(ExcelTypeEnum.CSV, "text/csv", ".csv");

    /**
     * Fesod对应的文件类型
     */
    private final ExcelTypeEnum excelType;

    /**
     * 响应Content-Type
     */
    private final String contentType;

    /**
     * 下载文件名后缀
     */
    private final String suffix;
}
