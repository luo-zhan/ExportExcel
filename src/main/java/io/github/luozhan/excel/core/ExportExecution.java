package io.github.luozhan.excel.core;

import io.github.luozhan.excel.cursor.CursorContext;
import io.github.luozhan.excel.cursor.CursorMetadata;
import io.github.luozhan.excel.cursor.CursorState;
import io.github.luozhan.excel.paramhandle.req.PageParamProxy;
import io.github.luozhan.excel.paramhandle.rsp.ExcelDataConverter;
import io.github.luozhan.excel.paramhandle.rsp.ExcelTotalAware;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.fesod.sheet.ExcelWriter;
import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.converters.Converter;
import org.apache.fesod.sheet.write.builder.ExcelWriterBuilder;
import org.apache.fesod.sheet.write.handler.CellWriteHandler;
import org.apache.fesod.sheet.write.metadata.WriteSheet;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.convert.support.GenericConversionService;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@Slf4j
final class ExportExecution {

    private final ObjectProvider<CellWriteHandler> cellWriteHandlers;
    private final ObjectProvider<Converter<?>> cellConverters;
    private final ObjectProvider<ExcelTotalAware> totalExtractors;
    private final GenericConversionService dataConverters = new GenericConversionService();

    ExportExecution(ObjectProvider<CellWriteHandler> cellWriteHandlers, ObjectProvider<Converter<?>> cellConverters,
                    ObjectProvider<ExcelTotalAware> totalExtractors, ObjectProvider<ExcelDataConverter<?>> converters) {
        this.cellWriteHandlers = cellWriteHandlers;
        this.cellConverters = cellConverters;
        this.totalExtractors = totalExtractors;
        converters.orderedStream().forEach(dataConverters::addConverter);
    }

    void toResponse(Plan plan, HttpServletResponse response, String fileName) throws Throwable {
        run(plan, new ResponseExportSink(response, fileName), ExportProgressListener.NOOP);
    }

    void toFile(Plan plan, OutputStream stream, ExportProgressListener listener) throws Throwable {
        run(plan, new FileExportSink(stream), listener);
    }

    private void run(Plan plan, ExportSink sink, ExportProgressListener listener) throws Throwable {
        ExecProgress progress = new ExecProgress(listener);
        CursorMetadata cursor = plan.cursor;
        if (cursor == null) {
            precheckData(plan, progress, sink.fileOutput());
            if (plan.page == null) {
                fullExport(plan, sink, progress);
            } else {
                pagedExport(plan, sink, progress);
            }
            return;
        }
        CursorContext.activate(cursor.dbColumns(), cursor.voFieldNames(), Math.addExact(plan.batchSize, 1),
                plan.voClass, cursor.entityClass());
        try {
            CursorState state = CursorContext.get();
            state.setValidationOnly(true);
            precheckData(plan, progress, sink.fileOutput());
            state.setValidationOnly(false);
            cursorExport(plan, sink, progress, state);
        } finally {
            CursorContext.clear();
        }
    }

    private void precheckData(Plan plan, ExecProgress progress, boolean async) throws Throwable {
        if (plan.page == null) {
            return;
        }
        plan.page.setPageParam(1, 1, async);
        requireData(fetchBatch(plan, progress));
        if (async && progress.total > 0) {
            checkMaxSize(progress.total, plan.maxSize);
        } else if (!async && plan.maxSize > 0 && plan.maxSize < Integer.MAX_VALUE) {
            plan.page.setPageParam((int) plan.maxSize + 1, 1);
            if (!fetchBatch(plan, progress).isEmpty()) {
                checkMaxSize(plan.maxSize + 1, plan.maxSize);
            }
        }
    }

