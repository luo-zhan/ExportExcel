package io.github.luozhan.excel.core;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import javax.servlet.http.HttpServletRequest;

/**
 * Excel 导出上下文。
 * <p>
 * 承载「当前请求是否为 Excel 导出」这一个信息：状态存放于
 * {@link HttpServletRequest} 属性中，随请求自然销毁，无需显式清理
 * <p>
 *
 * @author luozhan
 * @since 2026-05-04
 */
public class ExcelContext {

    private static final String ATTR_KEY = ExcelContext.class.getName() + ".ACTIVE";

    /**
     * 标记当前请求为 Excel 导出请求。
     */
    public static void activate(HttpServletRequest request) {
        request.setAttribute(ATTR_KEY, Boolean.TRUE);
    }

    /**
     * 判断当前请求是否为 Excel 导出请求（显式传入 request，推荐方式）。
     */
    public static boolean isActive(HttpServletRequest request) {
        return request != null && Boolean.TRUE.equals(request.getAttribute(ATTR_KEY));
    }

    /**
     * 判断当前请求是否为 Excel 导出请求（无参重载，依赖 {@link RequestContextHolder}）。
     * <p>
     * 供无法直接拿到 request 的深层调用点使用；能显式传入 request 时应优先使用
     * {@link #isActive(HttpServletRequest)}。
     */
    public static boolean isActive() {
        RequestAttributes ra = RequestContextHolder.getRequestAttributes();
        return ra != null && Boolean.TRUE.equals(ra.getAttribute(ATTR_KEY, RequestAttributes.SCOPE_REQUEST));
    }
}
