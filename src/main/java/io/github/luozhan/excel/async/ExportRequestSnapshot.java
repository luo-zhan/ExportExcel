package io.github.luozhan.excel.async;

import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.HandlerMapping;

import javax.servlet.AsyncContext;
import javax.servlet.DispatcherType;
import javax.servlet.ReadListener;
import javax.servlet.RequestDispatcher;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.ServletInputStream;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.servlet.http.HttpUpgradeHandler;
import javax.servlet.http.Part;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.security.Principal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 与 Servlet 容器解绑的异步导出请求快照，不委托给原请求。
 * <p>
 * 保留 Servlet 已解析的参数，快照的输入流为空。
 * 原请求属性中只保留安全标量和 MVC 路径变量；快照上的属性修改不会影响原请求。
 * 认证信息只保留身份名称等元信息，不重放角色检查或会话访问。请求头按原值保留，可能包含敏感信息。
 *
 * @author luozhan
 * @since 2026-12-04
 */
public final class ExportRequestSnapshot implements HttpServletRequest {

    private final Map<String, String[]> parameters;
    private final HttpHeaders headers;
    private final Map<String, Object> attributes;
    private final String method;
    private final String requestUri;
    private final String requestUrl;
    private final String contextPath;
    private final String servletPath;
    private final String pathInfo;
    private final String queryString;
    private final String contentType;
    private final String characterEncoding;
    private final String protocol;
    private final String scheme;
    private final boolean secure;
    private final String serverName;
    private final int serverPort;
    private final String remoteAddr;
    private final String remoteHost;
    private final int remotePort;
    private final String localAddr;
    private final String localName;
    private final int localPort;
    private final Locale locale;
    private final List<Locale> locales;
    private final DispatcherType dispatcherType;
    private final String authType;
    private final String remoteUser;
    private final Principal principal;

    private ExportRequestSnapshot(HttpServletRequest request) {
        this.method = request.getMethod();
        this.requestUri = request.getRequestURI();
        this.requestUrl = request.getRequestURL().toString();
        this.contextPath = request.getContextPath();
        this.servletPath = request.getServletPath();
        this.pathInfo = request.getPathInfo();
        this.queryString = request.getQueryString();
        this.contentType = request.getContentType();
        this.characterEncoding = request.getCharacterEncoding();
        this.protocol = request.getProtocol();
        this.scheme = request.getScheme();
        this.secure = request.isSecure();
        this.serverName = request.getServerName();
        this.serverPort = request.getServerPort();
        this.remoteAddr = request.getRemoteAddr();
        this.remoteHost = request.getRemoteHost();
        this.remotePort = request.getRemotePort();
        this.localAddr = request.getLocalAddr();
        this.localName = request.getLocalName();
        this.localPort = request.getLocalPort();
        this.locale = request.getLocale();
        this.locales = Collections.list(request.getLocales());
        this.dispatcherType = request.getDispatcherType();
        this.authType = request.getAuthType();
        this.remoteUser = request.getRemoteUser();
        Principal sourcePrincipal = request.getUserPrincipal();
        if (sourcePrincipal == null) {
            this.principal = null;
        } else {
            String principalName = sourcePrincipal.getName();
            this.principal = () -> principalName;
        }
        this.parameters = copyParameters(request.getParameterMap());
        this.headers = copyHeaders(request);
        this.attributes = copyAttributes(request);
    }

    public static ExportRequestSnapshot capture(HttpServletRequest request) {
        return new ExportRequestSnapshot(request);
    }

