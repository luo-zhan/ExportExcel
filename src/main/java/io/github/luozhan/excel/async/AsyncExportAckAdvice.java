package io.github.luozhan.excel.async;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;

/**
 * 异步导出任务信息的响应体写入器。
 * <p>
 * 导出方法声明的返回类型是业务 VO，切面返回 null 时 Spring MVC 仍会执行
 * {@link ResponseBodyAdvice} 链；本 advice 以最低优先级排在所有业务 advice 之后，
 * 把响应体替换为任务信息 JSON（{@code {"taskId":"xxx",...}}），避免被统一响应包装器干扰。
 *
 * @author luozhan
 * @since 2026-12-04
 */
@ControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class AsyncExportAckAdvice implements ResponseBodyAdvice<Object> {

    private final ObjectProvider<ObjectMapper> objectMapperProvider;

    public AsyncExportAckAdvice(ObjectProvider<ObjectMapper> objectMapperProvider) {
        this.objectMapperProvider = objectMapperProvider;
    }

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return hasPendingAck();
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType selectedContentType,
                                  Class<? extends HttpMessageConverter<?>> selectedConverterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        HttpServletRequest servletRequest = servletRequestOf(request);
        ExportTaskInfo taskInfo = AsyncExportAckContext.get(servletRequest);
        if (taskInfo == null) {
            return body;
        }
        AsyncExportAckContext.clear(servletRequest);
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable();
        if (objectMapper == null) {
            objectMapper = new ObjectMapper();
        }
        try {
            objectMapper.writeValue(response.getBody(), taskInfo);
        } catch (IOException e) {
            throw new IllegalStateException("异步导出任务信息序列化失败", e);
        }
        // 返回 null 让框架不再写任何内容，避免与统一响应包装器产生二次输出
        return null;
    }

    private static boolean hasPendingAck() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (attributes instanceof ServletRequestAttributes) {
            HttpServletRequest request = ((ServletRequestAttributes) attributes).getRequest();
            return AsyncExportAckContext.get(request) != null;
        }
        return false;
    }

    private static HttpServletRequest servletRequestOf(ServerHttpRequest request) {
        return request instanceof ServletServerHttpRequest
                ? ((ServletServerHttpRequest) request).getServletRequest() : null;
    }
}
