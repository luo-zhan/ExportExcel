package io.github.luozhan.excel.core;

import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.servlet.HandlerExecutionChain;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/**
 * Excel导出HandlerMapping
 * <p>
 * 拦截所有以 /export 结尾的请求，重写路径后转发到原始接口
 * 优先级：小于requestMappingHandlerMapping，大于URLHandlerMapping（避免被url/*全匹配捕获）
 *
 * @author LuoZhan
 *
 */
@Slf4j
@Order(Ordered.LOWEST_PRECEDENCE - 100)
@AllArgsConstructor
public class ExportHandlerMapping implements HandlerMapping {

    private static final String EXPORT_SUFFIX = "/export";

    private final RequestMappingHandlerMapping requestMappingHandlerMapping;

    public static final HandlerInterceptor EXCEL_CONTEXT_INTERCEPTOR = new HandlerInterceptor() {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            // 激活导出，后续AOP通过这个状态判断
            ExcelContext.active();
            return true;
        }

        @Override
        public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
            ExcelContext.clear();
        }
    };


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
            log.error("原始接口 {} 不存在，跳过导出处理，请求url：{}", originalPath, request.getRequestURL());
            return null;
        }
        log.info("📤 导出请求转发成功：{} → 映射到原生接口 {}", path, originalPath);
        // 添加拦截器，保证导出完成后清空状态
        chain.addInterceptor(EXCEL_CONTEXT_INTERCEPTOR);
        return chain;
    }

}