    private static Map<String, String[]> copyParameters(Map<String, String[]> source) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String[]> copy = new LinkedHashMap<>(source.size());
        source.forEach((key, values) -> copy.put(key, values == null ? null : values.clone()));
        return Collections.unmodifiableMap(copy);
    }

    private static HttpHeaders copyHeaders(HttpServletRequest request) {
        HttpHeaders copy = new HttpHeaders();
        Enumeration<String> names = request.getHeaderNames();
        if (names != null) {
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                Enumeration<String> values = request.getHeaders(name);
                if (values != null && !copy.containsKey(name)) {
                    copy.put(name, Collections.list(values));
                }
            }
        }
        return copy;
    }

    private static Map<String, Object> copyAttributes(HttpServletRequest request) {
        Map<String, Object> copy = new HashMap<>();
        Enumeration<String> names = request.getAttributeNames();
        if (names != null) {
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                if (name.startsWith("javax.servlet.") || name.startsWith("jakarta.servlet.")) {
                    continue;
                }
                Object value = request.getAttribute(name);
                if (HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE.equals(name)) {
                    if (value instanceof Map) {
                        Map<String, String> variables = copyPathVariables((Map<?, ?>) value);
                        if (variables != null) {
                            copy.put(name, variables);
                        }
                    }
                } else if (isSafeScalar(value)) {
                    copy.put(name, value);
                }
            }
        }
        return copy;
    }

    private static boolean isSafeScalar(Object value) {
        return value instanceof String || value instanceof Boolean || value instanceof Character
                || value instanceof Byte || value instanceof Short || value instanceof Integer
                || value instanceof Long || value instanceof Float || value instanceof Double;
    }

    private static Map<String, String> copyPathVariables(Map<?, ?> source) {
        Map<String, String> copy = new LinkedHashMap<>(source.size());
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            Object key = entry.getKey();
            Object value = entry.getValue();
            if (!(key instanceof String) || !(value instanceof String)) {
                return null;
            }
            copy.put((String) key, (String) value);
        }
        return Collections.unmodifiableMap(copy);
    }

    @Override
    public String getParameter(String name) {
        String[] values = parameters.get(name);
        return values == null || values.length == 0 ? null : values[0];
    }

    @Override
    public Map<String, String[]> getParameterMap() {
        return copyParameters(parameters);
    }

    @Override
    public Enumeration<String> getParameterNames() {
        return Collections.enumeration(parameters.keySet());
    }

    @Override
    public String[] getParameterValues(String name) {
        String[] values = parameters.get(name);
        return values == null ? null : values.clone();
    }

    @Override
    public String getHeader(String name) {
        return headers.getFirst(name);
    }

    @Override
    public Enumeration<String> getHeaders(String name) {
        List<String> values = headers.get(name);
        return values == null ? Collections.emptyEnumeration() : Collections.enumeration(values);
    }

    @Override
    public Enumeration<String> getHeaderNames() {
        return Collections.enumeration(headers.keySet());
    }

    @Override
    public int getIntHeader(String name) {
        String value = getHeader(name);
        return value == null ? -1 : Integer.parseInt(value);
    }

    @Override
    public long getDateHeader(String name) {
        return headers.getFirstDate(name);
    }

    @Override
    public Object getAttribute(String name) {
        return attributes.get(name);
    }

    @Override
    public Enumeration<String> getAttributeNames() {
        return Collections.enumeration(new ArrayList<>(attributes.keySet()));
    }

    @Override
    public void setAttribute(String name, Object value) {
        if (value == null) {
            removeAttribute(name);
        } else {
            attributes.put(name, value);
        }
    }

    @Override
    public void removeAttribute(String name) {
        attributes.remove(name);
    }

    @Override
    public String getMethod() {
        return method;
    }

    @Override
    public String getRequestURI() {
        return requestUri;
    }

    @Override
    public StringBuffer getRequestURL() {
        return new StringBuffer(requestUrl);
    }

    @Override
    public String getContextPath() {
        return contextPath;
    }

    @Override
    public String getServletPath() {
        return servletPath;
    }

    @Override
    public String getPathInfo() {
        return pathInfo;
    }

    @Override
    public String getQueryString() {
        return queryString;
    }

    @Override
    public String getContentType() {
        return contentType;
    }

    @Override
    public String getCharacterEncoding() {
        return characterEncoding;
    }

    @Override
    public void setCharacterEncoding(String encoding) {
        throw unsupported("设置字符编码");
    }

    @Override
    public int getContentLength() {
        return 0;
    }

    @Override
    public long getContentLengthLong() {
        return 0;
    }

    @Override
    public ServletInputStream getInputStream() {
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return true;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                throw asyncUnsupported();
            }

            @Override
            public int read() {
                return -1;
            }
        };
    }

    @Override
    public BufferedReader getReader() throws IOException {
        return new BufferedReader(new StringReader(""));
    }

    @Override
    public String getProtocol() {
        return protocol;
    }

    @Override
    public String getScheme() {
        return scheme;
    }

    @Override
    public boolean isSecure() {
        return secure;
    }

    @Override
    public String getServerName() {
        return serverName;
    }

    @Override
    public int getServerPort() {
        return serverPort;
    }

    @Override
    public String getRemoteAddr() {
        return remoteAddr;
    }

    @Override
    public String getRemoteHost() {
        return remoteHost;
    }

    @Override
    public int getRemotePort() {
        return remotePort;
    }

    @Override
    public String getLocalAddr() {
        return localAddr;
    }

    @Override
    public String getLocalName() {
        return localName;
    }

    @Override
    public int getLocalPort() {
        return localPort;
    }

    @Override
    public Locale getLocale() {
        return locale;
    }

    @Override
    public Enumeration<Locale> getLocales() {
        return Collections.enumeration(locales);
    }

    @Override
    public DispatcherType getDispatcherType() {
        return dispatcherType;
    }

    @Override
    public String getAuthType() {
        return authType;
    }

    @Override
    public String getRemoteUser() {
        return remoteUser;
    }

    @Override
    public Principal getUserPrincipal() {
        return principal;
    }

    @Override
    public boolean isUserInRole(String role) {
        throw unsupported("检查容器角色");
    }

    @Override
    public Cookie[] getCookies() {
        return null;
    }

    @Override
    public HttpSession getSession(boolean create) {
        if (create) {
            throw unsupported("创建会话");
        }
        return null;
    }

    @Override
    public HttpSession getSession() {
        return getSession(true);
    }

    @Override
    public String changeSessionId() {
        throw new IllegalStateException("导出请求快照没有会话");
    }

    @Override
    public String getRequestedSessionId() {
        return null;
    }

    @Override
    public boolean isRequestedSessionIdValid() {
        return false;
    }

    @Override
    public boolean isRequestedSessionIdFromCookie() {
        return false;
    }

    @Override
    public boolean isRequestedSessionIdFromURL() {
        return false;
    }

    @Override
    @Deprecated
    public boolean isRequestedSessionIdFromUrl() {
        return false;
    }

    @Override
    public boolean authenticate(HttpServletResponse response) throws ServletException {
        throw new ServletException("导出请求快照不支持容器认证");
    }

    @Override
    public void login(String username, String password) throws ServletException {
        throw new ServletException("导出请求快照不支持登录");
    }

    @Override
    public void logout() throws ServletException {
        throw new ServletException("导出请求快照不支持登出");
    }

    @Override
    public Collection<Part> getParts() throws ServletException {
        throw new ServletException("导出请求快照不保留 multipart 请求体");
    }

    @Override
    public Part getPart(String name) throws ServletException {
        throw new ServletException("导出请求快照不保留 multipart 请求体");
    }

    @Override
    public <T extends HttpUpgradeHandler> T upgrade(Class<T> handlerClass) throws ServletException {
        throw new ServletException("导出请求快照不支持协议升级");
    }

    @Override
    public String getPathTranslated() {
        return null;
    }

    @Override
    @Deprecated
    public String getRealPath(String path) {
        return null;
    }

    @Override
    public RequestDispatcher getRequestDispatcher(String path) {
        return null;
    }

    @Override
    public ServletContext getServletContext() {
        return null;
    }

    @Override
    public boolean isAsyncStarted() {
        return false;
    }

    @Override
    public boolean isAsyncSupported() {
        return false;
    }

    @Override
    public AsyncContext getAsyncContext() {
        throw asyncUnsupported();
    }

    @Override
    public AsyncContext startAsync() {
        throw asyncUnsupported();
    }

    @Override
    public AsyncContext startAsync(ServletRequest request, ServletResponse response) {
        throw asyncUnsupported();
    }

    private static IllegalStateException asyncUnsupported() {
        return new IllegalStateException("导出请求快照不支持 Servlet 异步 I/O");
    }

    private static UnsupportedOperationException unsupported(String operation) {
        return new UnsupportedOperationException("导出请求快照不支持" + operation);
    }
}
