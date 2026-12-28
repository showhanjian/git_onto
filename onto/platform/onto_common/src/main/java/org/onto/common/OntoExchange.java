package org.onto.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Spring MVC 适配层：向业务 Handler 提供与 com.sun.net.httpserver.HttpExchange
 * 等价的只读请求/响应视图，彻底移除 JDK HttpServer 依赖。
 *
 * <p>路由与业务判定仍在各服务 Handler 内，HTTP 传输由 DispatcherServlet + Tomcat 承载。
 */
public final class OntoExchange {
    private final HttpServletRequest req;
    private final HttpServletResponse resp;
    private final OntoHeaders requestHeaders;
    private final OntoHeaders responseHeaders;

    private OntoExchange(HttpServletRequest req, HttpServletResponse resp) {
        this.req = req;
        this.resp = resp;
        this.requestHeaders = new OntoHeaders();
        Enumeration<String> names = req.getHeaderNames();
        if (names != null) {
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                Enumeration<String> values = req.getHeaders(name);
                if (values != null) {
                    while (values.hasMoreElements()) requestHeaders.add(name, values.nextElement());
                }
            }
        }
        this.responseHeaders = new OntoHeaders(resp);
    }

    public static OntoExchange of(HttpServletRequest req, HttpServletResponse resp) {
        return new OntoExchange(req, resp);
    }

    public String getRequestMethod() {
        return req.getMethod();
    }

    public URI getRequestURI() {
        String q = req.getQueryString();
        return URI.create(req.getRequestURI() + (q == null ? "" : "?" + q));
    }

    public OntoHeaders getRequestHeaders() {
        return requestHeaders;
    }

    public OntoHeaders getResponseHeaders() {
        return responseHeaders;
    }

    public InputStream getRequestBody() throws IOException {
        return req.getInputStream();
    }

    public void sendResponseHeaders(int status, long responseLength) {
        resp.setStatus(status);
    }

    public OutputStream getResponseBody() throws IOException {
        return resp.getOutputStream();
    }

    /** 兼容原 HttpExchange.close() 语义：仅冲刷响应，不关闭 Servlet 容器管理的流。 */
    public void close() throws IOException {
        resp.flushBuffer();
    }

    /** 大小写不敏感的 HTTP 头集合，保持 getFirst/set/add 语义。 */
    public static final class OntoHeaders {
        private final Map<String, List<String>> values = new LinkedHashMap<>();
        private final HttpServletResponse resp;

        OntoHeaders() {
            this.resp = null;
        }

        OntoHeaders(HttpServletResponse resp) {
            this.resp = resp;
        }

        public String getFirst(String key) {
            if (key == null) return null;
            for (Map.Entry<String, List<String>> e : values.entrySet()) {
                if (e.getKey().equalsIgnoreCase(key)) {
                    List<String> list = e.getValue();
                    return list.isEmpty() ? null : list.get(0);
                }
            }
            return null;
        }

        public List<String> get(String key) {
            for (Map.Entry<String, List<String>> e : values.entrySet()) {
                if (e.getKey().equalsIgnoreCase(key)) {
                    return Collections.unmodifiableList(e.getValue());
                }
            }
            return null;
        }

        public Set<Map.Entry<String, List<String>>> entrySet() {
            return values.entrySet();
        }

        public void set(String key, String value) {
            values.keySet().removeIf(k -> k.equalsIgnoreCase(key));
            List<String> list = new ArrayList<>();
            if (value != null) list.add(value);
            values.put(key, list);
            if (resp != null) {
                if (value == null) resp.setHeader(key, null);
                else resp.setHeader(key, value);
            }
        }

        public void add(String key, String value) {
            for (Map.Entry<String, List<String>> e : values.entrySet()) {
                if (e.getKey().equalsIgnoreCase(key)) {
                    e.getValue().add(value);
                    if (resp != null) resp.addHeader(key, value);
                    return;
                }
            }
            set(key, value);
        }

    }
}