    private void cursorExport(Plan plan, ExportSink sink, ExecProgress progress, CursorState state) throws Throwable {
        if (plan.page != null) {
            plan.page.setPageParam(1, -1);
        }
        state.setSqlRewritten(false);
        List<?> data = fetchBatch(plan, progress);
        requireData(data);
        Object[] lastIds = state.isSqlRewritten() ? checkCursorBatch(plan, data) : null;
        sink.prepare();
        try (ExcelWriter writer = newWriterBuilder(plan, sink).build()) {
            WriteSheet sheet = FesodSheet.writerSheet(plan.sheetName).build();
            try {
                while (!data.isEmpty()) {
                    checkInterrupted();
                    verifyCursorRewriteEffective(state);
                    int written = Math.min(data.size(), plan.batchSize);
                    checkMaxSize(progress.exported + written, plan.maxSize);
                    writer.write(data.subList(0, written), sheet);
                    progress.addWritten(written);
                    if (data.size() <= plan.batchSize) {
                        break;
                    }
                    CursorContext.updateLastIds(lastIds);
                    state.setSqlRewritten(false);
                    data = fetchBatch(plan, progress);
                    if (!data.isEmpty()) {
                        verifyCursorRewriteEffective(state);
                        lastIds = checkCursorBatch(plan, data);
                    }
                }
            } catch (Exception e) {
                sink.onError(writer, sheet, e);
            }
        }
    }

    private Object[] checkCursorBatch(Plan plan, List<?> data) {
        if (data.size() > (long) plan.batchSize + 1) {
            throw new IllegalStateException("游标查询返回的记录数超过分批上限");
        }
        Object[] previous = null;
        Object[] lastWritten = null;
        for (int i = 0; i < data.size(); i++) {
            Object[] current = plan.cursor.extractLastIds(data.get(i));
            for (int j = 0; j < current.length; j++) {
                if (current[j] == null && (current.length != 2 || j != 1)) {
                    throw new IllegalArgumentException("游标字段 " + plan.cursor.dbColumns()[j] + " 不允许为 null");
                }
            }
            if (Arrays.deepEquals(previous, current)) {
                throw new IllegalArgumentException("完整游标必须唯一，查询返回了重复的游标值");
            }
            if (i < plan.batchSize) {
                lastWritten = current;
            }
            previous = current;
        }
        return lastWritten;
    }

    private void verifyCursorRewriteEffective(CursorState state) {
        if (state.isSqlRewritten()) {
            return;
        }
        String message = "游标分页未生效：本批次查询 SQL 未被改写，已终止导出。";
        if (!state.getSkippedResultTypes().isEmpty()) {
            message += "请通过 @CursorEntity 指定 Mapper 实际返回类型：" + state.getSkippedResultTypes();
        } else {
            message += "请确认 CursorPaginationInterceptor 已注册到执行该查询的 SqlSessionFactory。";
        }
        throw new IllegalStateException(message);
    }

    private void pagedExport(Plan plan, ExportSink sink, ExecProgress progress) throws Throwable {
        sink.prepare();
        try (ExcelWriter writer = newWriterBuilder(plan, sink).build()) {
            WriteSheet sheet = FesodSheet.writerSheet(plan.sheetName).build();
            try {
                for (int page = 1; ; page++) {
                    checkInterrupted();
                    plan.page.setPageParam(page, plan.batchSize);
                    List<?> data = fetchBatch(plan, progress);
                    if (data.isEmpty()) {
                        break;
                    }
                    checkMaxSize(progress.exported + data.size(), plan.maxSize);
                    writer.write(data, sheet);
                    progress.addWritten(data.size());
                    if (data.size() < plan.batchSize) {
                        break;
                    }
                }
            } catch (Exception e) {
                sink.onError(writer, sheet, e);
            }
        }
    }

    private void fullExport(Plan plan, ExportSink sink, ExecProgress progress) throws Throwable {
        List<?> data = fetchBatch(plan, progress);
        requireData(data);
        checkMaxSize(data.size(), plan.maxSize);
        progress.totalIfAbsent(data.size());
        sink.prepare();
        if (!sink.fileOutput()) {
            newWriterBuilder(plan, sink).sheet(plan.sheetName).doWrite(data);
            progress.addWritten(data.size());
            return;
        }
        try (ExcelWriter writer = newWriterBuilder(plan, sink).build()) {
            WriteSheet sheet = FesodSheet.writerSheet(plan.sheetName).build();
            for (int i = 0; i < data.size(); i += plan.batchSize) {
                checkInterrupted();
                List<?> chunk = data.subList(i, Math.min(i + plan.batchSize, data.size()));
                writer.write(chunk, sheet);
                progress.addWritten(chunk.size());
            }
        }
    }

