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
    /** N2：统一经 DbConfig 读取 conf/db.env + ONTO_DB_ENV（surefire 注入 db.test.env → onto_test）。 */
    static final DbConfig CFG = DbConfig.load();

    static String dbName() {
        String db = CFG.get("DB_NAME", "onto_test");
        if (!db.endsWith("_test")) {
            throw new IllegalStateException("测试必须连接 *_test 库（当前 DB_NAME=" + db
                    + "）；请经 mvn test（surefire 注入 ONTO_DB_ENV）或 run-tests.ps1 运行");
        }
        return db;
    }

    static final String T1 = env("T1_BASE", "http://127.0.0.1:7301");
    static final String T2 = env("T2_BASE", "http://127.0.0.1:7302");
    static final String T3 = env("T3_BASE", "http://127.0.0.1:7303");
    static final String EXT_CONTRACT = env("EXT_CONTRACT", "http://127.0.0.1:7311");
    static final String EXT_FIRST = env("EXT_FIRST", "http://127.0.0.1:7312");
    static final String EXT_ACCEPTANCE = env("EXT_ACCEPTANCE", "http://127.0.0.1:7313");
    static final String EXT_FINAL = env("EXT_FINAL", "http://127.0.0.1:7314");
    static final String FUSEKI = env("FUSEKI", "http://127.0.0.1:3030");
    static final String ONTOP = env("ONTOP", "http://127.0.0.1:8080");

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
            if (headers != null) headers.forEach(rb::header);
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

    /** 仓库根：从当前工作目录向上找到同时含 onto/ 与 graphdb/ 的目录。 */
    static Path repoRoot() {
        Path p = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && p != null; i++) {
            if (Files.isDirectory(p.resolve("onto")) && Files.exists(p.resolve("graphdb"))) return p;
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

    // ---------------- root JDBC（测试专用；口令仅环境变量注入；库名必须 *_test） ----------------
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
        dbName(); // 守卫：拒绝连生产库
        return DriverManager.getConnection(CFG.jdbcUrl(), env("DB_ROOT_USER", "root"), pwd);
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

    /** 测试运行期读取配置键（环境变量 > db.test.env 覆盖 > db.env；不打印口令）。 */
    static String dbEnv(String key) {
        String v = System.getenv(key);
        if (v != null && !v.isEmpty()) return v;
        v = CFG.get(key, null);
        if (v != null && !v.isEmpty()) return v;
        throw new IllegalStateException("配置缺少键: " + key);
    }

    /** 以指定应用账号连接测试库（口令取自 db.env 对应键；库名 = DB_NAME 且必须 *_test）。 */
    static Connection connAs(String user, String pwdKey) throws SQLException {
        dbName();
        return DriverManager.getConnection(CFG.jdbcUrl(), user, dbEnv(pwdKey));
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
        dbName();
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(repoRoot().toFile());
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        // 子进程显式继承测试 profile（DB_HOST/DB_PORT/DB_NAME 与 ONTO_DB_ENV 均指向测试库）
        pb.environment().put("ONTO_DB_ENV", repoRoot().resolve("onto").resolve("conf").resolve("db.test.env").toAbsolutePath().normalize().toString());
        pb.environment().put("DB_HOST", CFG.get("DB_HOST", "127.0.0.1"));
        pb.environment().put("DB_PORT", CFG.get("DB_PORT", "3306"));
        pb.environment().put("DB_NAME", dbName());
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
