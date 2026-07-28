package io.github.luozhan.excel.cursor.integration;

import io.github.luozhan.excel.cursor.CursorField;
import lombok.Data;
import org.apache.fesod.sheet.annotation.ExcelProperty;

/**
 * 误配场景测试VO：标注了 {@link CursorField} 但 Mapper 实际返回 {@link CursorDemoVO}，
 * 且未通过 {@code @CursorEntity} 声明实体类型，用于验证游标未生效时的快速失败防护。
 */
@Data
public class MismatchDemoVO {

    @ExcelProperty("ID")
    @CursorField(value = "id", order = 0)
    private Long id;

    @ExcelProperty("姓名")
    private String name;
}
