package io.github.luozhan.excel.core;

import io.github.luozhan.excel.converter.CsvConverterAdapter;
import io.github.luozhan.excel.cursor.*;
import io.github.luozhan.excel.paramhandle.req.PageParamHandler;
import io.github.luozhan.excel.paramhandle.req.PageParamProxy;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.codec.CharEncoding;
import org.apache.fesod.sheet.ExcelWriter;
import org.apache.fesod.sheet.FesodSheet;
import org.apache.fesod.sheet.converters.Converter;
import org.apache.fesod.sheet.write.builder.ExcelWriterBuilder;
import org.apache.fesod.sheet.write.handler.CellWriteHandler;
import org.apache.fesod.sheet.write.metadata.WriteSheet;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.http.HttpMessageConverters;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.ConversionService;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.lang.NonNull;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Excel导出AOP
 *
 * @author luozhan
 * @since 2026-05-04
 */
@Aspect
@Order(1)
@Slf4j
@AllArgsConstructor
public class ExportExcelAspect {

    private static final String FILE_NAME_KEYWORDS = "fileName";

    /**
     * 文件名时间戳格式：年月日时分秒毫秒
     */
    private static final DateTimeFormatter FILE_NAME_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private ConversionService mvcConversionService;

    private ObjectProvider<PageParamHandler<?>> pageParamHandlers;

    private ObjectProvider<Converter<?>> converterProvider;
    /**
     * 注入所有的 ResponseBodyAdvice，Spring 会自动按 @Order 排序
     */
    private ObjectProvider<ResponseBodyAdvice<?>> responseBodyAdvices;

    /**
     * 注入消息转换器，用于模拟 Spring MVC 的 MediaType 选择逻辑
     */
    private HttpMessageConverters messageConverters;

    /**
     * 游标分页拦截器（可选，仅当 MyBatis 在 classpath 时存在）
     */
    private ObjectProvider<CursorPaginationInterceptor> cursorInterceptorProvider;

    private ObjectProvider<CellWriteHandler> cellWriteHandlers;
    /**
     * 游标元数据解析器：扫描 VO 上 @CursorField/@CursorEntity 并缓存
     */
    private CursorMetadataResolver cursorMetadataResolver;


    @Around("@annotation(exportExcel)")
    public Object around(ProceedingJoinPoint point, ExportExcel exportExcel) throws Throwable {
        ServletRequestAttributes attributes = (ServletRequestAttributes) Objects.requireNonNull(RequestContextHolder.getRequestAttributes());
        HttpServletRequest request = attributes.getRequest();
        HttpServletResponse response = Objects.requireNonNull(attributes.getResponse());
        if (!ExcelContext.isActive(request)) {
            // 非导出请求，放行
            return point.proceed();
        }
        Method method = ((MethodSignature) point.getSignature()).getMethod();
        // 文件名，优先请求参数，其次使用注解配置
        String fileName = request.getParameter(FILE_NAME_KEYWORDS);
        fileName = URLEncoder.encode(fileName != null ? fileName : exportExcel.fileName(), StandardCharsets.UTF_8.name());
        // 文件名时间戳
        fileName = fileName + "-" + LocalDateTime.now().format(FILE_NAME_TIME_FORMATTER);
        String sheetName = exportExcel.sheetName();

        Class<?> voClass = getActualVoType(method);
        int batchSize = exportExcel.batchSize();
        long maxSize = exportExcel.limit();
        ExportType exportType = exportExcel.type();
        CursorMetadata cursorMetadata = cursorMetadataResolver.resolve(voClass);
        boolean useCursor = cursorMetadata != null;
        if (useCursor && cursorInterceptorProvider.getIfAvailable() == null) {
            // 游标分页模式：VO中配置了@CursorClass、@CursorField 且 CursorPaginationInterceptor 已注册时启用
            log.warn("当前环境未使用mybatis，CursorPaginationInterceptor未生效, 无法开启游标分页导出，已降级为传统分页导出！");
            useCursor = false;
        }
        PageParamProxy<?> pageParamProxy = findPageableParam(point.getArgs());
        boolean isPageQuery = pageParamProxy != null;
        log.info("进行导出，文件名：{}，导出格式：{}，是否分页查询：{}，是否使用游标分页：{}", fileName, exportType, isPageQuery, useCursor);
        MethodParameter returnType = new MethodParameter(method, -1);
        if (isPageQuery) {
            // 导出前预检：无数据或总条数超限时直接抛异常，不生成文件
            precheckData(point, pageParamProxy, maxSize, returnType, request, response);
        }
        if (useCursor) {
            // 1、游标分页：将 pageSize 设为 -1，使 MyBatis-Plus 分页拦截器跳过
            if (isPageQuery) {
                pageParamProxy.setPageParam(1, -1);
            }
            cursorBatchWrite(point, batchSize, maxSize, voClass, cursorMetadata, fileName, sheetName, exportType, request, response, returnType);
        } else if (isPageQuery) {
            // 2、传统分页
            setDownloadResponse(response, fileName, exportType);
            response.flushBuffer(); // 先把 header 发出
            batchWrite(point, pageParamProxy, batchSize, maxSize, voClass, sheetName, exportType, request, response, returnType);
        } else {
            // 3、一次性全量导出
            log.debug("进行一次性全量导出");
            fullWrite(point, voClass, maxSize, fileName, sheetName, exportType, request, response, returnType);
        }
        return null;

    }

