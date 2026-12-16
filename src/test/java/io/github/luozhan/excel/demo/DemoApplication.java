package io.github.luozhan.excel.demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;

import java.util.Collections;

/**
 * 模拟数据导出 Demo 启动类（不依赖数据库）。
 * <p>
 * 启动后访问 <a href="http://localhost:18080/">http://localhost:18080/</a> 打开 Demo 页面。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@SpringBootApplication(scanBasePackages = "io.github.luozhan.excel.demo", exclude = DataSourceAutoConfiguration.class)
public class DemoApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(DemoApplication.class);
        application.setDefaultProperties(Collections.singletonMap("server.port", "18080"));
        application.run(args);
    }
}
