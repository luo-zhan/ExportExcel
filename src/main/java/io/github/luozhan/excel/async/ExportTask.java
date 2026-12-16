package io.github.luozhan.excel.async;

import io.github.luozhan.excel.core.ExportProgressListener;

import java.util.concurrent.Future;

/**
 * 异步导出任务（内存态）。
 * <p>
 * 状态流转：PENDING → RUNNING → SUCCESS / FAILED，转移方法均带同步与状态校验，
 * 保证执行线程与超时巡检线程并发修改时不会出现「FAILED 又被改成 SUCCESS」的情况。
 *
 * @author luozhan
 * @since 2026-12-04
 */
public class ExportTask {

    /**
     * 异步导出相关接口的统一路径前缀
     */
    public static final String BASE_PATH = "/export-excel";

    public static final String PROGRESS_PATH = BASE_PATH + "/progress/";

    public static final String DOWNLOAD_PATH = BASE_PATH + "/download/";

    private final String id;

    /**
     * 应用上下文路径（部署在 contextPath 下时用于拼出可访问的下载地址）
     */
    private final String contextPath;

    /**
     * URL 编码后的基础文件名（不含后缀）
     */
    private final String fileName;

    private final String owner;

    private final long createTime = System.currentTimeMillis();

    private volatile long exportedRows;

    private volatile ExportTaskStatus status = ExportTaskStatus.PENDING;

    private volatile long totalRows = -1;

    private volatile String errorMessage;

    private volatile long startTime;

    private volatile long finishTime;

    private volatile Future<?> future;

    ExportTask(String id, String contextPath, String fileName, String owner) {
        this.id = id;
        this.contextPath = contextPath == null ? "" : contextPath;
        this.fileName = fileName;
        this.owner = owner;
    }

    boolean isOwnedBy(String candidate) {
        return owner != null && owner.equals(candidate);
    }

    /**
     * 由执行线程调用：标记任务开始执行。
     *
     * @return false 表示任务已被判定失败（如排队超时），不应继续执行
     */
    public synchronized boolean markRunning() {
        if (status != ExportTaskStatus.PENDING) {
            return false;
        }
        startTime = System.currentTimeMillis();
        status = ExportTaskStatus.RUNNING;
        return true;
    }

    /**
     * 由执行线程调用：标记任务成功。
     *
     * @return false 表示任务在执行期间已被判定失败，文件应丢弃
     */
    public synchronized boolean markSuccess() {
        if (status != ExportTaskStatus.RUNNING) {
            return false;
        }
        finishTime = System.currentTimeMillis();
        status = ExportTaskStatus.SUCCESS;
        return true;
    }

    /**
     * 标记任务失败（执行异常或超时）。
     *
     * @return false 表示任务已是终态，本次失败信息被忽略
     */
    public synchronized boolean markFailed(String message) {
        if (status == ExportTaskStatus.SUCCESS || status == ExportTaskStatus.FAILED) {
            return false;
        }
        errorMessage = message == null || message.trim().isEmpty() ? "导出任务失败" : message;
        finishTime = System.currentTimeMillis();
        status = ExportTaskStatus.FAILED;
        return true;
    }

    /**
     * 进度监听器：把切面回调转换为任务状态，供进度查询接口读取。
     */
    public ExportProgressListener progressListener() {
        return new ExportProgressListener() {
            @Override
            public void onTotal(long total) {
                synchronized (ExportTask.this) {
                    if (status == ExportTaskStatus.RUNNING && total > 0) {
                        totalRows = total;
                    }
                }
            }

            @Override
            public void onWritten(long exported, long total) {
                synchronized (ExportTask.this) {
                    if (status == ExportTaskStatus.RUNNING) {
                        exportedRows = exported;
                        if (total > 0) {
                            totalRows = total;
                        }
                    }
                }
            }
        };
    }

    /**
     * 生成对外快照。
     */
    public synchronized ExportTaskInfo toInfo() {
        long exported = exportedRows;
        long total = totalRows;
        Double progress = total > 0 ? Math.min(1D, (double) exported / total) : null;
        long begin = startTime > 0 ? startTime : createTime;
        long end = finishTime > 0 ? finishTime : System.currentTimeMillis();
        return new ExportTaskInfo(
                id,
                status,
                fileName + ".xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                total,
                exported,
                progress,
                contextPath + DOWNLOAD_PATH + id,
                contextPath + PROGRESS_PATH + id,
                errorMessage,
                createTime,
                end - begin);
    }

    public String getId() {
        return id;
    }

    public String getFileName() {
        return fileName;
    }

    public ExportTaskStatus getStatus() {
        return status;
    }

    public long getTotalRows() {
        return totalRows;
    }

    public long getExportedRows() {
        return exportedRows;
    }

    public long getCreateTime() {
        return createTime;
    }

    public long getStartTime() {
        return startTime;
    }

    public long getFinishTime() {
        return finishTime;
    }

    /**
     * 是否已进入终态（成功或失败）
     */
    public boolean isFinished() {
        return status == ExportTaskStatus.SUCCESS || status == ExportTaskStatus.FAILED;
    }

    public Future<?> getFuture() {
        return future;
    }

    void setFuture(Future<?> future) {
        this.future = future;
    }
}
