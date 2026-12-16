package io.github.luozhan.excel.async;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.luozhan.excel.core.ExportExcel;
import io.github.luozhan.excel.integration.DemoMapper;
import io.github.luozhan.excel.integration.SimpleDemoVO;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.task.TaskDecorator;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import javax.servlet.http.HttpServletRequest;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 数据权限场景下的异步导出测试。
 * <p>
 * 模拟业务项目常见做法：
 * <ol>
 *     <li>数据权限 AOP（外层，order 比 ExportExcelAspect 更小）在请求线程查权限并写入 ThreadLocal；</li>
 *     <li>接口内部从 ThreadLocal 取权限值拼 SQL（本测试用 {@code WHERE department = ?} 表达）。</li>
 * </ol>
 * 异步导出在后台线程重放接口，请求线程的 ThreadLocal 天然不可见，
 * 需借助 {@code TaskDecorator}（decorate 在提交线程执行）把上下文捕获并还原到任务线程。
 */
@SpringBootTest(classes = AsyncExportDataPermissionIntegrationTest.TestConfig.class)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:async_permission_test;DB_CLOSE_DELAY=-1",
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
class AsyncExportDataPermissionIntegrationTest {

    private static final long AWAIT_TIMEOUT_MILLIS = 20_000L;

    private static final String AUTHORIZED_DEPT = "技术研发部";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void enablePropagation() {
        DataPermissionTaskDecorator.enabled = true;
        DataPermissionAspect.replays.set(0);
    }

    @Test
    @DisplayName("数据权限：ThreadLocal 由 TaskDecorator 透传后，后台导出只包含授权部门数据")
    void shouldPropagateDataPermissionToTaskThread() throws Exception {
        String taskId = submitExport(AUTHORIZED_DEPT);

        JsonNode info = awaitFinished(taskId);
        assertEquals("SUCCESS", info.path("status").asText(), "任务应导出成功，实际：" + info);
        assertEquals(1L, info.path("exportedRows").asLong(),
                "只应导出「" + AUTHORIZED_DEPT + "」的 1 条数据，实际：" + info);
        assertEquals(1L, info.path("totalRows").asLong());
        assertEquals(1, DataPermissionAspect.replays.get());

        mockMvc.perform(get("/export-excel/download/" + taskId).principal(() -> "permission-owner"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    byte[] content = result.getResponse().getContentAsByteArray();
                    try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
                        assertEquals(1, workbook.getSheetAt(0).getPhysicalNumberOfRows() - 1,
                                "下载文件应只包含授权部门数据");
                    }
                });
    }

    @Test
    @DisplayName("数据权限：上下文未透传时后台导出快速失败，而不是静默导出全量数据")
    void shouldFailFastWhenPermissionContextMissing() throws Exception {
        DataPermissionTaskDecorator.enabled = false;

        String taskId = submitExport(AUTHORIZED_DEPT);
        JsonNode info = awaitFinished(taskId);

        assertEquals("FAILED", info.path("status").asText(), "缺少权限上下文不应静默放行，实际：" + info);
        assertTrue(info.path("errorMessage").asText().contains("数据权限"),
                "失败原因应说明缺少数据权限上下文，实际：" + info.path("errorMessage").asText());
    }

    private String submitExport(String dept) throws Exception {
        MvcResult result = mockMvc.perform(get("/list-by-permission/export").principal(() -> "permission-owner").header("X-Dept", dept))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode node = objectMapper.readTree(result.getResponse().getContentAsByteArray());
        assertTrue(node.hasNonNull("taskId"), "应返回任务ID，实际：" + node);
        return node.get("taskId").asText();
    }

    private JsonNode awaitFinished(String taskId) throws Exception {
        long deadline = System.currentTimeMillis() + AWAIT_TIMEOUT_MILLIS;
        JsonNode last = null;
        while (System.currentTimeMillis() < deadline) {
            MvcResult result = mockMvc.perform(get("/export-excel/progress/" + taskId).principal(() -> "permission-owner")).andReturn();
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
     * 数据权限上下文（ThreadLocal），模拟业务项目中由权限 AOP 写入的上下文。
     */
    static final class DataPermissionContext {

        private static final ThreadLocal<String> DEPT = new ThreadLocal<>();

        static void set(String dept) {
            DEPT.set(dept);
        }

        static String get() {
            return DEPT.get();
        }

        static String require() {
            String dept = DEPT.get();
            if (dept == null || dept.isEmpty()) {
                throw new IllegalStateException("缺少数据权限上下文，禁止导出");
            }
            return dept;
        }

        static void clear() {
            DEPT.remove();
        }
    }

    /**
     * 模拟只在真实请求上建立的数据权限上下文，后台 AOP 重放仍需要 TaskDecorator 透传权限。
     */
    @Aspect
    @Order(0)
    static class DataPermissionAspect {

        static final AtomicInteger replays = new AtomicInteger();

        @Around("@annotation(exportExcel)")
        public Object around(ProceedingJoinPoint point, ExportExcel exportExcel) throws Throwable {
            RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
            if (attributes instanceof ServletRequestAttributes
                    && ((ServletRequestAttributes) attributes).getRequest() instanceof ExportRequestSnapshot) {
                replays.incrementAndGet();
                return point.proceed();
            }
            String dept = currentRequestDept();
            if (dept != null) {
                DataPermissionContext.set(dept);
            }
            try {
                return point.proceed();
            } finally {
                DataPermissionContext.clear();
            }
        }

        private String currentRequestDept() {
            RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
            if (!(attributes instanceof ServletRequestAttributes)) {
                return null;
            }
            HttpServletRequest request = ((ServletRequestAttributes) attributes).getRequest();
            return request.getHeader("X-Dept");
        }
    }

    /**
     * 把数据权限上下文从提交线程传递到任务线程。
     * <p>
     * 组件会把容器内所有 TaskDecorator Bean 组合后应用到导出线程池，
     * 且 decorate() 在提交线程执行，因此可以在这里捕获请求线程的 ThreadLocal。
     */
    static class DataPermissionTaskDecorator implements TaskDecorator {

        static volatile boolean enabled = true;

        @Override
        public Runnable decorate(Runnable runnable) {
            if (!enabled) {
                return runnable;
            }
            String dept = DataPermissionContext.get();
            if (dept == null) {
                return runnable;
            }
            return () -> {
                DataPermissionContext.set(dept);
                try {
                    runnable.run();
                } finally {
                    DataPermissionContext.clear();
                }
            };
        }
    }

    /**
     * 测试专用上下文：数据权限 AOP、上下文透传器与「接口内部拼 SQL」的导出接口。
     */
    @Configuration
    @EnableAutoConfiguration
    @RestController
    @MapperScan("io.github.luozhan.excel.integration")
    static class TestConfig {

        @Autowired
        private DemoMapper demoMapper;

        @Bean
        public DataPermissionAspect dataPermissionAspect() {
            return new DataPermissionAspect();
        }

        @Bean
        public TaskDecorator dataPermissionTaskDecorator() {
            return new DataPermissionTaskDecorator();
        }

        /**
         * 与真实业务一致：接口内部从上下文取权限值并拼入查询条件。
         */
        @GetMapping("/list-by-permission")
        @ExportExcel(fileName = "数据权限导出")
        public List<SimpleDemoVO> listByPermission() {
            return demoMapper.selectByDepartment(DataPermissionContext.require());
        }
    }
}
