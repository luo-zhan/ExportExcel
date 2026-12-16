package io.github.luozhan.excel.async;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import io.github.luozhan.excel.core.ExportAsyncMode;
import io.github.luozhan.excel.core.ExportExcel;
import io.github.luozhan.excel.core.ExportType;
import io.github.luozhan.excel.integration.DemoMapper;
import io.github.luozhan.excel.integration.SimpleDemoVO;
import io.github.luozhan.excel.sample.model.TestPage;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 异步导出集成测试。
 * <p>
 * 全局开启 {@code export.excel.async=true}，验证：
 * 导出接口返回任务ID、进度自动刷新（已导出/总数）、文件下载，以及失败与同步覆盖场景。
 */
@SpringBootTest(classes = AsyncExportIntegrationTest.TestConfig.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:async_export_test;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.schema-locations=classpath:export-excel-test-schema.sql",
        "spring.sql.init.data-locations=classpath:export-excel-test-data.sql",
        "spring.sql.init.mode=always",
        "mybatis-plus.configuration.map-underscore-to-camel-case=true",
        "export.excel.async=true",
        "export.excel.storage-dir=target/async-export-test",
        "export.excel.sweep-interval=1s"
})
class AsyncExportIntegrationTest {

    /**
     * {@code demo_user} 表中的记录数，需与 {@code export-excel-test-data.sql} 保持一致
     */
    private static final int TOTAL_ROWS = 3;

