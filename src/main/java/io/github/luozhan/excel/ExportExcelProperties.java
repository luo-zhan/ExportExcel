package io.github.luozhan.excel;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 导出组件配置项，前缀 {@code export.excel}。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "export.excel")
public class ExportExcelProperties {

    /**
     * 是否启用异步导出（全局开关，默认 false 保持同步文件流行为）。
     * 单个接口可通过 {@code @ExportExcel(async = ASYNC/SYNC)} 覆盖。
     */
    private boolean async = false;

    /**
     * 异步任务超时时间：超过该时间仍未完成的任务会被置为 FAILED 并尝试中断执行线程，
     * 避免任务永远停留在 RUNNING。
     */
    private Duration timeout = Duration.ofMinutes(30);

    /**
     * 异步任务结果保留时长：任务完成（成功/失败）超过该时间后自动清理任务与文件。
     */
    private Duration taskTtl = Duration.ofHours(24);

    /**
     * 异步导出文件存储目录，为空时使用 {@code ${java.io.tmpdir}/export-excel}。
     */
    private String storageDir = "";

    /**
     * 异步导出线程池核心线程数
     */
    private int corePoolSize = 2;

    /**
     * 异步导出线程池最大线程数
     */
    private int maxPoolSize = 4;

    /**
     * 异步导出线程池队列容量，队列满时提交任务会直接失败
     */
    private int queueCapacity = 200;

    private int maxTasks = 1000;

    /**
     * 任务状态巡检间隔（超时判定与过期清理）
     */
    private Duration sweepInterval = Duration.ofSeconds(30);
}
