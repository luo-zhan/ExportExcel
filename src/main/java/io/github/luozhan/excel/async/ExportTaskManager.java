package io.github.luozhan.excel.async;

import io.github.luozhan.excel.ExportExcelProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 异步导出任务登记与生命周期管理。
 * <p>
 * 任务保存在内存中，超时任务立即对外可见为失败，写线程返回后才清理其文件。
 * 同一任务的查询与下载须路由到同一实例。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@Slf4j
public class ExportTaskManager implements DisposableBean {

    private final Map<String, ExportTask> tasks = new ConcurrentHashMap<>();

    // 文件写入期间，即使登记已因拒绝或 TTL 移除，巡检也不能碰该文件。
    private final Set<String> writing = ConcurrentHashMap.newKeySet();

    private final ExportFileStorage fileStorage;

    private final long timeoutMillis;

    private final long taskTtlMillis;

    private final long sweepIntervalMillis;

    private final int maxTasks;

    private ScheduledExecutorService sweeper;

    private boolean destroyed;

    public ExportTaskManager(ExportFileStorage fileStorage, ExportExcelProperties properties) {
        this.fileStorage = fileStorage;
        this.timeoutMillis = properties.getTimeout().toMillis();
        this.taskTtlMillis = properties.getTaskTtl().toMillis();
        this.sweepIntervalMillis = Math.max(1000L, properties.getSweepInterval().toMillis());
        this.maxTasks = properties.getMaxTasks();
        if (maxTasks < 1) {
            throw new IllegalArgumentException("异步导出任务登记上限必须大于 0");
        }
    }

    /**
     * 启动时检查本地存储是否有遗留文件。没有时不建目录、不启动巡检线程。
     */
    public void startCleanupIfNeeded() {
        if (fileStorage instanceof LocalExportFileStorage && ((LocalExportFileStorage) fileStorage).hasManagedFiles()) {
            ensureSweeperStarted();
            sweep();
        }
    }

    public ExportTask create(String contextPath, String fileName) {
        return create(contextPath, fileName, null);
    }

    /** 创建并登记 PENDING 任务；登记上限包含仍在 TTL 内的终态任务。 */
    public synchronized ExportTask create(String contextPath, String fileName, String owner) {
        if (tasks.size() >= maxTasks) {
            throw new IllegalStateException("导出任务数量已达上限，请稍后重试");
        }
        ensureSweeperStarted();
        ExportTask task = new ExportTask(UUID.randomUUID().toString().replace("-", ""), contextPath, fileName, owner);
        tasks.put(task.getId(), task);
        return task;
    }

    public ExportTask get(String taskId) {
        return taskId == null ? null : tasks.get(taskId);
    }

    public ExportTaskInfo getInfo(String taskId) {
        ExportTask task = get(taskId);
        return task == null ? null : task.toInfo();
    }

    public ExportTaskInfo getInfo(String taskId, String owner) {
        ExportTask task = get(taskId);
        return task != null && task.isOwnedBy(owner) ? task.toInfo() : null;
    }

    /** 提交前绑定 Future，供超时取消；兼容调用方在提交后绑定。 */
    public void bindFuture(ExportTask task, Future<?> future) {
        boolean failed;
        synchronized (task) {
            task.setFuture(future);
            failed = task.getStatus() == ExportTaskStatus.FAILED;
        }
        if (failed) {
            cancel(task);
        }
    }

    /** 提交阶段失败：立即撤销登记并尝试取消，已经开始的写入由执行线程清理。 */
    public void failNow(ExportTask task, String message) {
        boolean delete;
        synchronized (task) {
            task.markFailed(message);
            // 未开始的任务没写文件；已结束的内联执行可能已经发布成功。
            delete = remove(task) && task.getStatus() == ExportTaskStatus.SUCCESS && !writing.contains(task.getId());
        }
        try {
            cancel(task);
        } finally {
            if (delete) {
                deleteFile(task.getId());
            }
        }
    }

    boolean beginExecution(ExportTask task) {
        synchronized (task) {
            if (!task.markRunning()) {
                return false;
            }
            writing.add(task.getId());
            return true;
        }
    }

    /** 由写线程在关闭存储流后调用；超时或提交失败的文件不发布。 */
    boolean finishExecution(ExportTask task, String failureMessage) {
        String id = task.getId();
        boolean updated;
        synchronized (task) {
            updated = failureMessage == null ? task.markSuccess() : task.markFailed(failureMessage);
            if (task.getStatus() == ExportTaskStatus.SUCCESS) {
                writing.remove(id);
                return updated;
            }
        }
        try {
            deleteFile(id);
        } finally {
            writing.remove(id);
        }
        return updated;
    }

    /** 巡检超时与 TTL；也可由调用方或测试手动触发。 */
    public void sweep() {
        long now = System.currentTimeMillis();
        for (ExportTask task : tasks.values()) {
            try {
                boolean delete = false;
                boolean timedOut = false;
                synchronized (task) {
                    if (task.isFinished()) {
                        if (now - task.getFinishTime() > taskTtlMillis && remove(task)) {
                            delete = !writing.contains(task.getId());
                            log.debug("清理过期导出任务，taskId={}", task.getId());
                        }
                    } else {
                        long begin = task.getStartTime() > 0 ? task.getStartTime() : task.getCreateTime();
                        if (now - begin > timeoutMillis) {
                            timedOut = task.markFailed("导出任务超时（超过" + timeoutMillis + "毫秒未完成），已取消");
                        }
                    }
                }
                if (timedOut) {
                    cancel(task);
                    log.warn("异步导出任务超时，taskId={}，已导出{}条", task.getId(), task.getExportedRows());
                } else if (delete) {
                    deleteFile(task.getId());
                }
            } catch (RuntimeException e) {
                log.warn("导出任务巡检异常，taskId={}", task.getId(), e);
            }
        }
        if (fileStorage instanceof LocalExportFileStorage) {
            try {
                ((LocalExportFileStorage) fileStorage).sweepOrphans(now - taskTtlMillis,
                        id -> tasks.containsKey(id) || writing.contains(id));
            } catch (RuntimeException e) {
                log.warn("本地遗留导出文件巡检异常", e);
            }
        }
    }

    public int size() {
        return tasks.size();
    }

    @Override
    public synchronized void destroy() {
        destroyed = true;
        if (sweeper != null) {
            sweeper.shutdownNow();
        }
    }

    private synchronized boolean remove(ExportTask task) {
        return tasks.remove(task.getId(), task);
    }

    private void cancel(ExportTask task) {
        Future<?> future = task.getFuture();
        if (future != null && !future.isDone()) {
            future.cancel(true);
        }
    }

    private void deleteFile(String id) {
        try {
            fileStorage.delete(id);
        } catch (RuntimeException e) {
            log.warn("删除导出文件失败，taskId={}", id, e);
        }
    }

    private synchronized void ensureSweeperStarted() {
        if (destroyed) {
            throw new IllegalStateException("异步导出任务管理器已关闭");
        }
        if (sweeper == null) {
            ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "export-excel-task-sweeper");
                thread.setDaemon(true);
                return thread;
            });
            try {
                executor.scheduleWithFixedDelay(this::sweep, sweepIntervalMillis, sweepIntervalMillis, TimeUnit.MILLISECONDS);
                sweeper = executor;
            } catch (RuntimeException | Error e) {
                executor.shutdownNow();
                throw e;
            }
        }
    }
}