    /**
     * 导出前预检（两次均为 LIMIT 1 的轻量查询，发生在写出任何响应内容之前，超限/无数据时不生成文件）：
     * <p>1、查询第 1 条记录，不存在则说明无数据可导出，直接抛异常；
     * <p>2、查询第 maxSize+1 条记录（LIMIT maxSize, 1），存在则说明总条数超限，直接抛异常。
     */
    private void precheckData(ProceedingJoinPoint point,
                              PageParamProxy<?> pageParamProxy,
                              long maxSize,
                              MethodParameter returnType,
                              HttpServletRequest request,
                              HttpServletResponse response) throws Throwable {
        pageParamProxy.setPageParam(1, 1);
        if (fetchBatch(point, returnType, request, response).isEmpty()) {
            throw new IllegalArgumentException("未查询到任何数据，请调整查询条件后重试");
        }
        if (maxSize <= 0 || maxSize >= Integer.MAX_VALUE) {
            return;
        }
        pageParamProxy.setPageParam((int) maxSize + 1, 1);
        List<?> data = fetchBatch(point, returnType, request, response);
        if (!data.isEmpty()) {
            throw new IllegalArgumentException("导出数据量超过限制，最大允许" + maxSize + "条，请缩小查询范围后重试");
        }
    }

    /**
     * 游标分页：通过 ThreadLocal 把游标状态传给 MyBatis 拦截器，对用户业务代码完全无感知。
     * 多字段复合游标时由 {@link CursorMetadata#extractLastIds(Object)} 按顺序提取各列的 lastId。
     * <p>
     * 首批查询发生在写出响应头之前：无数据时直接抛异常，不生成文件。
     */
    private void cursorBatchWrite(ProceedingJoinPoint point,
                                  int batchSize, long maxSize,
                                  Class<?> voClass,
                                  CursorMetadata metadata,
                                  String fileName,
                                  String sheetName,
                                  ExportType exportType,
                                  HttpServletRequest request,
                                  HttpServletResponse response,
                                  MethodParameter returnType) throws Throwable {
        CursorContext.activate(metadata.dbColumns(), metadata.voFieldNames(), batchSize,
                voClass, metadata.entityClass());
        try {
            // 首批查询提前到响应头写出之前，无数据时直接抛异常，不生成文件
            CursorState state = CursorContext.get();
            state.setSqlRewritten(false);
            List<?> data = fetchBatch(point, returnType, request, response);
            if (data.isEmpty()) {
                throw new IllegalArgumentException("未查询到任何数据，请调整查询条件后重试");
            }
            setDownloadResponse(response, fileName, exportType);
            response.flushBuffer(); // 先把 header 发出
            try (ExcelWriter excelWriter = newExcelWriter(voClass, response, exportType)) {
                WriteSheet writeSheet = FesodSheet.writerSheet(sheetName).build();
                long totalCount = 0;
                try {
                    while (true) {
                        // 防护：目标 SQL 未被改写（无 LIMIT 全量查询）时立即终止，避免同一条全量 SQL 被无限循环执行
                        verifyCursorRewriteEffective(state);
                        totalCount += data.size();
                        checkMaxSize(totalCount, maxSize);
                        excelWriter.write(data, writeSheet);
                        flushIfStreaming(response, exportType);
                        if (data.size() < batchSize) {
                            break;
                        }
                        Object[] lastIds = metadata.extractLastIdsFromBatch(data, state.getStartIndex());
                        CursorContext.updateLastIds(lastIds);
                        if (log.isDebugEnabled()) {
                            log.debug("游标分页导出进度：已写入{}条，当前lastIds={}", totalCount, Arrays.toString(CursorContext.get().getLastIds()));
                        }
                        // 每批查询前重置改写标记，查询后据此校验游标分页真实生效
                        state.setSqlRewritten(false);
                        data = fetchBatch(point, returnType, request, response);
                        if (data.isEmpty()) {
                            break;
                        }
                    }
                    log.info("游标分页导出完成，总数据量：{}条", totalCount);
                } catch (Exception e) {
                    writeAbortedTip(excelWriter, writeSheet, e);
                }
            }
        } finally {
            CursorContext.clear();
        }
    }

