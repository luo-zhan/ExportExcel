package io.github.luozhan.excel.async;

/**
 * 异步导出任务状态。
 *
 * @author luozhan
 * @since 2026-12-04
 */
public enum ExportTaskStatus {

    /**
     * 已创建，等待线程池调度
     */
    PENDING,

    /**
     * 正在查询与写文件
     */
    RUNNING,

    /**
     * 导出完成，文件可下载
     */
    SUCCESS,

    /**
     * 导出失败（含超时），失败原因见 errorMessage
     */
    FAILED
}
