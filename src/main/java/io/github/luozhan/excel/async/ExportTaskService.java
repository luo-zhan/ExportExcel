package io.github.luozhan.excel.async;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;

/**
 * 异步导出任务服务：负责任务提交、文件读写与状态流转。
 * <p>
 * 具体的查询与写表逻辑由 {@link ExportTaskWork} 提供（切面内部仍复用原 Controller 方法），
 * 本类不含任何 Servlet / Excel 相关代码。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@Slf4j
public class ExportTaskService {

    private final ExportTaskManager taskManager;

    private final ExportFileStorage fileStorage;

    private final Executor executor;

    public ExportTaskService(ExportTaskManager taskManager, ExportFileStorage fileStorage, Executor executor) {
        this.taskManager = taskManager;
        this.fileStorage = fileStorage;
        this.executor = executor;
    }

    /**
     * 提交异步导出任务，立即返回任务快照。
     *
     * @param contextPath 应用上下文路径，用于拼出下载/进度地址
     * @param fileName    URL 编码后的基础文件名（不含后缀）
     * @param work        实际导出逻辑
     */
    public ExportTaskInfo submit(String contextPath, String fileName, ExportTaskWork work) {
        return submit(contextPath, fileName, null, work);
    }

    /** 提交绑定归属的异步导出任务。 */
    public ExportTaskInfo submit(String contextPath, String fileName, String owner, ExportTaskWork work) {
        ExportTask task = taskManager.create(contextPath, fileName, owner);
        FutureTask<Void> future = new FutureTask<>(() -> execute(task, work), null);
        taskManager.bindFuture(task, future);
        try {
            executor.execute(future);
        } catch (RejectedExecutionException e) {
            String message = "导出任务队列已满，请稍后重试";
            taskManager.failNow(task, message);
            throw new IllegalStateException(message, e);
        } catch (Throwable e) {
            taskManager.failNow(task, "导出任务提交失败");
            throw e;
        }
        log.info("提交异步导出任务，taskId={}，文件名={}", task.getId(), fileName);
        return task.toInfo();
    }

    public ExportTaskInfo getInfo(String taskId) {
        return taskManager.getInfo(taskId);
    }

    public ExportTaskInfo getInfo(String taskId, String owner) {
        return taskManager.getInfo(taskId, owner);
    }

    public ExportTask getTask(String taskId) {
        return taskManager.get(taskId);
    }

    /** 打开已成功发布的任务文件；任务未成功、已过期或文件不存在时返回 {@code null}。 */
    public InputStream openDownloadStream(String taskId) throws IOException {
        ExportTask task = taskManager.get(taskId);
        return task != null && task.getStatus() == ExportTaskStatus.SUCCESS ? fileStorage.openRead(taskId) : null;
    }

    private void execute(ExportTask task, ExportTaskWork work) {
        if (!taskManager.beginExecution(task)) {
            return;
        }
        try (OutputStream outputStream = fileStorage.openWrite(task.getId())) {
            work.run(outputStream, task.progressListener());
        } catch (Throwable e) {
            String message = buildErrorMessage(e);
            if (taskManager.finishExecution(task, message)) {
                log.error("异步导出任务失败，taskId={}，原因：{}", task.getId(), message, e);
            }
            return;
        }
        if (taskManager.finishExecution(task, null)) {
            log.info("异步导出任务完成，taskId={}，共{}条，耗时{}ms", task.getId(), task.getExportedRows(),
                    task.getFinishTime() - task.getStartTime());
        }
    }

    private static String buildErrorMessage(Throwable e) {
        String message;
        if (e instanceof InterruptedException) {
            message = "导出任务被中断（可能已超时终止）";
        } else {
            message = e.getMessage();
            if (message == null || message.trim().isEmpty()) {
                message = e.getClass().getSimpleName();
            }
        }
        return message.length() > 500 ? message.substring(0, 500) : message;
    }
}