    /**
     * 校验本批次目标 SQL 确实被游标拦截器改写过（已追加 LIMIT）。
     * <p>
     * 未改写意味着刚才执行的是无 LIMIT 的全量查询，若继续循环会反复执行同一条全量 SQL，
     * 必须快速失败并给出可行的排查指引。典型误配：VO 与 Mapper 返回实体不一致但 @CursorEntity 未配置。
     */
    private void verifyCursorRewriteEffective(CursorState state) {
        if (state.isSqlRewritten()) {
            return;
        }
        StringBuilder msg = new StringBuilder("游标分页未生效：本批次查询 SQL 未被改写（无 LIMIT 全量查询），已终止导出。");
        if (!state.getSkippedResultTypes().isEmpty()) {
            msg.append("拦截到的 Mapper 返回类型 ").append(state.getSkippedResultTypes())
                    .append(" 与导出 VO[").append(state.getVoClass().getName())
                    .append("]、@CursorEntity[").append(state.getEntityClass() == null || state.getEntityClass() == Void.class ? "未配置" : state.getEntityClass().getName())
                    .append("]均不匹配，请在 VO 上通过 @CursorEntity 指定 Mapper 实际返回的实体类型。");
        } else {
            msg.append("拦截器未命中任何查询，请检查：1) CursorPaginationInterceptor 是否已注册到执行该 SQL 的 SqlSessionFactory（多数据源/手动构建时易遗漏）；")
                    .append("2) 查询是否在异步线程执行导致 ThreadLocal 上下文失效；")
                    .append("3) SQL 是否为 UNION 等无法改写的结构或解析失败（见 WARN 日志）。");
        }
        log.error(msg.toString());
        throw new IllegalStateException(msg.toString());
    }

    /**
     * 传统偏移量分页：循环调用接口，每次以 pageNum + batchSize 翻页。
     */
    private void batchWrite(ProceedingJoinPoint point,
                            PageParamProxy<?> pageParamProxy,
                            int batchSize, long maxSize,
                            Class<?> voClass,
                            String sheetName,
                            ExportType exportType,
                            HttpServletRequest request,
                            HttpServletResponse response,
                            MethodParameter returnType) throws Throwable {
        try (ExcelWriter excelWriter = newExcelWriter(voClass, response, exportType)) {
            WriteSheet writeSheet = FesodSheet.writerSheet(sheetName).build();
            int pageNum = 1;
            long totalCount = 0;
            try {
                while (true) {
                    pageParamProxy.setPageParam(pageNum, batchSize);
                    List<?> data = fetchBatch(point, returnType, request, response);
                    if (data.isEmpty()) {
                        break;
                    }
                    totalCount += data.size();
                    checkMaxSize(totalCount, maxSize);
                    excelWriter.write(data, writeSheet);
                    flushIfStreaming(response, exportType);
                    if (data.size() < batchSize) {
                        break;
                    }
                    pageNum++;
                }
            } catch (Exception e) {
                writeAbortedTip(excelWriter, writeSheet, e);
            }
        }
    }

