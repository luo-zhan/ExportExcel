package io.github.luozhan.excel.core;

import lombok.AllArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import javax.servlet.http.HttpServletRequest;

/**
 * Excel导出HandlerMapping
 * <p>
 * 拦截所有以 /export 结尾的请求，重写路径后转发到原始接口
 * 优先级：小于requestMappingHandlerMapping，大于URLHandlerMapping（避免被url/*全匹配捕获）
 *
 * @author LuoZhan
 *
 */
@Order(Ordered.LOWEST_PRECEDENCE - 100)
@AllArgsConstructor
public class ExportHandlerMapping implements HandlerMapping {

    private static final String EXPORT_SUFFIX = "/export";

    private final RequestMappingHandlerMapping requestMappingHandlerMapping;

    @Override
    public HandlerExecutionChain getHandler(HttpServletRequest request) throws Exception {
        String requestUri = request.getRequestURI();
        String contextPath = request.getContextPath();
        // 去掉上下文路径，得到应用内路径
        String path = requestUri.substring(contextPath.length());
        // 不是 /export 结尾 → 跳过
        if (!path.endsWith(EXPORT_SUFFIX)) {
            return null;
        }
        // 原始接口路径（去掉 /export 后缀）
        String originalPath = path.substring(0, path.length() - EXPORT_SUFFIX.length());
        // 封装路径重写请求
        PathRewriteRequestWrapper wrappedRequest = new PathRewriteRequestWrapper(request, originalPath);
        // 继续丢给requestMappingHandlerMapping处理
        HandlerExecutionChain chain = requestMappingHandlerMapping.getHandler(wrappedRequest);
        if (chain == null) {
            return null;
        }
        Object handler = chain.getHandler();
        if (!(handler instanceof HandlerMethod)) {
            handler = wrappedRequest.getAttribute(BEST_MATCHING_HANDLER_ATTRIBUTE);
        }
        if (!(handler instanceof HandlerMethod)
                || !((HandlerMethod) handler).hasMethodAnnotation(ExportExcel.class)) {
            return null;
        }
        wrappedRequest.applyAttributes(request);
        ExcelContext.activate(request);
        return chain;
    }

}
