package io.github.luozhan.excel.core;

import org.springframework.http.server.RequestPath;
import org.springframework.web.util.ServletRequestPathUtils;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletRequestWrapper;
import java.net.URI;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 路径重写请求包装器
 *
 * @author R
 * @since 2026/6/3
 */
public class PathRewriteRequestWrapper extends HttpServletRequestWrapper {

    private final String rewrittenPath;
    private final Map<String, Object> attributes = new HashMap<>();
    private final Set<String> removedAttributes = new HashSet<>();

    public PathRewriteRequestWrapper(HttpServletRequest request, String rewrittenPath) {
        super(request);
        this.rewrittenPath = rewrittenPath;
        if (ServletRequestPathUtils.hasParsedRequestPath(request)) {
            ServletRequestPathUtils.setParsedRequestPath(
                    RequestPath.parse(URI.create(getRequestURI()), getContextPath()), this);
        }
    }

    @Override
    public Object getAttribute(String name) {
        if (removedAttributes.contains(name)) {
            return null;
        }
        return attributes.containsKey(name) ? attributes.get(name) : super.getAttribute(name);
    }

    @Override
    public Enumeration<String> getAttributeNames() {
        Set<String> names = new HashSet<>(Collections.list(super.getAttributeNames()));
        names.removeAll(removedAttributes);
        names.addAll(attributes.keySet());
        return Collections.enumeration(names);
    }

    @Override
    public void setAttribute(String name, Object value) {
        if (value == null) {
            removeAttribute(name);
        } else {
            removedAttributes.remove(name);
            attributes.put(name, value);
        }
    }

    @Override
    public void removeAttribute(String name) {
        attributes.remove(name);
        removedAttributes.add(name);
    }

    void applyAttributes(HttpServletRequest request) {
        removedAttributes.forEach(request::removeAttribute);
        attributes.forEach(request::setAttribute);
    }

    @Override
    public String getServletPath() {
        return rewrittenPath;
    }

    @Override
    public String getRequestURI() {
        return getContextPath() + rewrittenPath;
    }


}
