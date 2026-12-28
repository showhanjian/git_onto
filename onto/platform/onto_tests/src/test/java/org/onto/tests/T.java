package org.onto.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.onto.common.DbConfig;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T4 测试公共支持：真实端点 HTTP 调用、仓库路径读取、root SQL、备选端口进程拉起。
 * 所有测试连真实 Fuseki/Ontop/MariaDB/Java 服务，不使用桩自证（design S-10）。
 */
final class T {
    static final ObjectMapper M = new ObjectMapper();
    /** 统一经 DbConfig 读取 conf/db.env：平台库 DB_NAME=onto（3 表），业务库 DB_NAME_BIZ=pmg（3 业务表）。 */
    static final DbConfig CFG = DbConfig.load();

    /** 平台库名（onto：t_user_token / t_gate_config / t_audit_log）。 */
    static String dbName() {
        return CFG.get("DB_NAME", "onto");
    }

    /** 业务库名（pmg：t_project / t_event / t_voucher）。 */
    static String bizDbName() {
        return CFG.bizDbName();
    }

    static final String T1 = env("T1_BASE", "http://127.0.0.1:7301");
    static final String T2 = env("T2_BASE", "http://127.0.0.1:7302");
    static final String T3 = env("T3_BASE", "http://127.0.0.1:7303");
    static final String EXT_BASE = env("EXT_BASE", "http://127.0.0.1:7311");
    static final String EXT_CONTRACT = env("EXT_CONTRACT", EXT_BASE + "/contract");
    static final String EXT_FIRST = env("EXT_FIRST", EXT_BASE + "/first");
    static final String EXT_ACCEPTANCE = env("EXT_ACCEPTANCE", EXT_BASE + "/acceptance");
    static final String EXT_FINAL = env("EXT_FINAL", EXT_BASE + "/final");
    static final String FUSEKI = env("FUSEKI", "http://127.0.0.1:3030");
    static final String ONTOP = env("ONTOP", "http://127.0.0.1:7302");

    /** 测试宿主默认三要素：用户 + 会话 + 交易流水（默认共享同一交易，保证卡片/回执可串联）。 */
    static final String TRACE_USER = "test-user";
    static final String TRACE_SESSION = "test-session";
    static final String TRACE_ID = "0123456789abcdef0123456789abcdef";

