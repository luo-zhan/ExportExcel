package io.github.luozhan.excel.async;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.ByteArrayInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static io.github.luozhan.excel.async.ExportTaskManagerTest.properties;
import static org.junit.jupiter.api.Assertions.*;

class ExportTaskServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void shouldPublishSuccessOnlyAfterClosingExactlyOnce() {
        TrackingStorage storage = new TrackingStorage();
        ExportTaskManager manager = new ExportTaskManager(storage, properties(60_000, 60_000, 1));
        AtomicReference<Runnable> queued = new AtomicReference<>();
        ExportTaskService service = new ExportTaskService(manager, storage, queued::set);
        try {
            ExportTaskInfo pending = service.submit("/app", "测试", "owner", (stream, progress) -> {
                stream.write(1);
                progress.onWritten(1, 2);
            });
            assertEquals(ExportTaskStatus.PENDING, pending.getStatus());
            String id = pending.getTaskId();
            storage.onClose = () -> {
                ExportTaskInfo running = service.getInfo(id, "owner");
                assertEquals(ExportTaskStatus.RUNNING, running.getStatus());
                assertEquals(0.5D, running.getProgress().doubleValue());
                assertEquals(0, service.getTask(id).getFinishTime());
                assertDoesNotThrow(() -> assertNull(service.openDownloadStream(id)));
            };
            queued.get().run();

            ExportTaskInfo success = service.getInfo(id, "owner");
            assertEquals(ExportTaskStatus.SUCCESS, success.getStatus());
            assertNull(success.getErrorMessage());
            assertEquals(1, storage.closes);
            assertEquals(0, storage.deletes);
            assertTrue(service.getTask(id).getFinishTime() >= service.getTask(id).getStartTime());
        } finally {
            manager.destroy();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCloseAndDeleteOnWorkOrCloseFailure(boolean closeFails) {
        TrackingStorage storage = new TrackingStorage();
        storage.closeFails = closeFails;
        ExportTaskManager manager = new ExportTaskManager(storage, properties(60_000, 60_000, 1));
        ExportTaskService service = new ExportTaskService(manager, storage, Runnable::run);
        try {
            ExportTaskInfo info = service.submit("", "失败任务", (stream, progress) -> {
                if (!closeFails) {
                    throw new IOException("write failed");
                }
            });

            assertEquals(ExportTaskStatus.FAILED, info.getStatus());
            assertEquals(closeFails ? "close failed" : "write failed", info.getErrorMessage());
            assertEquals(1, storage.closes);
            assertEquals(1, storage.deletes);
            assertEquals(1, storage.closesAtDeletion);
            ExportTask task = service.getTask(info.getTaskId());
            assertTrue(task.getFinishTime() >= task.getStartTime());
        } finally {
            manager.destroy();
        }
    }

    @Test
    void shouldRemoveRejectedAndUnexpectedSubmissionsFromRegistry() {
        TrackingStorage storage = new TrackingStorage();
        ExportTaskManager manager = new ExportTaskManager(storage, properties(60_000, 60_000, 1));
        AtomicInteger executions = new AtomicInteger();
        ExportTaskWork work = (stream, progress) -> executions.incrementAndGet();
        try {
            RejectedExecutionException rejection = new RejectedExecutionException("full");
            ExportTaskService rejecting = new ExportTaskService(manager, storage, command -> { throw rejection; });
            IllegalStateException wrapped = assertThrows(IllegalStateException.class, () -> rejecting.submit("", "拒绝", work));
            assertSame(rejection, wrapped.getCause());
            assertEquals(0, manager.size());

            IllegalArgumentException brokenExecutor = new IllegalArgumentException("executor failed");
            AtomicReference<Runnable> handedOff = new AtomicReference<>();
            ExportTaskService broken = new ExportTaskService(manager, storage, command -> {
                handedOff.set(command);
                throw brokenExecutor;
            });
            assertSame(brokenExecutor, assertThrows(IllegalArgumentException.class, () -> broken.submit("", "异常退出", work)));
            assertEquals(0, manager.size());
            handedOff.get().run();
            assertEquals(0, executions.get());
            assertEquals(0, storage.deletes);

            ExportTaskService inlineThenThrows = new ExportTaskService(manager, storage, command -> {
                command.run();
                throw brokenExecutor;
            });
            assertSame(brokenExecutor,
                    assertThrows(IllegalArgumentException.class, () -> inlineThenThrows.submit("", "执行后异常退出", work)));
            assertEquals(0, manager.size());
            assertEquals(1, executions.get());
            assertEquals(1, storage.closes);
            assertEquals(1, storage.closesAtDeletion);
            assertEquals(ExportTaskStatus.SUCCESS, new ExportTaskService(manager, storage, Runnable::run)
                    .submit("", "仍可登记", work).getStatus());
        } finally {
            manager.destroy();
        }
    }

    @Test
    void shouldTimeoutQueuedWorkWithoutOpeningStorage() throws Exception {
        TrackingStorage storage = new TrackingStorage();
        ExportTaskManager manager = new ExportTaskManager(storage, properties(0, 60_000, 1));
        AtomicReference<Runnable> queued = new AtomicReference<>();
        ExportTaskService service = new ExportTaskService(manager, storage, queued::set);
        try {
            ExportTaskInfo pending = service.submit("", "排队任务", (stream, progress) -> stream.write(1));
            ExportTask task = service.getTask(pending.getTaskId());
            sweepUntil(manager, () -> task.getStatus() == ExportTaskStatus.FAILED);
            queued.get().run();

            assertTrue(task.getFuture().isCancelled());
            assertEquals(0, task.getStartTime());
            assertEquals(0, storage.closes);
            assertTrue(task.toInfo().getErrorMessage().contains("超时"));
        } finally {
            manager.destroy();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldCancelAndRetainLiveFileUntilLateWriterCloses(boolean workFails) throws Exception {
        AtomicInteger closes = new AtomicInteger();
        LocalExportFileStorage storage = new LocalExportFileStorage(tempDir.toString()) {
            @Override
            public OutputStream openWrite(String id) throws IOException {
                return new FilterOutputStream(super.openWrite(id)) {
                    @Override
                    public void close() throws IOException {
                        closes.incrementAndGet();
                        super.close();
                    }
                };
            }
        };
        ExportTaskManager manager = new ExportTaskManager(storage, properties(0, 0, 1));
        AtomicReference<Thread> worker = new AtomicReference<>();
        CountDownLatch writing = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExportTaskService service = new ExportTaskService(manager, storage, command -> {
            Thread thread = new Thread(command, "custom-export-executor-test");
            thread.setDaemon(true);
            worker.set(thread);
            thread.start();
        });
        try {
            String id = service.submit("", "超时任务", (stream, progress) -> {
                stream.write(1);
                writing.countDown();
                for (;;) {
                    try {
                        if (!release.await(5, TimeUnit.SECONDS)) {
                            throw new AssertionError("test did not release writer");
                        }
                        break;
                    } catch (InterruptedException ignored) {
                        interrupted.countDown();
                    }
                }
                if (workFails) {
                    throw new IOException("late write failure");
                }
                stream.write(2);
            }).getTaskId();
            ExportTask task = service.getTask(id);
            assertTrue(writing.await(5, TimeUnit.SECONDS));
            Path file = storage.getBaseDir().resolve(id).resolve("data.xlsx");
            Files.setLastModifiedTime(file, FileTime.from(Instant.now().minusSeconds(60)));

            sweepUntil(manager, () -> task.getStatus() == ExportTaskStatus.FAILED);
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            assertTrue(task.getFuture().isCancelled());
            sweepUntil(manager, () -> service.getInfo(id) == null);
            assertTrue(Files.isRegularFile(file));
            assertEquals(0, closes.get());

            release.countDown();
            worker.get().join(5000);
            assertFalse(worker.get().isAlive());
            assertEquals(1, closes.get());
            assertFalse(Files.exists(file));
            assertEquals(ExportTaskStatus.FAILED, task.getStatus());
            assertTrue(task.toInfo().getErrorMessage().contains("超时"));
        } finally {
            release.countDown();
            if (worker.get() != null) {
                worker.get().join(5000);
            }
            manager.destroy();
        }
    }

    @Test
    void shouldAuthorizeOnlyTheResolvedOwnerWithoutCreatingSessionsOnReads() throws Exception {
        TrackingStorage storage = new TrackingStorage();
        ExportTaskManager manager = new ExportTaskManager(storage, properties(60_000, 60_000, 2));
        ExportTaskOwnerResolver resolver = new ExportTaskOwnerResolver();
        ExportTaskService service = new ExportTaskService(manager, storage, Runnable::run);
        ExportProgressController controller = new ExportProgressController(service, resolver);
        try {
            MockHttpServletRequest anonymous = new MockHttpServletRequest();
            MockHttpServletRequest unknown = new MockHttpServletRequest();
            assertNull(resolver.resolve(anonymous, false));
            assertNull(anonymous.getSession(false));
            String owner = resolver.resolve(anonymous, true);
            String id = service.submit("", "匿名任务", owner, (stream, progress) -> stream.write(1)).getTaskId();
            assertEquals(HttpStatus.OK, controller.progress(id, anonymous).getStatusCode());

            MockHttpServletRequest principal = new MockHttpServletRequest();
            principal.setUserPrincipal(() -> anonymous.getSession(false).getId());
            String principalOwner = resolver.resolve(principal, true);
            assertNotEquals(owner, principalOwner);
            assertNull(principal.getSession(false));
            principal.setSession(anonymous.getSession(false));
            assertEquals(principalOwner, resolver.resolve(principal, false));

            ResponseEntity<?> missing = controller.progress("unknown", unknown);
            assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
            assertEquals(missing, controller.progress(id, unknown));
            assertEquals(missing, controller.progress(id, principal));
            assertEquals(missing, controller.download(id, principal));
            assertNull(unknown.getSession(false));
            assertEquals(HttpStatus.OK, controller.download(id, anonymous).getStatusCode());

            String ownerless = service.submit("", "内部任务", (stream, progress) -> stream.write(1)).getTaskId();
            assertNotNull(service.getInfo(ownerless));
            assertEquals(missing, controller.progress(ownerless, unknown));
        } finally {
            manager.destroy();
        }
    }

    private static void sweepUntil(ExportTaskManager manager, BooleanSupplier done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        do {
            manager.sweep();
            if (done.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        } while (System.nanoTime() < deadline);
        fail("巡检未在测试期限内达到预期状态");
    }

    private static final class TrackingStorage implements ExportFileStorage {
        private Runnable onClose = () -> { };
        private boolean closeFails;
        private int closes;
        private int deletes;
        private int closesAtDeletion;

        @Override
        public OutputStream openWrite(String id) {
            return new OutputStream() {
                @Override
                public void write(int value) { }

                @Override
                public void close() throws IOException {
                    closes++;
                    onClose.run();
                    if (closeFails) {
                        throw new IOException("close failed");
                    }
                }
            };
        }

        @Override
        public InputStream openRead(String id) {
            return new ByteArrayInputStream(new byte[] {1});
        }

        @Override
        public void delete(String id) {
            deletes++;
            closesAtDeletion = closes;
        }
    }
}