    private List<?> fetchBatch(Plan plan, ExecProgress progress) throws Throwable {
        Object result = plan.query.fetch();
        if (result == null) {
            return Collections.emptyList();
        }
        if (progress.total <= 0) {
            progress.totalIfAbsent(resolveTotal(result, plan.page));
        }
        if (result instanceof List) {
            return (List<?>) result;
        }
        if (!dataConverters.canConvert(result.getClass(), List.class)) {
            throw new IllegalArgumentException("不支持的返回类型: " + result.getClass().getName()
                    + "，请实现 ExcelDataConverter 并注册为 Spring Bean");
        }
        List<?> data = dataConverters.convert(result, List.class);
        return data == null ? Collections.emptyList() : data;
    }

    private long resolveTotal(Object result, PageParamProxy<?> page) {
        if (page != null) {
            try {
                long total = page.getTotal();
                if (total > 0) {
                    return total;
                }
            } catch (RuntimeException e) {
                log.debug("读取分页入参总数失败，改从返回结果获取：{}", e.getMessage());
            }
        }
        for (ExcelTotalAware extractor : totalExtractors) {
            long total = extractor.total(result);
            if (total > 0) {
                return total;
            }
        }
        return -1;
    }

    private ExcelWriterBuilder newWriterBuilder(Plan plan, ExportSink sink) throws IOException {
        ExcelWriterBuilder builder = FesodSheet.write(sink.stream(), plan.voClass).autoCloseStream(!sink.fileOutput());
        cellWriteHandlers.orderedStream().forEach(builder::registerWriteHandler);
        cellConverters.orderedStream().forEach(builder::registerConverter);
        return builder;
    }

    private static void requireData(List<?> data) {
        if (data.isEmpty()) {
            throw new IllegalArgumentException("未查询到任何数据，请调整查询条件后重试");
        }
    }

    private static void checkMaxSize(long count, long limit) {
        if (limit > 0 && count > limit) {
            throw new IllegalArgumentException("导出数据量超过限制，最大允许" + limit + "条");
        }
    }

    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new IllegalStateException("导出任务已被中断");
        }
    }

    @FunctionalInterface
    interface BatchQuery {
        Object fetch() throws Throwable;
    }

    @AllArgsConstructor
    static final class Plan {
        private final BatchQuery query;
        private final Class<?> voClass;
        private final PageParamProxy<?> page;
        private final CursorMetadata cursor;
        private final String sheetName;
        private final int batchSize;
        private final long maxSize;
    }

    private static final class ExecProgress {
        private final ExportProgressListener listener;
        private long total = -1;
        private long exported;

        private ExecProgress(ExportProgressListener listener) {
            this.listener = listener;
        }

        private void totalIfAbsent(long value) {
            if (total <= 0 && value > 0) {
                total = value;
                listener.onTotal(value);
            }
        }

        private void addWritten(long count) {
            exported += count;
            listener.onWritten(exported, total);
        }
    }

    private interface ExportSink {
        void prepare() throws IOException;
        OutputStream stream() throws IOException;
        boolean fileOutput();
        void onError(ExcelWriter writer, WriteSheet sheet, Exception cause) throws Exception;
    }

    @AllArgsConstructor
    private static final class ResponseExportSink implements ExportSink {
        private final HttpServletResponse response;
        private final String fileName;

        @Override
        public void prepare() throws IOException {
            response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setHeader("Content-disposition", "attachment;filename=" + fileName + ".xlsx");
            response.flushBuffer();
        }

        @Override
        public OutputStream stream() throws IOException {
            return response.getOutputStream();
        }

        @Override
        public boolean fileOutput() {
            return false;
        }

        @Override
        public void onError(ExcelWriter writer, WriteSheet sheet, Exception cause) {
            log.warn("分批导出时发生异常", cause);
            writer.write(Collections.singleton(Collections.singleton(
                    cause.getMessage() + "，已终止下载，该数据不完整！")), sheet);
        }
    }

    @AllArgsConstructor
    private static final class FileExportSink implements ExportSink {
        private final OutputStream stream;

        @Override
        public void prepare() {
        }

        @Override
        public OutputStream stream() {
            return stream;
        }

        @Override
        public boolean fileOutput() {
            return true;
        }

        @Override
        public void onError(ExcelWriter writer, WriteSheet sheet, Exception cause) throws Exception {
            throw cause;
        }
    }
}