    static Map<String, String> traceHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("X-Onto-User-Id", TRACE_USER);
        h.put("X-Onto-Session-Id", TRACE_SESSION);
        h.put("X-Onto-Trace-Id", TRACE_ID);
        return h;
    }

    private T() {}

    static String env(String k, String dflt) {
        String v = System.getenv(k);
        return (v == null || v.isBlank()) ? dflt : v;
    }

    record Res(int status, JsonNode body) {
        String str(String k) {
            return body == null ? null : body.path(k).isMissingNode() || body.path(k).isNull() ? null : body.path(k).asText();
        }
        boolean has(String k) {
            return body != null && body.has(k);
        }
        int integer(String k) {
            return body == null ? -1 : body.path(k).asInt(-1);
        }
        String raw() {
            try {
                return body == null ? "" : M.writeValueAsString(body);
            } catch (Exception e) {
                return String.valueOf(body);
            }
        }
    }

    static Res call(String base, String path, Object body, int timeoutSeconds) {
        return call(base, path, body, null, timeoutSeconds);
    }

    static Res call(String base, String path, Object body, Map<String, String> headers, int timeoutSeconds) {
        try {
            String payload = body == null ? null : (body instanceof String s ? s : M.writeValueAsString(body));
            HttpRequest.Builder rb = HttpRequest.newBuilder(java.net.URI.create(base + path))
                    .timeout(java.time.Duration.ofSeconds(timeoutSeconds))
                    .header("Accept", "application/json");
            traceHeaders().forEach(rb::setHeader);
            if (headers != null) headers.forEach(rb::setHeader);
            if (payload == null) {
                rb.GET();
            } else {
                rb.header("Content-Type", "application/json; charset=utf-8")
                        .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
            }
            HttpResponse<String> resp = HTTP.send(rb.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int st = resp.statusCode();
            String raw = resp.body();
            JsonNode node;
            try {
                node = raw == null || raw.isBlank() ? M.createObjectNode() : M.readTree(raw);
            } catch (Exception e) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("raw", raw.substring(0, Math.min(300, raw.length())));
                node = M.valueToTree(m);
            }
            return new Res(st, node);
        } catch (Exception e) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("error", String.valueOf(e));
            return new Res(0, M.valueToTree(m));
        }
    }

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(5))
            .proxy(new ProxySelector() {
                @Override
                public java.util.List<Proxy> select(java.net.URI uri) {
                    return java.util.List.of(Proxy.NO_PROXY);
                }

                @Override
                public void connectFailed(java.net.URI uri, java.net.SocketAddress sa, java.io.IOException ioe) {
                }
            })
            .build();

    static Res get(String base, String path) {
        return call(base, path, null, 30);
    }

    static Res post(String base, String path, Object body) {
        return call(base, path, body, 30);
    }

    static Res postH(String base, String path, Object body, Map<String, String> headers) {
        return call(base, path, body, headers, 30);
    }

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8);
        }
    }

    /** 仓库根：从当前工作目录向上找到含 onto/ 且为唯一工程目录的根。 */
    static Path repoRoot() {
        Path p = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && p != null; i++) {
            if (Files.isRegularFile(p.resolve("onto/platform/pom.xml"))) return p;
            p = p.getParent();
        }
        throw new IllegalStateException("repo root not found from " + Path.of("").toAbsolutePath());
    }

    static String readRepo(String relative) {
        try {
            return Files.readString(repoRoot().resolve(relative), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("readRepo failed: " + relative + " (" + e.getMessage() + ")");
        }
    }

    static boolean waitUp(String base, int seconds) {
        long deadline = System.currentTimeMillis() + seconds * 1000L;
        while (System.currentTimeMillis() < deadline) {
            Res r = call(base, "/health", null, 3);
            if (r.status() == 200) return true;
            try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
        return false;
    }

    // ---------------- root JDBC（测试专用；口令仅环境变量注入；平台库 onto / 业务库 pmg 分离） ----------------
    /**
     * root 口令来源：环境变量 DB_ROOT_PASSWORD 优先，其次仓库本地不入库文件 onto/conf/db.admin.env
     * （与 apply_grants.py / 运维脚本一致；测试进程不打印口令）。
     */
    static String rootPassword() {
        String pwd = System.getenv("DB_ROOT_PASSWORD");
        if (pwd != null && !pwd.isEmpty()) return pwd;
        Path admin = repoRoot().resolve("onto").resolve("conf").resolve("db.admin.env");
        if (Files.isRegularFile(admin)) {
            try {
                for (String line : Files.readAllLines(admin, StandardCharsets.UTF_8)) {
                    String t = line.trim();
                    if (t.startsWith("DB_ROOT_PASSWORD=")) {
                        String v = t.substring("DB_ROOT_PASSWORD=".length()).trim();
                        if (!v.isEmpty()) return v;
                    }
                }
            } catch (Exception e) {
                throw new IllegalStateException("读取 onto/conf/db.admin.env 失败: " + e.getMessage(), e);
            }
        }
        throw new IllegalStateException("需要 root 口令：请设置环境变量 DB_ROOT_PASSWORD 或创建 onto/conf/db.admin.env");
    }

    static Connection rootConn() throws SQLException {
        String pwd = rootPassword();
        return DriverManager.getConnection(CFG.jdbcUrl(), env("DB_ROOT_USER", "root"), pwd);
    }

    /** 业务库（pmg）root 连接：t_project / t_event / t_voucher 专用。 */
    static Connection bizRootConn() throws SQLException {
        String pwd = rootPassword();
        return DriverManager.getConnection(CFG.bizJdbcUrl(), env("DB_ROOT_USER", "root"), pwd);
    }

    static int sql(String statement) {
        try (Connection c = rootConn(); Statement st = c.createStatement()) {
            return st.executeUpdate(statement);
        } catch (SQLException e) {
            throw new IllegalStateException("SQL failed: " + e.getMessage() + " :: " + statement, e);
        }
    }

    static List<Map<String, Object>> rows(String query) {
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = rootConn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(query)) {
            ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                for (int i = 1; i <= md.getColumnCount(); i++) m.put(md.getColumnLabel(i), rs.getObject(i));
                out.add(m);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("SQL query failed: " + e.getMessage() + " :: " + query, e);
        }
        return out;
    }

    static String scalar(String query) {
        List<Map<String, Object>> rs = rows(query);
        if (rs.isEmpty() || rs.get(0).isEmpty()) return null;
        Object v = rs.get(0).values().iterator().next();
        return v == null ? null : String.valueOf(v);
    }

    /** 测试运行期读取配置键（环境变量 > db.env；不打印口令）。 */
    static String dbEnv(String key) {
        String v = System.getenv(key);
        if (v != null && !v.isEmpty()) return v;
        v = CFG.get(key, null);
        if (v != null && !v.isEmpty()) return v;
        throw new IllegalStateException("配置缺少键: " + key);
    }

    /** 以指定应用账号连接平台库（口令取自 db.env 对应键；库名 = DB_NAME）。 */
    static Connection connAs(String user, String pwdKey) throws SQLException {
        return DriverManager.getConnection(CFG.jdbcUrl(), user, dbEnv(pwdKey));
    }

    /** 以指定应用账号连接业务库（库名 = DB_NAME_BIZ，如 pmg_app 读写 pmg 三业务表）。 */
    static Connection connAsBiz(String user, String pwdKey) throws SQLException {
        return DriverManager.getConnection(CFG.bizJdbcUrl(), user, dbEnv(pwdKey));
    }

    // ---------------- 业务库（pmg）SQL 辅助：t_project / t_event / t_voucher ----------------

    static int bsql(String statement) {
        try (Connection c = bizRootConn(); Statement st = c.createStatement()) {
            return st.executeUpdate(statement);
        } catch (SQLException e) {
            throw new IllegalStateException("BIZ SQL failed: " + e.getMessage() + " :: " + statement, e);
        }
    }

    static List<Map<String, Object>> brows(String query) {
        List<Map<String, Object>> out = new ArrayList<>();
        try (Connection c = bizRootConn(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery(query)) {
            ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                for (int i = 1; i <= md.getColumnCount(); i++) m.put(md.getColumnLabel(i), rs.getObject(i));
                out.add(m);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("BIZ SQL query failed: " + e.getMessage() + " :: " + query, e);
        }
        return out;
    }

    static String bscalar(String query) {
        List<Map<String, Object>> rs = brows(query);
        if (rs.isEmpty() || rs.get(0).isEmpty()) return null;
        Object v = rs.get(0).values().iterator().next();
        return v == null ? null : String.valueOf(v);
    }

    /** 期望 SQL 报错时返回错误消息（含 errno），成功则返回 null。 */
    static String sqlError(String statement) {
        try (Connection c = rootConn(); Statement st = c.createStatement()) {
            st.execute(statement);
            return null;
        } catch (SQLException e) {
            return "errno=" + e.getErrorCode() + ":" + e.getMessage();
        }
    }

    // ---------------- 备选端口进程（故障注入/不可达场景） ----------------
    static Process spawnJar(String jarName, Map<String, String> extraEnv) throws Exception {
        Path jar = repoRoot().resolve("onto").resolve("app").resolve(jarName);
        if (!Files.isRegularFile(jar)) throw new IllegalStateException("jar not found: " + jar);
        List<String> cmd = List.of("java", "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                "-Dstderr.encoding=UTF-8", "-Duser.timezone=Asia/Shanghai", "-Xmx384m", "-jar", jar.toString());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(repoRoot().toFile());
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        // 子进程显式继承连接参数（平台库 DB_NAME / 业务库 DB_NAME_BIZ）
        pb.environment().put("DB_HOST", CFG.get("DB_HOST", "127.0.0.1"));
        pb.environment().put("DB_PORT", CFG.get("DB_PORT", "3306"));
        pb.environment().put("DB_NAME", dbName());
        pb.environment().put("DB_NAME_BIZ", bizDbName());
        pb.environment().put("DB_SSL_MODE", CFG.get("DB_SSL_MODE", "trust"));
        if (extraEnv != null) pb.environment().putAll(extraEnv);
        return pb.start();
    }

    static void stop(Process p) {
        if (p == null) return;
        p.destroy();
        try {
            if (!p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            p.destroyForcibly();
        }
    }
}
