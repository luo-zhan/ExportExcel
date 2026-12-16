package io.github.luozhan.excel.core;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.aop.support.AopUtils;
import org.springframework.data.projection.SpelAwareProxyProjectionFactory;
import org.springframework.data.projection.TargetAware;
import org.springframework.ui.Model;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.validation.Errors;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import javax.servlet.http.Part;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.security.Principal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

final class AsyncExportInvocation {

    private final Object proxy;
    private final Method method;
    private final Method invocable;
    private final Object[] args;

    private AsyncExportInvocation(Object proxy, Method method, Object[] args) {
        this.proxy = proxy;
        this.method = method;
        this.invocable = AopUtils.selectInvocableMethod(method, proxy.getClass());
        ReflectionUtils.makeAccessible(invocable);
        this.args = args;
    }

    static AsyncExportInvocation capture(Object proxy, Method method, Object[] args, HttpServletRequest request,
                                         HttpServletResponse response, ObjectMapper mapper) {
        Object[] copied = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            try {
                copied[i] = copyArgument(args[i], method, i, request, response, mapper);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("异步导出无法脱离方法 " + method.getName()
                        + " 的第 " + (i + 1) + " 个入参，请使用普通 DTO 或同步导出", e);
            }
        }
        return new AsyncExportInvocation(proxy, method, copied);
    }

    private static Object copyArgument(Object value, Method method, int index, HttpServletRequest request,
                                       HttpServletResponse response, ObjectMapper mapper) {
        if (value == null || value instanceof String || value instanceof Enum) {
            return value;
        }
        Class<?> parameter = method.getParameterTypes()[index];
        if (value instanceof ServletRequest && parameter.isInstance(request)) {
            return request;
        }
        if (value instanceof ServletResponse && parameter.isInstance(response)) {
            return response;
        }
        if (value instanceof Principal && parameter == Principal.class) {
            String name = ((Principal) value).getName();
            return (Principal) () -> name;
        }
        if (value instanceof ServletRequest || value instanceof ServletResponse || value instanceof HttpSession
                || value instanceof Part || value instanceof MultipartFile || value instanceof WebRequest
                || value instanceof InputStream || value instanceof OutputStream || value instanceof Reader
                || value instanceof Writer || value instanceof Principal || value instanceof Errors || value instanceof Model) {
            throw new IllegalArgumentException("不支持异步重放 Servlet 或 MVC 生命周期对象");
        }
        if (ClassUtils.isPresent("org.springframework.data.projection.TargetAware", proxyClassLoader(value))
                && SpringDataProjection.isProjection(value)) {
            return SpringDataProjection.copy(value, parameter, mapper);
        }
        if (AopUtils.isAopProxy(value) || Proxy.isProxyClass(value.getClass())) {
            throw new IllegalArgumentException("不支持异步重放未声明的代理类型");
        }
        JavaType type = mapper.getTypeFactory().constructType(method.getGenericParameterTypes()[index]);
        if (!parameter.isPrimitive() && parameter != value.getClass()
                && !(value instanceof Collection) && !(value instanceof Map)) {
            type = mapper.getTypeFactory().constructSpecializedType(type, value.getClass());
        }
        return mapper.convertValue(value, type);
    }

    private static ClassLoader proxyClassLoader(Object value) {
        ClassLoader loader = value.getClass().getClassLoader();
        return loader == null ? AsyncExportInvocation.class.getClassLoader() : loader;
    }

    boolean matches(Object candidate, Method invoked) {
        return proxy == candidate && method.equals(invoked);
    }

    Object[] args() {
        return args;
    }

    Object invoke() throws Throwable {
        try {
            return invocable.invoke(proxy, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static class SpringDataProjection {
        static boolean isProjection(Object value) {
            return value instanceof TargetAware;
        }

        static Object copy(Object value, Class<?> parameter, ObjectMapper mapper) {
            Object target = ((TargetAware) value).getTarget();
            if (!parameter.isInterface() || !(target instanceof Map)) {
                throw new IllegalArgumentException("仅支持由绑定参数组成的接口投影");
            }
            return new SpelAwareProxyProjectionFactory().createProjection(parameter,
                    mapper.convertValue(target, LinkedHashMap.class));
        }
    }
}