    private static final long AWAIT_TIMEOUT_MILLIS = 20_000L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("异步导出：立即返回任务ID，后台完成后可下载完整文件")
    void shouldReturnTaskIdAndDownloadFile() throws Exception {
        String taskId = submitExport("/list/export");

        JsonNode info = awaitFinished(taskId);
        assertEquals("SUCCESS", info.path("status").asText(), "任务应导出成功，实际：" + info);
        assertEquals(TOTAL_ROWS, info.path("totalRows").asLong(), "全量列表导出应回填总数");
        assertEquals(TOTAL_ROWS, info.path("exportedRows").asLong());
        assertEquals(1.0D, info.path("progress").asDouble(), 0.0001D);
        assertEquals("/export-excel/download/" + taskId, info.path("downloadUrl").asText());
        assertEquals("/export-excel/progress/" + taskId, info.path("progressUrl").asText());

        mockMvc.perform(get("/export-excel/download/" + taskId).principal(() -> "exporter"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("spreadsheetml")))
                .andExpect(header().string("Content-Disposition", containsString(".xlsx")))
                .andExpect(result -> {
                    byte[] content = result.getResponse().getContentAsByteArray();
                    try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                        Sheet sheet = workbook.getSheetAt(0);
                        assertEquals(TOTAL_ROWS, sheet.getPhysicalNumberOfRows() - 1,
                                "下载文件应包含全量数据（表头之外 " + TOTAL_ROWS + " 行）");
                    }
                });
    }

    @Test
    @DisplayName("异步导出：分页接口的进度 = 已导出条数 / 导出总条数")
    void shouldReportProgressForPagedExport() throws Exception {
        String taskId = submitExport("/page/export");
        JsonNode info = awaitFinished(taskId);

        assertEquals("SUCCESS", info.path("status").asText(), "任务应导出成功，实际：" + info);
        assertEquals(TOTAL_ROWS, info.path("totalRows").asLong(), "分页导出应通过 count 查询回填总数");
        assertEquals(TOTAL_ROWS, info.path("exportedRows").asLong());
        assertEquals(1.0D, info.path("progress").asDouble(), 0.0001D);
    }

    @Test
    @DisplayName("异步导出：无数据时任务状态为 FAILED，下载接口返回 409")
    void shouldMarkFailedWhenNoData() throws Exception {
        String taskId = submitExport("/empty-list/export");
        JsonNode info = awaitFinished(taskId);

        assertEquals("FAILED", info.path("status").asText(), "无数据应导出失败，实际：" + info);
        assertTrue(info.path("errorMessage").asText().contains("未查询到任何数据"),
                "失败原因应包含「未查询到任何数据」，实际：" + info.path("errorMessage").asText());

        mockMvc.perform(get("/export-excel/download/" + taskId).principal(() -> "exporter"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("注解 async=SYNC 时应覆盖全局异步配置，直接返回文件流")
    void shouldFallbackToSyncWhenAnnotationOverrides() throws Exception {
        mockMvc.perform(get("/list-sync/export"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("spreadsheetml")))
                .andExpect(result -> {
                    byte[] content = result.getResponse().getContentAsByteArray();
                    assertTrue(content.length > 0, "同步导出应直接返回文件内容");
                    try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                        assertEquals(TOTAL_ROWS, workbook.getSheetAt(0).getPhysicalNumberOfRows() - 1);
                    }
                });
    }

    @Test
    @DisplayName("查询不存在的导出任务应返回 404")
    void shouldReturn404ForUnknownTask() throws Exception {
        mockMvc.perform(get("/export-excel/progress/not-exists-task"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("异步导出：历史 type 配置下任务信息和下载文件均为 XLSX")
    void shouldExportXlsxAsyncWithLegacyType() throws Exception {
        String taskId = submitExport("/list-legacy-type/export");
        JsonNode info = awaitFinished(taskId);

        assertEquals("SUCCESS", info.path("status").asText(), "任务应导出成功，实际：" + info);
        assertTrue(info.path("fileName").asText().endsWith(".xlsx"));
        assertEquals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                info.path("contentType").asText());
        assertEquals(TOTAL_ROWS, info.path("totalRows").asLong());
        assertEquals(TOTAL_ROWS, info.path("exportedRows").asLong());

        mockMvc.perform(get("/export-excel/download/" + taskId).principal(() -> "exporter"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("spreadsheetml")))
                .andExpect(header().string("Content-Disposition", containsString(".xlsx")))
                .andExpect(result -> {
                    byte[] content = result.getResponse().getContentAsByteArray();
                    try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                        assertEquals(TOTAL_ROWS + 1, workbook.getSheetAt(0).getPhysicalNumberOfRows());
                    }
                });
    }

    @Test
    @DisplayName("异步导出：接口类型分页入参（Spring Data 投影代理）也能完成并计算进度")
    void shouldSupportInterfaceTypedPageParam() throws Exception {
        String taskId = submitExport("/page-interface/export");
        JsonNode info = awaitFinished(taskId);

        assertEquals("SUCCESS", info.path("status").asText(), "接口类型入参不应导致任务失败，实际：" + info);
        assertEquals(TOTAL_ROWS, info.path("exportedRows").asLong());
        assertEquals(TOTAL_ROWS, info.path("totalRows").asLong(), "总数应回退到返回结果（Spring Page）获取");
    }

    @Test
    void shouldHideProgressAndFileFromOtherOwners() throws Exception {
        String taskId = submitExport("/list/export");
        assertEquals("SUCCESS", awaitFinished(taskId).path("status").asText());
        mockMvc.perform(get("/export-excel/progress/" + taskId).principal(() -> "someone-else"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/export-excel/download/" + taskId).principal(() -> "someone-else"))
                .andExpect(status().isNotFound());
        MvcResult anonymous = mockMvc.perform(get("/export-excel/progress/" + taskId))
                .andExpect(status().isNotFound()).andReturn();
        assertNull(anonymous.getRequest().getSession(false));
    }

    @Test
    void shouldBindAnonymousTaskToSubmittingSession() throws Exception {
        MvcResult submitted = mockMvc.perform(get("/list/export")).andExpect(status().isOk()).andReturn();
        String taskId = objectMapper.readTree(submitted.getResponse().getContentAsByteArray()).path("taskId").asText();
        MockHttpSession owner = (MockHttpSession) submitted.getRequest().getSession(false);
        assertNotNull(owner);
        mockMvc.perform(get("/export-excel/progress/" + taskId).session(new MockHttpSession()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/export-excel/progress/" + taskId).session(owner))
                .andExpect(status().isOk()).andExpect(jsonPath("$.taskId").value(taskId));
    }

    @Test
    void shouldReplayWithDetachedServletArgumentsAndBoundDto() throws Exception {
        MvcResult submitted = mockMvc.perform(get("/snapshot/export").principal(() -> "exporter")
                        .header("X-Trace", "trace").param("name", "filter"))
                .andExpect(status().isOk()).andReturn();
        // MVC skips response body advice for this signature because it declares HttpServletResponse.
        ExportTaskInfo task = AsyncExportAckContext.get(submitted.getRequest());
        assertNotNull(task);
        String taskId = task.getTaskId();
        JsonNode info = awaitFinished(taskId);
        assertEquals("SUCCESS", info.path("status").asText(), info.toString());
        assertNull(submitted.getResponse().getHeader("X-Worker"));
        mockMvc.perform(get("/export-excel/download/" + taskId).principal(() -> "exporter"))
                .andExpect(status().isOk()).andExpect(result -> {
                    try (Workbook workbook = WorkbookFactory.create(
                            new ByteArrayInputStream(result.getResponse().getContentAsByteArray()))) {
                        assertEquals("exporter:trace:filter", workbook.getSheetAt(0).getRow(1).getCell(0).getStringCellValue());
                    }
                });
    }

    /**
     * 触发导出并返回任务ID（校验响应体结构）。
     */
    private String submitExport(String url) throws Exception {
        MvcResult result = mockMvc.perform(get(url).principal(() -> "exporter"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("application/json")))
                .andReturn();
        JsonNode node = objectMapper.readTree(result.getResponse().getContentAsByteArray());
        assertTrue(node.hasNonNull("taskId"), "异步导出应返回任务ID，实际响应：" + node);
        return node.get("taskId").asText();
    }

    /**
     * 轮询进度直到任务进入终态。
     */
    private JsonNode awaitFinished(String taskId) throws Exception {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MILLIS;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            MvcResult result = mockMvc.perform(get("/export-excel/progress/" + taskId).principal(() -> "exporter")).andReturn();
            last = objectMapper.readTree(result.getResponse().getContentAsByteArray());
            String status = last.path("status").asText();
            if ("SUCCESS".equals(status) || "FAILED".equals(status)) {
                return last;
            }
            Thread.sleep(50L);
        }
        fail("导出任务未在 " + AWAIT_TIMEOUT_MILLIS + "ms 内结束，最后状态：" + last);
        return last;
    }

    /**
     * 测试专用上下文：全局异步开关下的三类导出接口。
     * <p>
     * 同时注册一个「把 null 也包成统一响应」的 ResponseBodyAdvice，
     * 验证异步任务ID响应体不会被业务统一响应包装器二次输出。
     */
    @Configuration
    @EnableAutoConfiguration
    @RestController
    @MapperScan("io.github.luozhan.excel.integration")
    static class TestConfig {

        @Autowired
        private DemoMapper demoMapper;

        @Bean
        public NullWrappingAdvice nullWrappingAdvice() {
            return new NullWrappingAdvice();
        }

        @GetMapping("/list")
        @ExportExcel(fileName = "异步全量导出")
        public List<SimpleDemoVO> list() {
            return demoMapper.selectAll();
        }

        @GetMapping("/list-sync")
        @ExportExcel(fileName = "强制同步导出", async = ExportAsyncMode.SYNC)
        public List<SimpleDemoVO> listSync() {
            return demoMapper.selectAll();
        }

        @GetMapping("/empty-list")
        @ExportExcel(fileName = "异步空数据导出")
        public List<SimpleDemoVO> emptyList() {
            return demoMapper.selectEmpty();
        }

        @GetMapping("/list-legacy-type")
        @ExportExcel(fileName = "异步兼容导出", type = ExportType.CSV)
        public List<SimpleDemoVO> listLegacyType() {
            return demoMapper.selectAll();
        }

        @GetMapping("/snapshot")
        @ExportExcel(async = ExportAsyncMode.ASYNC)
        public List<SimpleDemoVO> snapshot(HttpServletRequest request, HttpServletResponse response, SnapshotFilter filter) {
            assertTrue(request instanceof ExportRequestSnapshot);
            assertTrue(response instanceof DetachedHttpServletResponse);
            response.setHeader("X-Worker", "detached");
            SimpleDemoVO row = new SimpleDemoVO();
            row.setName(request.getUserPrincipal().getName() + ":" + request.getHeader("x-trace") + ":" + filter.getName());
            return Collections.singletonList(row);
        }

        @lombok.Data
        public static class SnapshotFilter {
            private String name;
        }

        @GetMapping("/page")
        @ExportExcel(fileName = "异步分页导出", batchSize = 2)
        public Page<SimpleDemoVO> page(TestPage<SimpleDemoVO> pageRequest) {
            long offset = (pageRequest.getCurrent() - 1) * pageRequest.getSize();
            long size = pageRequest.getSize();
            List<SimpleDemoVO> records = demoMapper.selectPage(offset, size);
            return new PageImpl<>(records,
                    PageRequest.of((int) pageRequest.getCurrent() - 1, (int) pageRequest.getSize()),
                    TOTAL_ROWS);
        }

        /**
         * 分页入参声明为接口 IPage：启用 Spring Data Web 时会被当作 Projection 参数代理，
         * 用于验证组件在读取 total 失败时能回退到返回结果获取。
         */
        @GetMapping("/page-interface")
        @ExportExcel(fileName = "异步分页导出-接口入参", batchSize = 2)
        public Page<SimpleDemoVO> pageInterface(IPage<SimpleDemoVO> pageRequest) {
            long current = Math.max(pageRequest.getCurrent(), 1L);
            long size = pageRequest.getSize() > 0 ? pageRequest.getSize() : 2L;
            List<SimpleDemoVO> records = demoMapper.selectPage((current - 1) * size, size);
            return new PageImpl<>(records, PageRequest.of((int) current - 1, (int) size), TOTAL_ROWS);
        }
    }

    /**
     * 模拟业务系统常见的统一响应包装器：即使 body 为 null 也包装成 {code, data}。
     */
    @ControllerAdvice
    static class NullWrappingAdvice implements ResponseBodyAdvice<Object> {

        @Override
        public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
            return true;
        }

        @Override
        public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                      Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                      ServerHttpRequest request, ServerHttpResponse response) {
            return body == null ? Collections.singletonMap("wrapped", null) : body;
        }
    }
}
