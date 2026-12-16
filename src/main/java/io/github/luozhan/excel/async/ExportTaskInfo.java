package io.github.luozhan.excel.async;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 异步导出任务快照（对外返回结构）。
 * <p>
 * 同时用于提交任务时的响应体与进度查询接口。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@Getter
@AllArgsConstructor
public class ExportTaskInfo {

    /**
     * 任务ID
     */
    private final String taskId;

    /**
     * 任务状态
     */
    private final ExportTaskStatus status;

    /**
     * 下载文件名（已URL编码的基础名 + 后缀）
     */
    private final String fileName;

    /**
     * 下载文件的 Content-Type
     */
    private final String contentType;

    /**
     * 导出总条数，{@code -1} 表示未知（如纯游标分页无法在不改写业务SQL的前提下取总数）
     */
    private final long totalRows;

    /**
     * 已导出条数
     */
    private final long exportedRows;

    /**
     * 导出进度（0~1 的浮点数），总条数未知时为 {@code null}
     */
    private final Double progress;

    /**
     * 下载地址（任务未成功时调用会返回失败信息）
     */
    private final String downloadUrl;

    /**
     * 进度查询地址
     */
    private final String progressUrl;

    /**
     * 失败原因，成功时为 null
     */
    private final String errorMessage;

    /**
     * 任务创建时间（毫秒时间戳）
     */
    private final long createTime;

    /**
     * 任务耗时（毫秒），未开始或未结束时为已运行时长
     */
    private final long costMillis;
}
