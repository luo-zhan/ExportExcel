package io.github.luozhan.excel;

import io.github.luozhan.excel.core.ExportExcel;
import io.github.luozhan.excel.core.ExportExcelAspect;
import io.github.luozhan.excel.cursor.CursorMetadataResolver;
import io.github.luozhan.excel.integration.SimpleDemoVO;
import io.github.luozhan.excel.paramhandle.rsp.impl.MybatisPlusPageDataConverter;
import io.github.luozhan.excel.paramhandle.rsp.impl.SpringPageDataConverter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link ExportExcelAutoConfiguration} 自动装配集成测试：
 * 验证默认上下文下核心 Bean 的注册情况。
 */
@SpringBootTest(classes = ExportExcelAutoConfigurationTest.TestConfig.class)
public class ExportExcelAutoConfigurationTest {

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("应注册 ExportExcelAspect 切面 Bean")
    void shouldRegisterExportExcelAspectBean() {
        ExportExcelAspect aspect = applicationContext.getBean(ExportExcelAspect.class);
        assertNotNull(aspect);
    }

    @Test
    @DisplayName("应注册 MybatisPlus IPage 到 List 的转换器 Bean")
    void shouldRegisterMybatisPlusPageDataConverterBean() {
        MybatisPlusPageDataConverter converter = applicationContext.getBean(MybatisPlusPageDataConverter.class);
        assertNotNull(converter);
    }

    @Test
    @DisplayName("应注册 Spring Page 到 List 的转换器 Bean")
    void shouldRegisterSpringPageDataConverterBean() {
        SpringPageDataConverter converter = applicationContext.getBean(SpringPageDataConverter.class);
        assertNotNull(converter);
    }

    @Test
    void shouldExportWithoutOptionalFrameworks() {
        new WebApplicationContextRunner()
                .withClassLoader(new FilteredClassLoader("org.apache.ibatis", "com.baomidou.mybatisplus",
                        "org.springframework.data", "net.sf.jsqlparser"))
                .withConfiguration(AutoConfigurations.of(ExportExcelAutoConfiguration.class,
                        AopAutoConfiguration.class, WebMvcAutoConfiguration.class,
                        JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class))
                .withUserConfiguration(MinimalController.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(ExportExcelAspect.class)
                            .doesNotHaveBean(CursorMetadataResolver.class)
                            .doesNotHaveBean("mybatisPlusPageDataConverter")
                            .doesNotHaveBean("springPageToListConverter");
                    MockMvcBuilders.webAppContextSetup(context).build()
                            .perform(get("/minimal/export"))
                            .andExpect(status().isOk())
                            .andExpect(header().exists("Content-Disposition"));
                    assertThat(context.getBeanFactory().containsSingleton("exportExcelTaskExecutor")).isFalse();
                });
    }

    @RestController
    public static class MinimalController {
        @GetMapping("/minimal")
        @ExportExcel
        public List<SimpleDemoVO> list() {
            return Collections.singletonList(new SimpleDemoVO());
        }
    }

    @Configuration
    @EnableAutoConfiguration
    static class TestConfig {
    }
}
