package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 动作→外部桩绑定（binding.json，CR-T3-01：本体无 grounding，此文件是唯一路由来源）。
 * 13 动作按 A-01~A-13 转发到 contract/first/acceptance/final 四端口（7311-7314）。
 */
public class Binding {
    public static class Route {
        public final String base, method, path, expectOnto, verb;

        Route(String base, String method, String path, String expectOnto, String verb) {
            this.base = base;
            this.method = method;
            this.path = path;
            this.expectOnto = expectOnto;
            this.verb = verb;
        }
    }

    private final Map<String, Route> routes = new LinkedHashMap<>();
    private final Map<String, Set<String>> requiredExtra = new LinkedHashMap<>();

    public Binding(Path jsonPath) {
        try {
            ObjectMapper m = new ObjectMapper();
            JsonNode root = m.readTree(Files.readAllBytes(jsonPath));
            JsonNode bases = root.path("base");
            Map<String, String> baseMap = new LinkedHashMap<>();
            bases.fields().forEachRemaining(e -> baseMap.put(e.getKey(), e.getValue().asText()));
            JsonNode acts = root.path("actions");
            acts.fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                String backend = v.path("backend").asText();
                String expect = v.path("expect_onto").isNull() ? null : v.path("expect_onto").asText();
                routes.put(e.getKey(), new Route(baseMap.get(backend), v.path("method").asText(),
                        v.path("path").asText(), expect, v.path("verb").asText()));
            });
            JsonNode extra = root.path("required_extra");
            extra.fields().forEachRemaining(e -> {
                Set<String> s = new LinkedHashSet<>();
                e.getValue().forEach(x -> s.add(x.asText()));
                requiredExtra.put(e.getKey(), s);
            });
        } catch (Exception ex) {
            throw new RuntimeException("load binding.json failed: " + ex.getMessage(), ex);
        }
    }

    public Route route(String actionId) {
        return routes.get(actionId);
    }

    public Set<String> requiredExtra(ActionSpec.Action a) {
        Set<String> s = new LinkedHashSet<>();
        String fam = a.params.replace("params-", "");
        if (requiredExtra.containsKey(fam)) s.addAll(requiredExtra.get(fam));
        if (requiredExtra.containsKey(a.id)) s.addAll(requiredExtra.get(a.id));
        return s;
    }

    /** 转发到外部桩，返回响应 JSON 文本。 */
    public String forward(Route r, String projectId, Map<String, Object> params) {
        String path = r.path.replace("{id}", projectId == null ? "" : projectId);
        String url = r.base + path;
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                    new java.net.URL(url).openConnection(java.net.Proxy.NO_PROXY);
            c.setRequestMethod(r.method);
            c.setConnectTimeout(5000);
            c.setReadTimeout(10000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] body = new ObjectMapper().writeValueAsBytes(params == null ? Collections.emptyMap() : params);
            try (java.io.OutputStream os = c.getOutputStream()) {
                os.write(body);
            }
            InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
            if (in == null) return "{}";
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RuntimeException("forward failed: " + e.getMessage(), e);
        }
    }
}
