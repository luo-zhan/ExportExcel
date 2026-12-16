package io.github.luozhan.excel.demo;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 模拟数据生成器：不连接数据库，固定生成指定条数的员工数据。
 *
 * @author luozhan
 * @since 2026-12-04
 */
final class DemoData {

    private static final String[] DEPARTMENTS = {"技术研发部", "市场部", "财务部", "人力资源部", "运营部"};

    private static final String[] CITIES = {"北京", "上海", "广州", "深圳", "杭州"};

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private DemoData() {
    }

    static List<DemoRow> generate(int total) {
        List<DemoRow> rows = new ArrayList<>(total);
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 9, 0);
        for (int i = 1; i <= total; i++) {
            DemoRow row = new DemoRow();
            row.setNo(i);
            row.setName("员工-" + String.format("%04d", i));
            row.setDepartment(DEPARTMENTS[i % DEPARTMENTS.length]);
            row.setCity(CITIES[i % CITIES.length]);
            row.setAmount(BigDecimal.valueOf(1000L + i * 3L, 2));
            row.setActive(i % 7 != 0);
            row.setHireDate(base.plusMinutes(i).format(TIME_FORMATTER));
            rows.add(row);
        }
        return rows;
    }
}
