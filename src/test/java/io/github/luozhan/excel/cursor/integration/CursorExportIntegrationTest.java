package io.github.luozhan.excel.cursor.integration;

import io.github.luozhan.excel.core.ExportExcel;
import io.github.luozhan.excel.core.ExportType;
import io.github.luozhan.excel.cursor.CursorField;
import lombok.Data;
import org.apache.fesod.sheet.annotation.ExcelProperty;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.poi.ss.usermodel.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 游标分页导出集成测试。
 * <p>
 * 使用 H2 内存数据库初始化 100 条 demo 数据，验证游标分页拦截器在真实 MyBatis
 * 环境下能正确改写 SQL 并完成分批导出。
 */
@SpringBootTest(classes = CursorExportIntegrationTest.TestConfig.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:cursor_test;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.schema-locations=classpath:cursor-test-schema.sql",
        "spring.sql.init.data-locations=classpath:cursor-test-data.sql",
        "spring.sql.init.mode=always",
        "mybatis-plus.configuration.map-underscore-to-camel-case=true",
        "logging.level.io.github.luozhan.excel=DEBUG"
})
public class CursorExportIntegrationTest {

    /**
     * {@code demo} 表中初始化的记录总数，需与 {@code cursor-test-data.sql} 保持一致
     */
    private static final int TOTAL_ROWS = 100;

    /**
     * 接口上配置的游标分批拉取大小，需与 {@link TestConfig#cursorDemo()} 的 {@code batchSize} 保持一致
     */
    private static final int BATCH_SIZE = 10;

    /**
     * 预期总查询次数：前瞻一条数据后，最后一批无需再查询空页。
     */
    private static final int EXPECTED_QUERY_COUNT = TOTAL_ROWS / BATCH_SIZE;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SqlSessionFactory sqlSessionFactory;

    @Test
    @DisplayName("验证 SqlSessionFactory 和 CursorPaginationInterceptor 已注册")
    void shouldHaveSqlSessionFactoryAndInterceptor() {
        assertNotNull(sqlSessionFactory, "SqlSessionFactory 应已注册");
        boolean hasInterceptor = sqlSessionFactory.getConfiguration().getInterceptors().stream()
                .anyMatch(i -> i.getClass().getSimpleName().equals("CursorPaginationInterceptor"));
        assertTrue(hasInterceptor, "CursorPaginationInterceptor 应已注册为 MyBatis 插件");
    }

    @Test
    @DisplayName("普通请求返回 JSON 数据")
    void shouldReturnJsonForNormalRequest() throws Exception {
        mockMvc.perform(get("/cursor-demo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(TOTAL_ROWS));
    }

    @Test
    @DisplayName("游标分页导出：全量 100 条数据都应写入 Excel并以 id 升序")
    void shouldExportAll100RowsViaCursorPagination() throws Exception {
        mockMvc.perform(get("/cursor-demo/export"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        containsString("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")))
                .andExpect(header().string("Content-Disposition",
                        containsString(".xlsx")))
                .andExpect(result -> {
                    byte[] content = result.getResponse().getContentAsByteArray();
                    assertTrue(content.length > 0, "Excel 文件不应为空");

                    try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                        Sheet sheet = workbook.getSheetAt(0);
                        // 第 1 行是表头，后续 100 行是数据
                        int dataRows = sheet.getPhysicalNumberOfRows() - 1;
                        assertEquals(TOTAL_ROWS, dataRows,
                                "应导出全部 " + TOTAL_ROWS + " 条数据，实际导出：" + dataRows);

                        // 验证数据按 id 升序排列（游标分页特征）
                        Row firstDataRow = sheet.getRow(1);
                        Row lastDataRow = sheet.getRow(TOTAL_ROWS);
                        // ID 列（第 1 列）
                        double firstId = firstDataRow.getCell(0).getNumericCellValue();
                        double lastId = lastDataRow.getCell(0).getNumericCellValue();
                        assertEquals(1.0, firstId, "首行数据 id 应为 1");
                        assertEquals(TOTAL_ROWS, lastId, "末行数据 id 应为 " + TOTAL_ROWS);
                    }
                });
    }

    @Test
    @DisplayName("游标分页导出：前瞻一行避免额外查询空页")
    void shouldQueryInBatches() throws Exception {
        TestConfig.cursorQueryCount.set(0);
        mockMvc.perform(get("/cursor-demo/export")).andExpect(status().isOk());
        assertEquals(EXPECTED_QUERY_COUNT, TestConfig.cursorQueryCount.get());
    }

    @Test
    @DisplayName("游标分页导出：支持自定义文件名")
    void shouldExportWithCustomFileName() throws Exception {
        mockMvc.perform(get("/cursor-demo/export").param("fileName", "测试游标导出"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        containsString("attachment;filename=")));
    }

    @Test
    @DisplayName("游标分页：历史 type 配置下仍导出完整 XLSX 文件")
    void shouldExportXlsxViaCursorWithLegacyType() throws Exception {
        TestConfig.legacyTypeQueryCount.set(0);
        mockMvc.perform(get("/cursor-demo-legacy-type/export"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("spreadsheetml")))
                .andExpect(header().string("Content-Disposition", containsString(".xlsx")))
                .andExpect(result -> {
                    byte[] content = result.getResponse().getContentAsByteArray();
                    try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                        Sheet sheet = workbook.getSheetAt(0);
                        assertEquals(TOTAL_ROWS + 1, sheet.getPhysicalNumberOfRows());
                        assertEquals(1.0, sheet.getRow(1).getCell(0).getNumericCellValue());
                        assertEquals(TOTAL_ROWS, sheet.getRow(TOTAL_ROWS).getCell(0).getNumericCellValue());
                    }
                });
        assertEquals(EXPECTED_QUERY_COUNT, TestConfig.legacyTypeQueryCount.get());
    }

