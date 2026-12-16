package io.github.luozhan.excel.async;

import io.github.luozhan.excel.ExportExcelProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ExportTaskManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldMarkTimeoutTaskWithStableFailureAndTime() throws Exception {
        ExportTaskManager manager = newManager(10, Duration.ofHours(1).toMillis());
        try {
            ExportTask task = manager.create("", "超时任务");
            assertTrue(task.markRunning());
            task.progressListener().onWritten(2, 5);
            Thread.sleep(25);
            manager.sweep();

            assertFalse(task.markSuccess());
            assertFalse(task.markFailed("覆盖超时原因"));
            task.progressListener().onWritten(5, 5);
            ExportTaskInfo info = manager.getInfo(task.getId());
            assertEquals(ExportTaskStatus.FAILED, info.getStatus());
            assertTrue(info.getErrorMessage().contains("超时"));
            assertEquals(2, info.getExportedRows());
            assertTrue(task.getFinishTime() > task.getStartTime());
            assertEquals(task.getFinishTime() - task.getStartTime(), info.getCostMillis());
        } finally {
            manager.destroy();
        }
    }

    @Test
    void shouldCountFinishedTasksUntilTheirTtlExpires() throws Exception {
        ExportTaskManager manager = new ExportTaskManager(storage(), properties(Duration.ofHours(1).toMillis(), 10, 1));
        try {
            ExportTask task = manager.create("", "过期任务");
            assertTrue(task.markRunning());
            assertTrue(task.markSuccess());
            assertThrows(IllegalStateException.class, () -> manager.create("", "登记已满"));

            Thread.sleep(25);
            manager.sweep();

            assertNull(manager.getInfo(task.getId()));
            assertEquals(ExportTaskStatus.PENDING, manager.create("", "可重新登记").getStatus());
        } finally {
            manager.destroy();
        }
    }

    @Test
    void shouldEnforceHardLimitAcrossConcurrentRegistrations() throws Exception {
        int limit = 4;
        ExportTaskManager manager = new ExportTaskManager(storage(), properties(60_000, 60_000, limit));
        ExecutorService callers = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> registrations = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                registrations.add(callers.submit(() -> {
                    start.await();
                    try {
                        manager.create("", "并发任务");
                        return true;
                    } catch (IllegalStateException expected) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int accepted = 0;
            for (Future<Boolean> registration : registrations) {
                if (registration.get(5, TimeUnit.SECONDS)) {
                    accepted++;
                }
            }
            assertEquals(limit, accepted);
            assertEquals(limit, manager.size());
        } finally {
            callers.shutdownNow();
            manager.destroy();
        }
    }

    @Test
    void shouldDetachRejectedTaskButKeepItsFailureSnapshot() {
        ExportTaskManager manager = newManager(60_000, 60_000);
        try {
            ExportTask task = manager.create("", "队列已满");
            manager.failNow(task, "导出任务队列已满，请稍后重试");

            assertNull(manager.getInfo(task.getId()));
            assertEquals(0, manager.size());
            ExportTaskInfo info = task.toInfo();
            assertEquals(ExportTaskStatus.FAILED, info.getStatus());
            assertEquals("导出任务队列已满，请稍后重试", info.getErrorMessage());
            assertEquals(0, task.getStartTime());
            assertEquals(task.getFinishTime() - task.getCreateTime(), info.getCostMillis());
            assertNull(info.getProgress());
        } finally {
            manager.destroy();
        }
    }

    @Test
    void shouldSweepOnlyExpiredManagedFilesAtStartup() throws Exception {
        LocalExportFileStorage storage = storage();
        Path base = storage.getBaseDir();
        ExportTaskManager manager = new ExportTaskManager(storage, properties(60_000, 60_000, 10));
        try {
            manager.startCleanupIfNeeded();
            assertFalse(Files.exists(base));

            Path expired = dataFile(base, "00000000000000000000000000000001", true);
            Path fresh = dataFile(base, "00000000000000000000000000000002", false);
            Path wrongId = dataFile(base, "not-a-task-id", true);
            Path extra = dataFile(base, "00000000000000000000000000000003", true);
            Path unrelated = Files.createFile(extra.getParent().resolve("keep.txt"));
            Path wrongName = Files.createFile(Files.createDirectory(base.resolve("00000000000000000000000000000004"))
                    .resolve("keep.xlsx"));

            manager.startCleanupIfNeeded();

            assertFalse(Files.exists(expired.getParent()));
            assertTrue(Files.isRegularFile(fresh));
            assertTrue(Files.isRegularFile(wrongId));
            assertTrue(Files.isRegularFile(extra));
            assertTrue(Files.isRegularFile(unrelated));
            assertTrue(Files.isRegularFile(wrongName));
        } finally {
            manager.destroy();
        }
    }

    @Test
    void shouldNotFollowStorageLinksDuringCleanup() throws Exception {
        Path base = Files.createDirectory(tempDir.resolve("storage"));
        Path outsideFile = dataFile(tempDir, "outside", true);
        Path linkedDir = base.resolve("00000000000000000000000000000005");
        Path linkedData = Files.createDirectory(base.resolve("00000000000000000000000000000006")).resolve("data.xlsx");
        Path linkedBase = tempDir.resolve("linked-storage");
        createLink(linkedDir, outsideFile.getParent());
        createLink(linkedData, outsideFile);
        createLink(linkedBase, base);
        Path realData = dataFile(base, "00000000000000000000000000000007", true);

        ExportTaskManager viaLink = new ExportTaskManager(new LocalExportFileStorage(linkedBase.toString()),
                properties(60_000, 60_000, 10));
        try {
            viaLink.startCleanupIfNeeded();
            assertTrue(Files.isRegularFile(realData));
        } finally {
            viaLink.destroy();
        }
        ExportTaskManager direct = newManager(60_000, 60_000);
        try {
            direct.startCleanupIfNeeded();
            assertFalse(Files.exists(realData));
            assertTrue(Files.isSymbolicLink(linkedDir));
            assertTrue(Files.isSymbolicLink(linkedData));
            assertTrue(Files.isRegularFile(outsideFile));
        } finally {
            direct.destroy();
        }
    }

    private static void createLink(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | FileSystemException e) {
            assumeTrue(false, "当前测试文件系统不支持创建符号链接：" + e);
        }
    }

    private static Path dataFile(Path base, String id, boolean stale) throws IOException {
        Path data = Files.createFile(Files.createDirectories(base.resolve(id)).resolve("data.xlsx"));
        if (stale) {
            Files.setLastModifiedTime(data, FileTime.from(Instant.now().minus(Duration.ofHours(2))));
        }
        return data;
    }

    private LocalExportFileStorage storage() {
        return new LocalExportFileStorage(tempDir.resolve("storage").toString());
    }

    private ExportTaskManager newManager(long timeoutMillis, long ttlMillis) {
        return new ExportTaskManager(storage(), properties(timeoutMillis, ttlMillis, 10));
    }

    static ExportExcelProperties properties(long timeoutMillis, long ttlMillis, int maxTasks) {
        ExportExcelProperties properties = new ExportExcelProperties();
        properties.setTimeout(Duration.ofMillis(timeoutMillis));
        properties.setTaskTtl(Duration.ofMillis(ttlMillis));
        properties.setMaxTasks(maxTasks);
        properties.setSweepInterval(Duration.ofHours(1));
        return properties;
    }
}
