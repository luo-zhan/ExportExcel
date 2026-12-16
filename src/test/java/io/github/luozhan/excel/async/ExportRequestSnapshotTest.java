package io.github.luozhan.excel.async;

import io.github.luozhan.excel.core.ExcelContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.servlet.HandlerMapping;

import javax.servlet.DispatcherType;
import javax.servlet.ServletException;
import javax.servlet.ServletInputStream;
import javax.servlet.ServletRequestWrapper;
import javax.servlet.http.Cookie;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ExportRequestSnapshotTest {

    @Test
    void copiesMetadataAndMultipleHeaderAndParameterValues() {
        MockHttpServletRequest source = new MockHttpServletRequest("POST", "/app/api/items");
        source.setContextPath("/app");
        source.setServletPath("/api");
        source.setPathInfo("/items");
        source.setQueryString("id=one&id=two");
        source.setContentType("application/json");
        source.setCharacterEncoding("UTF-8");
        source.setProtocol("HTTP/2.0");
        source.setScheme("https");
        source.setSecure(true);
        source.setServerName("example.test");
        source.setServerPort(8443);
        source.setRemoteAddr("192.0.2.10");
        source.setRemoteHost("client.example.test");
        source.setRemotePort(50000);
        source.setLocalAddr("192.0.2.11");
        source.setLocalName("export.example.test");
        source.setLocalPort(8443);
        source.setPreferredLocales(Arrays.asList(Locale.CANADA_FRENCH, Locale.ENGLISH));
        source.setDispatcherType(DispatcherType.FORWARD);
        source.addHeader("X-Tenant", "first");
        source.addHeader("x-tenant", "second");
        source.addHeader("X-Limit", "20");
        source.addHeader("If-Modified-Since", "Sun, 06 Nov 1994 08:49:37 GMT");
        source.setParameter("id", "one", "two");

        HttpServletRequest snapshot = ExportRequestSnapshot.capture(source);
        assertFalse(snapshot instanceof ServletRequestWrapper);

        source.setScheme("http");
        source.setSecure(false);
        source.setMethod("DELETE");
        source.setRequestURI("/changed");
        source.setServerName("changed.test");
        source.setCharacterEncoding("US-ASCII");
        source.setPreferredLocales(Collections.singletonList(Locale.JAPAN));
        source.removeHeader("X-Tenant");
        source.addHeader("X-Tenant", "changed");
        source.getParameterMap().get("id")[0] = "changed in source array";
        source.setParameter("new", "changed in source map");
        source.invalidate();

        assertEquals("POST", snapshot.getMethod());
        assertEquals("/app/api/items", snapshot.getRequestURI());
        snapshot.getRequestURL().append("/changed");
        assertEquals("https://example.test:8443/app/api/items", snapshot.getRequestURL().toString());
        assertEquals("/app", snapshot.getContextPath());
        assertEquals("/api", snapshot.getServletPath());
        assertEquals("/items", snapshot.getPathInfo());
        assertEquals("id=one&id=two", snapshot.getQueryString());
        assertEquals("application/json", snapshot.getContentType());
        assertEquals("UTF-8", snapshot.getCharacterEncoding());
        assertEquals("HTTP/2.0", snapshot.getProtocol());
        assertEquals("https", snapshot.getScheme());
        assertTrue(snapshot.isSecure());
        assertEquals("example.test", snapshot.getServerName());
        assertEquals(8443, snapshot.getServerPort());
        assertEquals("192.0.2.10", snapshot.getRemoteAddr());
        assertEquals("client.example.test", snapshot.getRemoteHost());
        assertEquals(50000, snapshot.getRemotePort());
        assertEquals("192.0.2.11", snapshot.getLocalAddr());
        assertEquals("export.example.test", snapshot.getLocalName());
        assertEquals(8443, snapshot.getLocalPort());
        assertEquals(Locale.CANADA_FRENCH, snapshot.getLocale());
        assertEquals(Arrays.asList(Locale.CANADA_FRENCH, Locale.ENGLISH), Collections.list(snapshot.getLocales()));
        assertEquals(DispatcherType.FORWARD, snapshot.getDispatcherType());
        assertEquals("first", snapshot.getHeader("X-TENANT"));
        assertEquals(Arrays.asList("first", "second"), Collections.list(snapshot.getHeaders("x-tEnAnT")));
        assertFalse(snapshot.getHeaders("absent").hasMoreElements());
        assertEquals(20, snapshot.getIntHeader("x-limit"));
        assertEquals(Instant.parse("1994-11-06T08:49:37Z").toEpochMilli(), snapshot.getDateHeader("if-modified-since"));
        assertEquals(-1, snapshot.getDateHeader("absent"));

        Map<String, String[]> parameterMap = snapshot.getParameterMap();
        parameterMap.get("id")[0] = "changed in returned map";
        assertThrows(UnsupportedOperationException.class, () -> parameterMap.put("new", new String[]{"value"}));
        snapshot.getParameterValues("id")[1] = "changed in returned array";
        assertEquals("one", snapshot.getParameter("id"));
        assertArrayEquals(new String[]{"one", "two"}, snapshot.getParameterValues("id"));
        assertNull(snapshot.getParameter("new"));
        assertEquals(Collections.singletonList("id"), Collections.list(snapshot.getParameterNames()));
    }

    @Test
    void doesNotExposeBodySessionOrContainerAndKeepsOnlySafeAttributes() throws Exception {
        MockHttpServletRequest source = new MockHttpServletRequest("POST", "/items") {
            @Override
            public ServletInputStream getInputStream() {
                throw new AssertionError("Must not read the original body");
            }

            @Override
            public HttpSession getSession(boolean create) {
                throw new AssertionError("Must not access the original session");
            }
        };
        source.setContentType("application/json");
        source.setContent("body secret".getBytes(StandardCharsets.UTF_8));
        source.setCookies(new Cookie("JSESSIONID", "session-id"));
        source.setSession(new MockHttpSession(source.getServletContext(), "session-id"));
        source.setRequestedSessionId("session-id");
        source.setRequestedSessionIdFromCookie(true);
        source.setRequestedSessionIdValid(true);
        source.setAsyncStarted(true);
        source.setAsyncSupported(true);
        source.setAuthType("BASIC");
        source.setRemoteUser("alice");
        AtomicReference<String> name = new AtomicReference<>("alice");
        Principal originalPrincipal = name::get;
        source.setUserPrincipal(originalPrincipal);
        source.setAttribute("tenant", "north");
        source.setAttribute("request", source);
        source.setAttribute("arbitraryMap", Collections.singletonMap("id", "mutable-or-unknown"));
        source.setAttribute("javax.servlet.request.ssl_session_id", "tls-session-id");
        Map<String, String> variables = new HashMap<>();
        variables.put("id", "42");
        source.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, variables);

        ExportRequestSnapshot snapshot = ExportRequestSnapshot.capture(source);
        name.set("bob");
        source.setAttribute("tenant", "south");
        variables.put("id", "43");

        assertEquals("BASIC", snapshot.getAuthType());
        assertEquals("alice", snapshot.getRemoteUser());
        assertNotSame(originalPrincipal, snapshot.getUserPrincipal());
        assertEquals("alice", snapshot.getUserPrincipal().getName());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.isUserInRole("admin"));
        assertEquals(0, snapshot.getContentLength());
        assertEquals(0, snapshot.getContentLengthLong());
        assertNull(snapshot.getReader().readLine());
        ServletInputStream stream = snapshot.getInputStream();
        assertTrue(stream.isFinished());
        assertEquals(-1, stream.read());
        assertThrows(ServletException.class, snapshot::getParts);
        assertNull(snapshot.getSession(false));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.getSession(true));
        assertThrows(UnsupportedOperationException.class, snapshot::getSession);
        assertNull(snapshot.getRequestedSessionId());
        assertFalse(snapshot.isRequestedSessionIdFromCookie());
        assertFalse(snapshot.isRequestedSessionIdValid());
        assertNull(snapshot.getCookies());
        assertNull(snapshot.getServletContext());
        assertNull(snapshot.getRequestDispatcher("/items"));
        assertFalse(snapshot.isAsyncStarted());
        assertFalse(snapshot.isAsyncSupported());
        assertThrows(IllegalStateException.class, snapshot::getAsyncContext);
        assertThrows(IllegalStateException.class, snapshot::startAsync);
        assertEquals("north", snapshot.getAttribute("tenant"));
        assertNull(snapshot.getAttribute("request"));
        assertNull(snapshot.getAttribute("arbitraryMap"));
        assertNull(snapshot.getAttribute("javax.servlet.request.ssl_session_id"));
        Object pathVariables = snapshot.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        assertEquals(Collections.singletonMap("id", "42"), pathVariables);
        assertThrows(UnsupportedOperationException.class, () -> ((Map<?, ?>) pathVariables).clear());
        snapshot.setAttribute("tenant", null);
        assertNull(snapshot.getAttribute("tenant"));
        assertEquals("south", source.getAttribute("tenant"));
        ExcelContext.activate(snapshot);
        assertTrue(ExcelContext.isActive(snapshot));
        assertFalse(ExcelContext.isActive(source));
    }

    @ParameterizedTest
    @ValueSource(strings = {"application/x-www-form-urlencoded; charset=UTF-8", "multipart/form-data; boundary=test"})
    void keepsParsedFormParametersWithoutRawBody(String contentType) throws Exception {
        MockHttpServletRequest source = new MockHttpServletRequest("POST", "/items");
        source.setContentType(contentType);
        source.setContent("name=body-value".getBytes(StandardCharsets.UTF_8));
        source.setParameter("name", "body-value");

        ExportRequestSnapshot snapshot = ExportRequestSnapshot.capture(source);
        source.removeParameter("name");

        assertEquals("body-value", snapshot.getParameter("name"));
        assertEquals(-1, snapshot.getInputStream().read());
    }
}
