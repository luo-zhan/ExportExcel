package io.github.luozhan.excel.async;

import javax.servlet.http.HttpServletRequest;

/**
 * 异步导出任务信息在请求属性中的暂存点。
 * <p>
 * 导出方法声明的返回类型是业务 VO，无法直接返回任务信息；
 * 切面先把任务信息挂在当前请求上，再由 {@link AsyncExportAckAdvice}
 * 在 Spring MVC 写出响应体的最后一步替换为任务信息 JSON。
 *
 * @author luozhan
 * @since 2026-12-04
 */
public final class AsyncExportAckContext {

    private static final String ATTR_KEY = AsyncExportAckContext.class.getName() + ".TASK_INFO";

    private AsyncExportAckContext() {
    }

    public static void set(HttpServletRequest request, ExportTaskInfo taskInfo) {
        request.setAttribute(ATTR_KEY, taskInfo);
    }

    public static ExportTaskInfo get(HttpServletRequest request) {
        Object value = request == null ? null : request.getAttribute(ATTR_KEY);
        return value instanceof ExportTaskInfo ? (ExportTaskInfo) value : null;
    }

    public static void clear(HttpServletRequest request) {
        if (request != null) {
            request.removeAttribute(ATTR_KEY);
        }
    }
}
