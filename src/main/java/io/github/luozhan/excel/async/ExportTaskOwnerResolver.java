package io.github.luozhan.excel.async;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.security.Principal;

/**
 * 解析异步导出的任务归属。默认优先使用 Servlet 登录身份，匿名请求使用会话。
 */
public class ExportTaskOwnerResolver {

    /**
     * @param submitting 仅在提交匿名任务时允许创建会话
     * @return 用于比较归属的内部标识；无法识别时返回 {@code null}
     */
    public String resolve(HttpServletRequest request, boolean submitting) {
        Principal principal = request.getUserPrincipal();
        if (principal != null) {
            String name = principal.getName();
            return name == null || name.isEmpty() ? null : "principal:" + name;
        }
        HttpSession session = request.getSession(submitting);
        return session == null ? null : "session:" + session.getId();
    }
}