    /**
     * 全量查询，一次性写入。
     */
    private void fullWrite(ProceedingJoinPoint point,
                           Class<?> voClass,
                           long maxSize,
                           String fileName,
                           String sheetName,
                           ExportType exportType,
                           HttpServletRequest request,
                           HttpServletResponse response,
                           MethodParameter returnType) throws Throwable {
        List<?> data = fetchBatch(point, returnType, request, response);
        log.info("全量查询数据一次性写入{}，数据量：{}条", exportType, data.size());
        // 先校验再设置响应头，无数据或超限直接抛异常，不生成文件
        if (data.isEmpty()) {
            throw new IllegalArgumentException("未查询到任何数据，请调整查询条件后重试");
        }
        checkMaxSize(data.size(), maxSize);
        setDownloadResponse(response, fileName, exportType);
        newWriterBuilder(voClass, response, exportType).sheet(sheetName).doWrite(data);
    }

    /**
     * 执行一次目标方法 + 应用ResponseBodyAdvice + 抽取List数据
     */
    private List<?> fetchBatch(ProceedingJoinPoint point,
                               MethodParameter returnType,
                               HttpServletRequest request,
                               HttpServletResponse response) throws Throwable {
        Object result = point.proceed();
        result = applyResponseBodyAdvices(result, returnType, request, response);
        return extractData(result);
    }

    /**
     * 构造一个支持自适应列宽 + 用户自定义转换器的 ExcelWriter。
     */
    private ExcelWriter newExcelWriter(Class<?> voClass, HttpServletResponse response, ExportType exportType) throws IOException {
        return newWriterBuilder(voClass, response, exportType).build();
    }

    /**
     * 构造导出 Writer 的 Builder：注入自定义处理器/转换器，并按导出格式配置。
     * <p>
     * CSV 格式下 Fesod 每积累 100 行即写出到响应流，实现边查边写的真流式传输；
     * 附带 UTF-8 BOM，保证 Excel 直接打开中文不乱码。
     */
    private ExcelWriterBuilder newWriterBuilder(Class<?> voClass, HttpServletResponse response, ExportType exportType) throws IOException {
        ExcelWriterBuilder builder = FesodSheet.write(response.getOutputStream(), voClass);
        if (exportType == ExportType.CSV) {
            builder.excelType(exportType.getExcelType()).charset(StandardCharsets.UTF_8).withBom(true);
        }
        // 注入自定义单元格写处理器
        cellWriteHandlers.orderedStream().forEach(builder::registerWriteHandler);
        // 注入自定义数据转换器；CSV 下 Fesod 强制以 (JavaType, STRING) 为 key 查找转换器，
        // 需通过适配器重写注册 key，否则自定义转换器（如 Boolean->是/否）会被内置 String 转换器取代
        if (exportType == ExportType.CSV) {
            converterProvider.orderedStream().forEach(converter -> builder.registerConverter(new CsvConverterAdapter<>(converter)));
        } else {
            converterProvider.orderedStream().forEach(builder::registerConverter);
        }
        return builder;
    }

    /**
     * CSV 流式导出时每批写完后把已缓冲字节推送给客户端，保持连接活跃，避免网关空闲超时(504)。
     * <p>
     * xlsx 为 zip 格式，字节只在 writer 关闭时写出，中途 flush 无意义，故仅 CSV 生效。
     */
    private static void flushIfStreaming(HttpServletResponse response, ExportType exportType) throws IOException {
        if (exportType == ExportType.CSV) {
            response.flushBuffer();
        }
    }

