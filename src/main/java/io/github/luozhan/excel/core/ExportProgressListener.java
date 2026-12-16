package io.github.luozhan.excel.core;

/**
 * 导出进度监听器。
 * <p>
 * 同步导出使用 {@link #NOOP}（不做任何事，零开销）；异步导出由任务状态实现，
 * 每批数据写入后刷新“已导出条数 / 导出总条数”。
 *
 * @author luozhan
 * @since 2026-12-04
 */
public interface ExportProgressListener {

    /**
     * 空实现：同步导出使用
     */
    ExportProgressListener NOOP = new ExportProgressListener() {
        @Override
        public void onTotal(long totalRows) {
        }

        @Override
        public void onWritten(long exportedRows, long totalRows) {
        }
    };

    /**
     * 导出总条数已确定。
     *
     * @param totalRows 总条数，未知时不会有回调
     */
    void onTotal(long totalRows);

    /**
     * 又写入了一批数据。
     *
     * @param exportedRows 累计已导出条数
     * @param totalRows    导出总条数，{@code <=0} 表示未知
     */
    void onWritten(long exportedRows, long totalRows);
}
