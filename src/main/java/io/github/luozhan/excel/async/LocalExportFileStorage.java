package io.github.luozhan.excel.async;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Iterator;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/**
 * 本地临时目录文件存储，目录结构为 {@code ${baseDir}/${taskId}/data.xlsx}。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@Slf4j
public class LocalExportFileStorage implements ExportFileStorage {

    private static final String DEFAULT_DIR_NAME = "export-excel";

    private static final String DATA_FILE_NAME = "data.xlsx";

    private static final Pattern TASK_ID_PATTERN = Pattern.compile("[0-9a-fA-F]{32}");

    private final Path baseDir;

    public LocalExportFileStorage(String storageDir) {
        Path configured = storageDir == null || storageDir.trim().isEmpty()
                ? Paths.get(System.getProperty("java.io.tmpdir"), DEFAULT_DIR_NAME)
                : Paths.get(storageDir.trim());
        this.baseDir = configured.toAbsolutePath().normalize();
        log.info("异步导出文件存储目录：{}", baseDir);
    }

    public Path getBaseDir() {
        return baseDir;
    }

    @Override
    public OutputStream openWrite(String taskId) throws IOException {
        Path dir = taskDir(taskId);
        Files.createDirectories(baseDir);
        if (!Files.isDirectory(baseDir, NOFOLLOW_LINKS)) {
            throw new IOException("非法的导出文件存储目录：" + baseDir);
        }
        try {
            Files.createDirectory(dir);
        } catch (FileAlreadyExistsException e) {
            if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) {
                throw e;
            }
        }
        return Files.newOutputStream(dir.resolve(DATA_FILE_NAME),
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE, NOFOLLOW_LINKS);
    }

    @Override
    public InputStream openRead(String taskId) throws IOException {
        Path dir = taskDir(taskId);
        Path file = dir.resolve(DATA_FILE_NAME);
        if (!Files.isDirectory(baseDir, NOFOLLOW_LINKS) || !Files.isDirectory(dir, NOFOLLOW_LINKS)
                || !Files.isRegularFile(file, NOFOLLOW_LINKS)) {
            return null;
        }
        try {
            return Files.newInputStream(file, NOFOLLOW_LINKS);
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    @Override
    public void delete(String taskId) {
        Path dir = taskDir(taskId);
        if (!Files.isDirectory(baseDir, NOFOLLOW_LINKS) || !Files.isDirectory(dir, NOFOLLOW_LINKS)) {
            return;
        }
        Path file = dir.resolve(DATA_FILE_NAME);
        try {
            if (Files.isRegularFile(file, NOFOLLOW_LINKS)) {
                Files.deleteIfExists(file);
            }
            Files.deleteIfExists(dir);
        } catch (DirectoryNotEmptyException ignored) {
            // 非组件内容原样保留。
        } catch (IOException e) {
            log.warn("删除导出文件失败：{}", file, e);
        }
    }

    boolean hasManagedFiles() {
        return visitManagedFiles(file -> true);
    }

    /** 仅清理符合组件布局且最后修改时间早于阈值的非活动文件。 */
    void sweepOrphans(long cutoffMillis, Predicate<String> active) {
        visitManagedFiles(file -> {
            String id = file.getParent().getFileName().toString();
            try {
                if (Files.getLastModifiedTime(file, NOFOLLOW_LINKS).toMillis() < cutoffMillis && !active.test(id)) {
                    delete(id);
                }
            } catch (NoSuchFileException ignored) {
                // 已被并发删除。
            } catch (IOException e) {
                log.warn("检查遗留导出文件失败：{}", file, e);
            }
            return false;
        });
    }

    private boolean visitManagedFiles(Predicate<Path> visitor) {
        if (!Files.isDirectory(baseDir, NOFOLLOW_LINKS)) {
            return false;
        }
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(baseDir)) {
            for (Path dir : dirs) {
                if (!TASK_ID_PATTERN.matcher(dir.getFileName().toString()).matches()
                        || !Files.isDirectory(dir, NOFOLLOW_LINKS)) {
                    continue;
                }
                try {
                    Path file = findManagedFile(dir);
                    if (file != null && visitor.test(file)) {
                        return true;
                    }
                } catch (NoSuchFileException ignored) {
                    // 已被并发删除。
                } catch (IOException | DirectoryIteratorException e) {
                    log.warn("检查导出任务目录失败：{}", dir, e);
                }
            }
        } catch (NoSuchFileException ignored) {
            // 存储目录不存在时无需巡检。
        } catch (IOException | DirectoryIteratorException e) {
            log.warn("检查导出文件存储目录失败：{}", baseDir, e);
        }
        return false;
    }

    private static Path findManagedFile(Path dir) throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            Iterator<Path> iterator = files.iterator();
            if (iterator.hasNext()) {
                Path file = iterator.next();
                if (DATA_FILE_NAME.equals(file.getFileName().toString()) && !iterator.hasNext()
                        && Files.isRegularFile(file, NOFOLLOW_LINKS)) {
                    return file;
                }
            }
            return null;
        }
    }

    private Path taskDir(String taskId) {
        if (taskId == null || !TASK_ID_PATTERN.matcher(taskId).matches()) {
            throw new IllegalArgumentException("非法的导出任务ID：" + taskId);
        }
        return baseDir.resolve(taskId);
    }
}
