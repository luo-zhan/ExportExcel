package io.github.luozhan.excel.core;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.apache.fesod.sheet.support.ExcelTypeEnum;

/**
 * 导出文件格式
 * <p>
 * EXCEL(xlsx)为zip压缩格式，只有在全部数据写完时才向响应流输出字节，导出耗时较长时网关可能因空闲超时报504；
 * CSV为纯文本格式，边查边写真正流式传输（每积累100行即写出到响应流），适合超大数据量导出，且无Excel的104万行上限。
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
     * CSV格式（.csv），边查边写流式输出，附带UTF-8 BOM保证Excel打开中文不乱码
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
