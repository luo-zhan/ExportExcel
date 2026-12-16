package io.github.luozhan.excel.async;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 异步导出文件存储扩展接口。
 * <p>
 * 默认实现 {@link LocalExportFileStorage} 写入本地临时目录；
 * 需要落 OSS / 对象存储时实现本接口并注册为 Spring Bean 即可（下载接口会走 {@link #openRead(String)}）。
 *
 * @author luozhan
 * @since 2026-12-04
 */
public interface ExportFileStorage {

    /**
     * 打开任务文件的写入流（文件已存在时覆盖）。
     *
     * @param taskId 任务ID
     */
    OutputStream openWrite(String taskId) throws IOException;

    /**
     * 打开任务文件的读取流。
     *
     * @return 文件不存在时返回 {@code null}
     */
    InputStream openRead(String taskId) throws IOException;

    /**
     * 删除任务对应的文件（任务失败或过期清理时调用），实现需保证幂等。
     */
    void delete(String taskId);
}
