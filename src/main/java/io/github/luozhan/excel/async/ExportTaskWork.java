package io.github.luozhan.excel.async;

import io.github.luozhan.excel.core.ExportProgressListener;

import java.io.OutputStream;

/**
 * 异步导出任务的实际执行逻辑。
 * <p>
 * 由 {@code ExportExcelAspect} 提供实现：内部仍然复用原 Controller 方法分批查询，
 * 只是把结果写到任务文件而不是响应流。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@FunctionalInterface
public interface ExportTaskWork {

    /**
     * @param outputStream 任务文件的输出流，由组件负责创建与关闭
     * @param progress     进度监听器，每批数据写入后需回调
     */
    void run(OutputStream outputStream, ExportProgressListener progress) throws Throwable;
}
