package io.github.luozhan.excel.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.luozhan.excel.ExportExcelProperties;
import io.github.luozhan.excel.async.AsyncExportAckContext;
import io.github.luozhan.excel.async.DetachedHttpServletResponse;
import io.github.luozhan.excel.async.ExportRequestSnapshot;
import io.github.luozhan.excel.async.ExportTaskInfo;
import io.github.luozhan.excel.async.ExportTaskOwnerResolver;
import io.github.luozhan.excel.async.ExportTaskService;
import io.github.luozhan.excel.cursor.CursorMetadata;
import io.github.luozhan.excel.cursor.CursorMetadataResolver;
import io.github.luozhan.excel.paramhandle.req.PageParamHandler;
import io.github.luozhan.excel.paramhandle.req.PageParamProxy;
import lombok.AllArgsConstructor;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.web.context.request.RequestAttributes;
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
import java.util.Objects;

@Aspect
@Order(1)
@Import(ExportExecution.class)
@AllArgsConstructor
public class ExportExcelAspect {

    private static final String FILE_NAME_KEYWORDS = "fileName";
    private static final DateTimeFormatter FILE_NAME_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private final ObjectProvider<PageParamHandler<?>> pageParamHandlers;
    private final ObjectProvider<ResponseBodyAdvice<?>> responseBodyAdvices;
    private final ObjectProvider<CursorMetadataResolver> cursorMetadataResolver;
    private final ObjectProvider<ObjectMapper> objectMappers;
    private final ObjectProvider<ExportTaskService> taskServices;
    private final ExportTaskOwnerResolver ownerResolver;
    private final ExportExcelProperties properties;
    private final ExportExecution execution;
    private final ThreadLocal<AsyncExportInvocation> replay = new ThreadLocal<>();

    @Around("@annotation(exportExcel)")
    public Object around(ProceedingJoinPoint point, ExportExcel exportExcel) throws Throwable {
        Method method = ((MethodSignature) point.getSignature()).getMethod();
        AsyncExportInvocation invocation = replay.get();
        if (invocation != null && invocation.matches(point.getThis(), method)) {
            replay.remove();
            return point.proceed();
        }

        ServletRequestAttributes attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attributes == null || !ExcelContext.isActive(attributes.getRequest())) {
            return point.proceed();
        }
        HttpServletRequest request = attributes.getRequest();
        HttpServletResponse response = Objects.requireNonNull(attributes.getResponse());
        String fileName = resolveFileName(request, exportExcel);
        if (isAsync(exportExcel)) {
            submitAsync(point, method, exportExcel, fileName, request, response);
        } else {
            execution.toResponse(plan(method, exportExcel, point.getArgs(), point::proceed, request, response),
                    response, fileName);
        }
        return null;
    }

    private void submitAsync(ProceedingJoinPoint point, Method method, ExportExcel annotation, String fileName,
                             HttpServletRequest request, HttpServletResponse response) throws IOException {
        ExportRequestSnapshot snapshot = ExportRequestSnapshot.capture(request);
        ExcelContext.activate(snapshot);
        DetachedHttpServletResponse detachedResponse = new DetachedHttpServletResponse();
        ObjectMapper mapper = objectMappers.getIfAvailable(ObjectMapper::new);
        AsyncExportInvocation invocation = AsyncExportInvocation.capture(point.getThis(), method, point.getArgs(),
                snapshot, detachedResponse, mapper);
        String owner = ownerResolver.resolve(request, true);
        if (owner == null || owner.trim().isEmpty()) {
            throw new IllegalStateException("无法确定异步导出任务的归属");
        }
        ExportExecution.Plan plan = plan(method, annotation, invocation.args(), () -> invoke(invocation),
                snapshot, detachedResponse);
        ExportTaskInfo task = taskServices.getObject().submit(snapshot.getContextPath(), fileName, owner,
                (stream, progress) -> {
                    RequestAttributes previous = RequestContextHolder.getRequestAttributes();
                    ServletRequestAttributes detached = new ServletRequestAttributes(snapshot, detachedResponse);
                    RequestContextHolder.setRequestAttributes(detached);
                    try {
                        execution.toFile(plan, stream, progress);
                    } finally {
                        try {
                            detached.requestCompleted();
                        } finally {
                            RequestContextHolder.setRequestAttributes(previous);
                        }
                    }
                });
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        AsyncExportAckContext.set(request, task);
    }

    private Object invoke(AsyncExportInvocation invocation) throws Throwable {
        AsyncExportInvocation previous = replay.get();
        replay.set(invocation);
        try {
            return invocation.invoke();
        } finally {
            if (previous == null) {
                replay.remove();
            } else {
                replay.set(previous);
            }
        }
    }

    private ExportExecution.Plan plan(Method method, ExportExcel annotation, Object[] args,
                                      ExportExecution.BatchQuery query, HttpServletRequest request,
                                      HttpServletResponse response) {
        MethodParameter returnType = new MethodParameter(method, -1);
        Class<?> voClass = getActualVoType(method);
        CursorMetadataResolver resolver = cursorMetadataResolver.getIfAvailable();
        CursorMetadata cursor = resolver == null ? null : resolver.resolve(voClass);
        return new ExportExecution.Plan(() -> applyResponseBodyAdvices(query.fetch(), returnType, request, response),
                voClass, findPageableParam(args), cursor, annotation.sheetName(), annotation.batchSize(), annotation.limit());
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

    @SuppressWarnings({"unchecked", "rawtypes"})
    private PageParamProxy<?> findPageableParam(Object[] args) {
        for (Object arg : args) {
            if (arg == null) {
                continue;
            }
            for (PageParamHandler<?> handler : pageParamHandlers) {
                if (handler.getSupportType().isInstance(arg)) {
                    return new PageParamProxy(arg, handler);
                }
            }
        }
        return null;
    }

    private static Class<?> getActualVoType(Method method) {
        ResolvableType returnType = ResolvableType.forMethodReturnType(method);
        while (returnType.hasGenerics()) {
            returnType = returnType.getGeneric(0);
        }
        Class<?> voClass = returnType.resolve();
        if (voClass == null) {
            throw new IllegalArgumentException("方法【" + method.getName() + "】返回类型解析失败，请使用具体泛型");
        }
        return voClass;
    }

    private static String resolveFileName(HttpServletRequest request, ExportExcel exportExcel) throws IOException {
        String fileName = request.getParameter(FILE_NAME_KEYWORDS);
        fileName = URLEncoder.encode(fileName != null ? fileName : exportExcel.fileName(), StandardCharsets.UTF_8.name());
        return fileName + "-" + LocalDateTime.now().format(FILE_NAME_TIME_FORMATTER);
    }

    private boolean isAsync(ExportExcel exportExcel) {
        switch (exportExcel.async()) {
            case ASYNC:
                return true;
            case SYNC:
                return false;
            default:
                return properties.isAsync();
        }
    }
}
