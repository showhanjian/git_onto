package org.onto.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SPARQL HTTP 客户端（design S-2 / §6.3）。两类端点：
 *   - Fuseki（def）：语法/语义错 → 400 query_invalid
 *   - Ontop（vkg）：不支持构造/重写失败（400/500） → 502 rewrite_unavailable
 * 连不上 → 503 dependency_unavailable；超时 → 504 timeout；禁止裸 500。
 * 返回规范化 JSON（head.vars + results.bindings）供上层封装。
 */
public class SparqlHttpClient {
    public enum EndpointKind { FUSEKI, ONTOP }

    private final String url;
    private final EndpointKind kind;
    private final int timeoutMs;
    private final ObjectMapper mapper = new ObjectMapper();

    public SparqlHttpClient(String url, EndpointKind kind, int timeoutMs) {
        this.url = url;
        this.kind = kind;
        this.timeoutMs = timeoutMs;
    }

    /** 执行只读查询，返回 SPARQL JSON 结果节点。 */
    public JsonNode query(String sparql) {
        String body = "query=" + urlEncode(SparqlGuard.guard(sparql));
        HttpURLConnection conn = null;
        try {
            URL target = new URL(url);
            // 本地端点（127.0.0.1/localhost）显式绕过系统代理，避免 JVM 代理设置
            // 把本机调用代理出去导致误判 503/504（T3-1a 单测实测）
            String host = target.getHost();
            boolean local = "127.0.0.1".equals(host) || "localhost".equals(host) || "::1".equals(host);
            conn = (HttpURLConnection) (local
                    ? target.openConnection(Proxy.NO_PROXY)
                    : target.openConnection());
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setDoOutput(true);
            conn.setRequestProperty("Accept", "application/sparql-results+json");
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int status = conn.getResponseCode();
            if (status >= 200 && status < 300) {
                try (InputStream in = conn.getInputStream()) {
                    return mapper.readTree(readAll(in));
                }
            }
            String err = readError(conn);
            if (status == 400 || status == 406) {
                if (kind == EndpointKind.FUSEKI) {
                    throw ApiException.queryInvalid("Fuseki 查询语法/语义错: " + brief(err));
                }
                throw ApiException.rewriteUnavailable("Ontop 不支持该构造: " + brief(err));
            }
            if (status == 500 && kind == EndpointKind.ONTOP) {
                throw ApiException.rewriteUnavailable("Ontop 重写失败: " + brief(err));
            }
            if (status == 500 && kind == EndpointKind.FUSEKI) {
                throw ApiException.queryInvalid("Fuseki 查询失败: " + brief(err));
            }
            throw ApiException.dependencyUnavailable("上游返回 HTTP " + status + ": " + brief(err));
        } catch (ApiException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw ApiException.timeout("上游超时（" + timeoutMs + "ms）");
        } catch (java.net.ConnectException e) {
            throw ApiException.dependencyUnavailable("上游连接被拒: " + url);
        } catch (Exception e) {
            throw ApiException.dependencyUnavailable("上游不可达: " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 将 SPARQL JSON 结果转为 bindings 列表（Map），供响应封装。 */
    public static java.util.List<Map<String, Object>> bindings(JsonNode result) {
        java.util.List<Map<String, Object>> out = new java.util.ArrayList<>();
        JsonNode binds = result.path("results").path("bindings");
        if (!binds.isArray()) return out;
        for (JsonNode b : binds) {
            Map<String, Object> row = new LinkedHashMap<>();
            b.fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                Map<String, Object> cell = new LinkedHashMap<>();
                cell.put("type", v.path("type").asText());
                cell.put("value", v.path("value").asText());
                if (v.has("datatype")) cell.put("datatype", v.path("datatype").asText());
                if (v.has("xml:lang") || v.has("lang")) {
                    cell.put("xml:lang", v.path("xml:lang").asText(v.path("lang").asText()));
                }
                row.put(e.getKey(), cell);
            });
            out.add(row);
        }
        return out;
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String readError(HttpURLConnection conn) {
        try (InputStream in = conn.getErrorStream()) {
            return in == null ? "" : readAll(in);
        } catch (Exception e) {
            return "";
        }
    }

    private static String brief(String s) {
        if (s == null) return "";
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() > 200 ? s.substring(0, 200) : s;
    }

    private static String urlEncode(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~') {
                sb.append((char) c);
            } else if (c == ' ') {
                sb.append('+');
            } else {
                sb.append('%').append(String.format("%02X", c));
            }
        }
        return sb.toString();
    }
}
