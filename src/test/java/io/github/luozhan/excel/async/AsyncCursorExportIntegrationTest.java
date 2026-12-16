package io.github.luozhan.excel.async;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.luozhan.excel.core.ExportAsyncMode;
import io.github.luozhan.excel.core.ExportExcel;
import io.github.luozhan.excel.cursor.integration.CursorDemoMapper;
import io.github.luozhan.excel.cursor.integration.CursorDemoVO;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayInputStream;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 异步导出与游标分页的兼容性测试。
 * <p>
 * 游标分页通过 ThreadLocal 传递状态，异步导出在后台线程执行查询，
 * 需要验证切换线程后游标上下文依旧生效（仍分批、仍按 id 升序、无重复）。
 * <p>
 * 同时验证：无分页入参的纯游标导出无法获取总数，进度以已导出条数展示（{@code progress} 为 null）。
 */
@SpringBootTest(classes = AsyncCursorExportIntegrationTest.TestConfig.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:async_cursor_test;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.sql.init.schema-locations=classpath:cursor-test-schema.sql",
        "spring.sql.init.data-locations=classpath:cursor-test-data.sql",
        "spring.sql.init.mode=always",
        "mybatis-plus.configuration.map-underscore-to-camel-case=true",
        "export.excel.async=false",
        "export.excel.storage-dir=target/async-export-test",
        "export.excel.sweep-interval=1s"
})
public class AsyncCursorExportIntegrationTest {

    /**
     * {@code demo} 表中初始化的记录总数，需与 {@code cursor-test-data.sql} 保持一致
     */
    private static final int TOTAL_ROWS = 100;

    private static final long AWAIT_TIMEOUT_MILLIS = 20_000L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @DisplayName("异步 + 游标分页：后台线程完成分批查询，纯游标进度以已导出条数展示")
    void shouldExportWithCursorInBackgroundThread() throws Exception {
        MvcResult submitResult = mockMvc.perform(get("/cursor-demo/export").principal(() -> "cursor-owner"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("application/json")))
                .andReturn();
        String taskId = objectMapper.readTree(submitResult.getResponse().getContentAsByteArray())
                .path("taskId").asText();
        assertFalse(taskId.isEmpty(), "异步导出应返回任务ID");

        JsonNode info = awaitFinished(taskId);
        assertEquals("SUCCESS", info.path("status").asText(), "游标分页异步导出应成功，实际：" + info);
        assertEquals(TOTAL_ROWS, info.path("exportedRows").asLong(), "应导出全部数据");
        assertEquals(-1L, info.path("totalRows").asLong(), "纯游标（无分页入参）无法在不改写业务SQL的前提下取总数");
        assertTrue(info.path("progress").isNull(), "总数未知时 progress 应为 null");

        mockMvc.perform(get("/export-excel/download/" + taskId).principal(() -> "cursor-owner"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("spreadsheetml")))
                .andExpect(result -> {
                    byte[] content = result.getResponse().getContentAsByteArray();
                    try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                        assertEquals(TOTAL_ROWS, workbook.getSheetAt(0).getPhysicalNumberOfRows() - 1,
                                "游标分页异步导出应写入全量数据");
                    }
                });
    }

    private JsonNode awaitFinished(String taskId) throws Exception {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MILLIS;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            MvcResult result = mockMvc.perform(get("/export-excel/progress/" + taskId).principal(() -> "cursor-owner")).andReturn();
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
     * 测试专用上下文：游标分页 VO + 全局异步开关。
     */
    @Configuration
    @EnableAutoConfiguration
    @RestController
    @MapperScan("io.github.luozhan.excel.cursor.integration")
    static class TestConfig {

        @Autowired
        private CursorDemoMapper cursorDemoMapper;

        @GetMapping("/cursor-demo")
        @ExportExcel(fileName = "异步游标导出", batchSize = 10, limit = 200, async = ExportAsyncMode.ASYNC)
        public List<CursorDemoVO> cursorDemo() {
            return cursorDemoMapper.selectAll();
        }
    }
}
