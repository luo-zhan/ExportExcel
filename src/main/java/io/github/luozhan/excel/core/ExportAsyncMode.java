package io.github.luozhan.excel.core;

/**
 * 异步导出模式，用于 {@link ExportExcel#async()} 在方法级别覆盖全局配置。
 *
 * @author luozhan
 * @since 2026-12-04
 */
public enum ExportAsyncMode {

    /**
     * 跟随全局配置 {@code export.excel.async}（默认）
     */
    GLOBAL,

    /**
     * 强制同步导出：直接返回文件流，保持原有行为
     */
    SYNC,

    /**
     * 强制异步导出：立即返回任务ID，后台线程生成文件
     */
    ASYNC
}
