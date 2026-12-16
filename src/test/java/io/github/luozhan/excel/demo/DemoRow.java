package io.github.luozhan.excel.demo;

import lombok.Data;
import org.apache.fesod.sheet.annotation.ExcelProperty;

import java.math.BigDecimal;

/**
 * Demo 导出数据行（模拟数据）。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@Data
public class DemoRow {

    @ExcelProperty("序号")
    private Integer no;

    @ExcelProperty("员工姓名")
    private String name;

    @ExcelProperty("部门")
    private String department;

    @ExcelProperty("城市")
    private String city;

    @ExcelProperty("金额")
    private BigDecimal amount;

    @ExcelProperty("在职")
    private Boolean active;

    @ExcelProperty("入职时间")
    private String hireDate;
}
