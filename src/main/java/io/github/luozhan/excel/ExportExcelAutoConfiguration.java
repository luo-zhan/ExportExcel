package io.github.luozhan.excel;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.luozhan.excel.async.AsyncExportAckAdvice;
import io.github.luozhan.excel.async.ExportFileStorage;
import io.github.luozhan.excel.async.ExportProgressController;
import io.github.luozhan.excel.async.ExportTaskManager;
import io.github.luozhan.excel.async.ExportTaskOwnerResolver;
import io.github.luozhan.excel.async.ExportTaskService;
import io.github.luozhan.excel.async.LocalExportFileStorage;
import io.github.luozhan.excel.core.ExportExcelAspect;
import io.github.luozhan.excel.core.ExportHandlerMapping;
import io.github.luozhan.excel.cursor.CursorMetadataResolver;
import io.github.luozhan.excel.cursor.CursorPaginationInterceptor;
import io.github.luozhan.excel.paramhandle.req.impl.MybatisPlusPageParamHandler;
import io.github.luozhan.excel.paramhandle.rsp.impl.MybatisPlusPageDataConverter;
import io.github.luozhan.excel.paramhandle.rsp.impl.SpringPageDataConverter;
import io.github.luozhan.excel.writehandle.AdaptiveWidthCellWriteHandler;
import io.github.luozhan.excel.writehandle.SwaggerPropertySimpleWriteHandler;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.task.TaskDecorator;
import org.springframework.data.domain.Page;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * ExportExcel自动配置
 * <p>
 * 声明在 MyBatis / MyBatis-Plus 自动配置之后加载，
 * 确保 {@code @ConditionalOnBean(SqlSessionFactory.class)} 评估时 SqlSessionFactory 已注册，
 * 避免因自动配置顺序问题导致游标拦截器被静默跳过。
 *
 * @author luozhan
 * @since 2026-05-04
 */
@AutoConfiguration(afterName = {
        "com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration",
        "org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration"
})
@Import(ExportExcelAspect.class)
public class ExportExcelAutoConfiguration {


    /**
     * 组件配置项：export.excel.*（异步开关、任务超时、线程池、文件目录等）
     */
    @Bean
    @ConditionalOnMissingBean
    @ConfigurationProperties(prefix = "export.excel")
    public ExportExcelProperties exportExcelProperties() {
        return new ExportExcelProperties();
    }

    /**
     * 利用Swagger注解省略列名配置处理器
     */
    @Bean
    @ConditionalOnMissingBean
    public SwaggerPropertySimpleWriteHandler swaggerPropertySimpleWriteHandler() {
        return new SwaggerPropertySimpleWriteHandler();
    }

    /**
     * 自动调整列宽处理器
     */
    @Bean
    @ConditionalOnMissingBean
    public AdaptiveWidthCellWriteHandler adaptiveWidthCellWriteHandler() {
        return new AdaptiveWidthCellWriteHandler();
    }

    /**
     * 注册导出tHandlerMapping：识别 /xxx/export 请求并映射到查询接口
     */
    @Bean
    public ExportHandlerMapping exportFallbackHandlerMapping(@Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping) {
        return new ExportHandlerMapping(handlerMapping);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({SqlSessionFactory.class, CCJSqlParserUtil.class})
    @ConditionalOnBean(SqlSessionFactory.class)
    static class CursorConfiguration {
        @Bean
        @ConditionalOnMissingBean
        CursorMetadataResolver cursorMetadataResolver() {
            return new CursorMetadataResolver();
        }

        @Bean
        @ConditionalOnMissingBean
        CursorPaginationInterceptor cursorPaginationInterceptor() {
            return new CursorPaginationInterceptor();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(Page.class)
    static class SpringDataConfiguration {
        @Bean
        SpringPageDataConverter springPageToListConverter() {
            return new SpringPageDataConverter();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(IPage.class)
    static class MybatisPlusConfiguration {
        @Bean
        MybatisPlusPageDataConverter mybatisPlusPageDataConverter() {
            return new MybatisPlusPageDataConverter();
        }

        @Bean
        MybatisPlusPageParamHandler mybatisPlusPageParamHandler() {
            return new MybatisPlusPageParamHandler();
        }
    }

    /**
     * 异步导出文件存储（默认本地临时目录，可自行实现 ExportFileStorage 落 OSS）
     */
    @Bean
    @ConditionalOnMissingBean
    public ExportFileStorage exportFileStorage(ExportExcelProperties properties) {
        return new LocalExportFileStorage(properties.getStorageDir());
    }

    /**
     * 异步导出线程池。
     * <p>
     * 业务侧如果有租户/安全上下文需要透传，注册标准 {@link TaskDecorator} Bean 即可自动生效。
     */
    @Bean(name = "exportExcelTaskExecutor")
    @Lazy
    @ConditionalOnMissingBean(name = "exportExcelTaskExecutor")
    public ThreadPoolTaskExecutor exportExcelTaskExecutor(ExportExcelProperties properties,
                                                          ObjectProvider<TaskDecorator> taskDecorators) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(Math.max(1, properties.getCorePoolSize()));
        executor.setMaxPoolSize(Math.max(properties.getCorePoolSize(), properties.getMaxPoolSize()));
        executor.setQueueCapacity(Math.max(0, properties.getQueueCapacity()));
        executor.setThreadNamePrefix("export-excel-");
        executor.setWaitForTasksToCompleteOnShutdown(false);
        List<TaskDecorator> decorators = new ArrayList<>();
        taskDecorators.orderedStream().forEach(decorators::add);
        if (!decorators.isEmpty()) {
            executor.setTaskDecorator(runnable -> {
                Runnable decorated = runnable;
                for (TaskDecorator decorator : decorators) {
                    decorated = decorator.decorate(decorated);
                }
                return decorated;
            });
        }
        return executor;
    }

    /**
     * 异步导出任务登记与生命周期管理
     */
    @Bean(initMethod = "startCleanupIfNeeded")
    @ConditionalOnMissingBean
    public ExportTaskManager exportTaskManager(ExportFileStorage exportFileStorage, ExportExcelProperties properties) {
        return new ExportTaskManager(exportFileStorage, properties);
    }

    /**
     * 异步导出任务服务
     */
    @Bean
    @ConditionalOnMissingBean
    public ExportTaskService exportTaskService(ExportTaskManager exportTaskManager,
                                               ExportFileStorage exportFileStorage,
                                               @Lazy @Qualifier("exportExcelTaskExecutor") Executor exportExcelTaskExecutor) {
        return new ExportTaskService(exportTaskManager, exportFileStorage, exportExcelTaskExecutor);
    }

    @Bean
    @ConditionalOnMissingBean
    public ExportTaskOwnerResolver exportTaskOwnerResolver() {
        return new ExportTaskOwnerResolver();
    }

    @Bean
    @ConditionalOnMissingBean
    public ExportProgressController exportProgressController(ExportTaskService exportTaskService,
                                                               ExportTaskOwnerResolver ownerResolver) {
        return new ExportProgressController(exportTaskService, ownerResolver);
    }

    /**
     * 异步导出响应体写入器：把「方法返回类型是业务VO、实际需要返回任务ID」的响应体替换为任务信息 JSON
     */
    @Bean
    @ConditionalOnMissingBean
    public AsyncExportAckAdvice asyncExportAckAdvice(ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new AsyncExportAckAdvice(objectMapperProvider);
    }


}