    /**
     * 文件已经开始下载、无法撤回时，把错误信息写到当前 Sheet。
     */
    private void writeAbortedTip(ExcelWriter excelWriter, WriteSheet writeSheet, Exception e) {
        log.warn("分批导出时发生异常", e);
        excelWriter.write(Collections.singleton(Collections.singleton("⚠️" + e.getMessage() + "，已终止下载，该数据不完整！")), writeSheet);
    }

    /**
     * 手动按 @Order 顺序执行所有匹配的 ResponseBodyAdvice。
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Object applyResponseBodyAdvices(Object body, MethodParameter returnType, HttpServletRequest request, HttpServletResponse response) {
        ServerHttpRequest serverRequest = new ServletServerHttpRequest(request);
        ServerHttpResponse serverResponse = new ServletServerHttpResponse(response);
        for (ResponseBodyAdvice advice : responseBodyAdvices) {
            if (advice.supports(returnType, MappingJackson2HttpMessageConverter.class)) {
                body = advice.beforeBodyWrite(body, returnType, MediaType.APPLICATION_JSON, MappingJackson2HttpMessageConverter.class, serverRequest, serverResponse);
            }
        }
        return body;
    }

    private static Class<?> getActualVoType(Method method) {
        ResolvableType returnType = ResolvableType.forMethodReturnType(method);
        // 递归解析：一直取第一个泛型参数，直到拿到最终的非泛型 Class
        while (returnType.hasGenerics()) {
            returnType = returnType.getGeneric(0);
        }
        Class<?> voClass = returnType.resolve();
        if (voClass == null) {
            throw new IllegalArgumentException("方法【" + method.getName() + "】返回类型解析失败，请使用具体泛型");
        }
        return voClass;
    }

    private static void setDownloadResponse(HttpServletResponse response, String fileName, ExportType exportType) {
        response.setContentType(exportType.getContentType());
        response.setCharacterEncoding(CharEncoding.UTF_8);
        response.setHeader("Content-disposition", "attachment;filename=" + fileName + exportType.getSuffix());
    }

    private void checkMaxSize(long currentSize, long maxSize) {
        if (maxSize > 0 && currentSize > maxSize) {
            throw new IllegalArgumentException("导出数据量超过限制，最大允许" + maxSize + "条");
        }
    }

    /**
     * 解析分页类参数
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private PageParamProxy<?> findPageableParam(@NonNull Object[] args) {
        for (Object arg : args) {
            if (arg == null) {
                continue;
            }
            for (PageParamHandler<?> pageParamHandler : pageParamHandlers) {
                if (pageParamHandler.getSupportType().isAssignableFrom(arg.getClass())) {
                    log.info("根据参数{}找到处理器{}", arg.getClass().getSimpleName(), pageParamHandler.getClass().getSimpleName());
                    return new PageParamProxy(arg, pageParamHandler);
                }
            }
        }
        if (args.length != 0) {
            log.info("注意，未找到分页入参，将查询全量数据");
        }
        return null;
    }

    /**
     * 提取数据
     */
    private List<?> extractData(Object result) {
        if (result instanceof List) {
            return (List<?>) result;
        }
        Class<?> resultClass = result.getClass();
        if (mvcConversionService != null && mvcConversionService.canConvert(resultClass, List.class)) {
            List<?> convert = mvcConversionService.convert(result, List.class);
            if (convert != null && !convert.isEmpty() && convert.get(0).getClass().equals(resultClass)) {
                // 走的是 spring 官方的 ObjectToCollectionConvert，没有自定义的转换器，报错
                throw new IllegalArgumentException("不支持的返回类型: " + resultClass.getName() + "，请自定义转换器实现ExcelDataConverter接口，并注入spring容器");
            }
            return convert;
        }
        throw new IllegalArgumentException("不支持的返回类型: " + resultClass.getName() + "，请自定义转换器实现ExcelDataConverter接口，并注入spring容器");
    }
}