    @Test
    @DisplayName("防护：VO与Mapper返回类型不一致且未配置@CursorEntity时应快速失败而非无限循环")
    void shouldFailFastWhenCursorEntityMisconfigured() throws Exception {
        TestConfig.mismatchQueryCount.set(0);
        mockMvc.perform(get("/mismatch-demo/export"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    // 核心断言：首批查询后立即终止，不会拿无 LIMIT 的全量 SQL 反复查询
                    assertEquals(1, TestConfig.mismatchQueryCount.get(),
                            "游标未生效应在首批后立即终止，实际查询次数：" + TestConfig.mismatchQueryCount.get());
                    // Excel 中应写入可诊断的错误提示
                    byte[] content = result.getResponse().getContentAsByteArray();
                    try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                        Sheet sheet = workbook.getSheetAt(0);
                        boolean hasTip = false;
                        for (Row row : sheet) {
                            for (Cell cell : row) {
                                if (cell.getCellType() == CellType.STRING
                                        && cell.getStringCellValue().contains("游标分页未生效")) {
                                    hasTip = true;
                                }
                            }
                        }
                        assertTrue(hasTip, "Excel 中应包含游标未生效的错误提示");
                    }
                });
    }

    @ParameterizedTest
    @CsvSource({"/nullable-cursor-desc/export, 7", "/nullable-cursor-desc-two/export, 4"})
    @DisplayName("双 DESC 导出应逐组保留 null 且完整、有序、有限结束")
    void shouldExportNullableCursorDescending(String endpoint, int queryCount) throws Exception {
        assertNullableCursorExport(endpoint, queryCount,
                Arrays.asList("3:30", "3:20", "3:", "2:10", "2:0", "2:", "1:"));
    }

    @ParameterizedTest
    @CsvSource({"/nullable-cursor-asc/export, 7", "/nullable-cursor-asc-two/export, 4"})
    @DisplayName("双 ASC 导出应在 null 后继续同组记录且无漏数重复")
    void shouldExportNullableCursorAscending(String endpoint, int queryCount) throws Exception {
        assertNullableCursorExport(endpoint, queryCount,
                Arrays.asList("1:", "2:", "2:0", "2:10", "3:", "3:20", "3:30"));
    }

    @Test
    void shouldBindDateCursorAndRemoveNestedSortAndLimitParameters() throws Exception {
        mockMvc.perform(get("/dated-cursor/export")).andExpect(status().isOk()).andExpect(result -> {
            try (Workbook workbook = WorkbookFactory.create(
                    new ByteArrayInputStream(result.getResponse().getContentAsByteArray()))) {
                Sheet sheet = workbook.getSheetAt(0);
                List<Integer> ids = new ArrayList<>();
                for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                    ids.add((int) sheet.getRow(i).getCell(1).getNumericCellValue());
                }
                assertEquals(Arrays.asList(4, 3, 2, 1), ids);
            }
        });
    }

    @Test
    void shouldRejectDuplicateCursorAtBatchBoundaryBeforeWriting() {
        Exception error = assertThrows(Exception.class, () -> mockMvc.perform(get("/duplicate-cursor/export")));
        assertTrue(NestedExceptionUtils.getMostSpecificCause(error).getMessage().contains("完整游标必须唯一"));
    }

    @Test
    void shouldRejectUnsupportedUnionBeforeExecutingOriginalSql() {
        Exception error = assertThrows(Exception.class, () -> mockMvc.perform(get("/unsupported-cursor/export")));
        assertTrue(NestedExceptionUtils.getMostSpecificCause(error).getMessage().contains("不支持 UNION"));
    }

    private void assertNullableCursorExport(String endpoint, int queryCount, List<String> expected) throws Exception {
        TestConfig.nullableCursorQueryCount.set(0);
        mockMvc.perform(get(endpoint))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("spreadsheetml")))
                .andExpect(result -> {
                    try (Workbook workbook = WorkbookFactory.create(
                            new ByteArrayInputStream(result.getResponse().getContentAsByteArray()))) {
                        Sheet sheet = workbook.getSheetAt(0);
                        DataFormatter formatter = new DataFormatter();
                        List<String> actual = new ArrayList<>();
                        for (int i = 1; i <= sheet.getLastRowNum(); i++) {
                            Row row = sheet.getRow(i);
                            actual.add(formatter.formatCellValue(row.getCell(0)) + ":"
                                    + formatter.formatCellValue(row.getCell(1)));
                        }
                        assertEquals(expected, actual);
                    }
                });
        assertEquals(queryCount, TestConfig.nullableCursorQueryCount.get());
    }

    @Data
    public static class DatedCursorVO {
        @ExcelProperty(value = "创建时间", index = 0)
        @CursorField(value = "created_at", order = 0)
        private Date createdAt;

        @ExcelProperty(value = "ID", index = 1)
        @CursorField(value = "id", order = 1)
        private Long id;
    }

    @Data
    public static class NullableCursorVO {
        @ExcelProperty("主游标")
        @CursorField(value = "main_id", order = 0)
        private Long mainId;

        @ExcelProperty("副游标")
        @CursorField(value = "secondary_id", order = 1)
        private Long secondaryId;
    }

    /**
     * 测试专用上下文：提供 /cursor-demo 接口并记录调用次数。
     */
    @Configuration
    @EnableAutoConfiguration
    @RestController
    @MapperScan("io.github.luozhan.excel.cursor.integration")
    static class TestConfig {

        /**
         * 记录 {@code /cursor-demo} 被拦截器驱动执行查询的次数
         */
        static final ThreadLocal<Integer> cursorQueryCount = ThreadLocal.withInitial(() -> 0);

        /**
         * 记录 {@code /mismatch-demo} 的查询次数，验证游标未生效时不会无限循环
         */
        static final ThreadLocal<Integer> mismatchQueryCount = ThreadLocal.withInitial(() -> 0);

        static final ThreadLocal<Integer> legacyTypeQueryCount = ThreadLocal.withInitial(() -> 0);

        static final ThreadLocal<Integer> nullableCursorQueryCount = ThreadLocal.withInitial(() -> 0);

        @Autowired
        private CursorDemoMapper cursorDemoMapper;

        @GetMapping("/cursor-demo")
        @ExportExcel(fileName = "游标分页测试", batchSize = 10, limit = 200)
        public List<CursorDemoVO> cursorDemo() {
            cursorQueryCount.set(cursorQueryCount.get() + 1);
            return cursorDemoMapper.selectAll();
        }

        @GetMapping("/cursor-demo-legacy-type")
        @ExportExcel(fileName = "游标兼容导出", batchSize = 10, limit = 200, type = ExportType.CSV)
        public List<CursorDemoVO> cursorDemoLegacyType() {
            legacyTypeQueryCount.set(legacyTypeQueryCount.get() + 1);
            return cursorDemoMapper.selectAll();
        }

        @GetMapping("/dated-cursor")
        @ExportExcel(batchSize = 1)
        public List<DatedCursorVO> datedCursor() {
            return cursorDemoMapper.selectDatedCursor(1, 5, 1, 1);
        }

        @GetMapping("/duplicate-cursor")
        @ExportExcel(batchSize = 1)
        public List<NullableCursorVO> duplicateCursor() {
            return cursorDemoMapper.selectDuplicateCursor();
        }

        @GetMapping("/unsupported-cursor")
        @ExportExcel(batchSize = 1)
        public List<CursorDemoVO> unsupportedCursor() {
            return cursorDemoMapper.selectUnsupportedUnion();
        }

        @GetMapping("/nullable-cursor-desc")
        @ExportExcel(batchSize = 1, limit = 20)
        public List<NullableCursorVO> nullableCursorDescending() {
            nullableCursorQueryCount.set(nullableCursorQueryCount.get() + 1);
            return cursorDemoMapper.selectNullableCursorDescending();
        }

        @GetMapping("/nullable-cursor-desc-two")
        @ExportExcel(batchSize = 2, limit = 20)
        public List<NullableCursorVO> nullableCursorDescendingTwo() {
            return nullableCursorDescending();
        }

        @GetMapping("/nullable-cursor-asc")
        @ExportExcel(batchSize = 1, limit = 20)
        public List<NullableCursorVO> nullableCursorAscending() {
            nullableCursorQueryCount.set(nullableCursorQueryCount.get() + 1);
            return cursorDemoMapper.selectNullableCursorAscending();
        }

        @GetMapping("/nullable-cursor-asc-two")
        @ExportExcel(batchSize = 2, limit = 20)
        public List<NullableCursorVO> nullableCursorAscendingTwo() {
            return nullableCursorAscending();
        }

        /**
         * 模拟误配场景：声明返回 {@link MismatchDemoVO}（未配置 @CursorEntity），
         * 但 Mapper 实际返回 {@link CursorDemoVO}，拦截器因类型不匹配不会改写 SQL。
         */
        @SuppressWarnings({"unchecked", "rawtypes"})
        @GetMapping("/mismatch-demo")
        @ExportExcel(fileName = "误配游标导出", batchSize = 10)
        public List<MismatchDemoVO> mismatchDemo() {
            mismatchQueryCount.set(mismatchQueryCount.get() + 1);
            return (List) cursorDemoMapper.selectAll();
        }
    }
}
