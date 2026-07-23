package io.github.luozhan.excel.writehandle;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.fesod.sheet.enums.CellDataTypeEnum;
import org.apache.fesod.sheet.metadata.data.WriteCellData;
import org.apache.fesod.sheet.write.handler.CellWriteHandler;
import org.apache.fesod.sheet.write.handler.context.CellWriteHandlerContext;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Sheet;

import java.util.List;

/**
 * 自适应表格宽度样式实现
 * 根据表头、单元格内容自适应调整宽度
 *
 * @author luozhan
 * @since 2026-05-04
 */
public class AdaptiveWidthCellWriteHandler implements CellWriteHandler {
    /**
     * 采样阈值，避免分析大量记录影响性能
     */
    private static final int SAMPLE_THRESHOLD = 20;
    /**
     * 单元格内容的固定边距
     */
    private static final int PADDING = 5;
    /**
     * 列宽下限（字符数）
     */
    private static final int MIN_WIDTH = 10;
    /**
     * 列宽上限（字符数）
     */
    private static final int MAX_WIDTH = 50;
    /**
     * POI 列宽单位：1 个字符宽 = 256
     */
    private static final int WIDTH_UNIT = 256;

    @Override
    public void afterCellDispose(CellWriteHandlerContext context) {
        boolean isHead = Boolean.TRUE.equals(context.getHead());
        boolean needSetWidth = isHead || !CollectionUtils.isEmpty(context.getCellDataList());
        if (!needSetWidth) {
            return;
        }
        // 仅采样前 SAMPLE_THRESHOLD 行数据，避免大数据量下逐行分析影响性能。
        Integer rowIndex = context.getRowIndex();
        if (!isHead && rowIndex != null && rowIndex > SAMPLE_THRESHOLD) {
            return;
        }

        int columnWidth = calculateColumnWidth(context.getCellDataList(), context.getCell(), isHead);
        // 无法计算宽度时跳过
        if (columnWidth < 0) {
            return;
        }
        // 宽度固定在 MIN_WIDTH~MAX_WIDTH 之间
        columnWidth = Math.min(Math.max(columnWidth, MIN_WIDTH), MAX_WIDTH);

        // 列宽最大值直接读写 POI Sheet，状态随本次导出的 Sheet 实例存在
        int currentIndex = context.getCell().getColumnIndex();
        Sheet sheet = context.getWriteSheetHolder().getSheet();
        int targetWidth = columnWidth * WIDTH_UNIT;
        if (targetWidth > sheet.getColumnWidth(currentIndex)) {
            sheet.setColumnWidth(currentIndex, targetWidth);
        }
    }

    private int calculateColumnWidth(List<WriteCellData<?>> cellDataList, Cell cell, boolean isHead) {
        if (isHead) {
            // 表头字号较大，需要乘一个系数
            return stringWidth(cell.getStringCellValue()) * 5 / 4;
        }
        WriteCellData<?> cellData = cellDataList.get(0);
        CellDataTypeEnum type = cellData.getType();
        if (type == null) {
            return -1;
        }
        switch (type) {
            case STRING:
                return stringWidth(cellData.getStringValue());
            case BOOLEAN:
                return cellData.getBooleanValue() == null ? -1 : stringWidth(cellData.getBooleanValue().toString());
            case NUMBER:
                return cellData.getNumberValue() == null ? -1 : stringWidth(cellData.getNumberValue().toString());
            case DATE:
                return cellData.getDateValue() == null ? -1 : stringWidth(cellData.getDateValue().toString());
            default:
                return -1;
        }
    }

    private int stringWidth(String str) {
        if (str == null) {
            return PADDING;
        }
        int width = 0;
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            // 中文宽度*2
            width += isChineseOrFullWidth(c) ? 2 : 1;
        }
        return width + PADDING;
    }

    /**
     * 判断是否为中文、全角符号
     */
    private boolean isChineseOrFullWidth(char c) {
        return (c >= 0x4E00 && c <= 0x9FA5)
                || (c >= 0x3000 && c <= 0x303F)
                || (c >= 0xFF00 && c <= 0xFFEF);
    }

}
