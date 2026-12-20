package org.onto.admin;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.onto.common.DbConfig;

/**
 * Admin_CLI 管理命令行（T3-7）：本体装载 / 健康检查 / 重载 / 造数（种子幂等回灌）。
 * 全部输出显式 UTF-8，规避 Windows 控制台 GBK 乱码；口令一律不写死（环境变量或命令行参数注入）。
 */
public class AdminCli {
    static final String FUSEKI_BASE = env("ADMIN_FUSEKI_BASE", "http://127.0.0.1:3030");
    static final String ONTOP_BASE = env("ADMIN_ONTOP_BASE", "http://127.0.0.1:8080");
    static final String DEFAULT_DATASET = env("ADMIN_DATASET", "onto-def");
    static final PrintStream OUT = utf8(System.out);

    public static void main(String[] args) {
        System.exit(run(args));
    }

    /** 可测试入口：返回退出码。 */
    static int run(String[] args) {
        if (args.length == 0 || args[0].equals("-h") || args[0].equals("--help") || args[0].equals("help")) {
            usage(OUT);
            return args.length == 0 ? 2 : 0;
        }
        String cmd = args[0];
        Map<String, String> opts = parseOptions(args);
        try {
            switch (cmd) {
                case "health":
                    return health(opts.containsKey("strict"));
                case "load":
                    return load(opts, false);
                case "reload":
                    return load(opts, true);
                case "seed":
                    return seed(opts);
                case "db-ping":
                    return DbAdmin.ping(opts);
                case "db-run":
                    return DbAdmin.runSql(opts);
                case "db-provision-test":
                    return DbAdmin.provisionTest(opts);
                default:
                    OUT.println("未知子命令: " + cmd);
                    usage(OUT);
                    return 2;
            }
        } catch (Exception e) {
            OUT.println("执行失败: " + e.getMessage());
            return 1;
        }
    }

    private static void usage(PrintStream out) {
        out.println("onto-admin 子命令：");
        out.println("  health [--strict]                 健康检查（Fuseki/Ontop 必检；--strict 追加三个应用服务）");
        out.println("  load   [--file <ttl>] [--dataset] 装载本体到 Fuseki（PUT 替换 default graph）");
        out.println("  reload [--file <ttl>] [--dataset] 重载本体（CLEAR DEFAULT 后 PUT）");
        out.println("  seed   [--dir <seed目录>]         造数：幂等回灌 onto/db/seed/01~03（需 DB_ROOT_PASSWORD）");
        out.println("  db-ping [--user u] [--password-env K]  数据库认证探测（默认 onto_gov_app，读 conf/db.env）");
        out.println("  db-run --file <sql>|--sql <sql> [--database db] [--user u] [--password-env K]");
        out.println("                                     执行 SQL 脚本（结果集按 TSV 输出；root 口令用 DB_ROOT_PASSWORD）");
        out.println("  db-provision-test [--source onto] [--target onto_test]");
        out.println("                                     由生产库 schema+数据重建测试库（目标必须 *_test）");
        out.println("  help                              本帮助");
    }

    // ---------------- health ----------------
    private static int health(boolean strict) {
        boolean coreOk = true;
        boolean appOk = true;
        // Fuseki
        try {
            int ping = httpStatus("GET", FUSEKI_BASE + "/$/ping", null, null);
            long triples = queryCount(FUSEKI_BASE + "/" + DEFAULT_DATASET + "/sparql",
                    "SELECT (COUNT(*) AS ?c) WHERE {?s ?p ?o}");
            boolean ok = ping == 200;
            coreOk &= ok;
            OUT.println((ok ? "[UP]  " : "[DOWN] ") + "fuseki " + FUSEKI_BASE
                    + " ping=" + ping + " triples=" + triples);
        } catch (Exception e) {
            coreOk = false;
            OUT.println("[DOWN] fuseki " + FUSEKI_BASE + " (" + e.getMessage() + ")");
        }
        // Ontop
        try {
            long projects = queryCount(ONTOP_BASE + "/sparql",
                    "SELECT (COUNT(*) AS ?c) WHERE {?s a <http://example.org/pmg#Project>}");
            boolean ok = projects >= 0;
            coreOk &= ok;
            OUT.println((ok ? "[UP]  " : "[DOWN] ") + "ontop " + ONTOP_BASE + " projectCount=" + projects);
        } catch (Exception e) {
            coreOk = false;
            OUT.println("[DOWN] ontop " + ONTOP_BASE + " (" + e.getMessage() + ")");
        }
        // 应用服务（7301/7302/7303）
        String[] svcs = {"onto-context:7301", "onto-instances:7302", "onto-actions:7303"};
        for (String s : svcs) {
            String[] parts = s.split(":");
            String url = "http://127.0.0.1:" + parts[1] + "/health";
            try {
                int st = httpStatus("GET", url, null, null);
                boolean ok = st == 200;
                appOk &= ok;
                OUT.println((ok ? "[UP]  " : "[DOWN] ") + parts[0] + " " + url + " http=" + st);
            } catch (Exception e) {
                appOk = false;
                OUT.println("[DOWN] " + parts[0] + " " + url + " (" + e.getMessage() + ")");
            }
        }
        return (coreOk && (!strict || appOk)) ? 0 : 1;
    }

    // ---------------- load / reload ----------------
    private static int load(Map<String, String> opts, boolean clearFirst) throws Exception {
        String dataset = opts.getOrDefault("dataset", DEFAULT_DATASET);
        Path file = resolveOntology(opts.get("file"));
        if (file == null) {
            OUT.println("未找到本体文件，请用 --file 指定（候选：graphdb/import/pmg-ontology-v4.ttl、ontology/pmg-ontology-v4.ttl）");
            return 2;
        }
        String ttl = Files.readString(file, StandardCharsets.UTF_8);
        if (clearFirst) {
            int clear = httpStatus("POST", FUSEKI_BASE + "/" + dataset + "/update",
                    "update=" + URLEncoder.encode("CLEAR DEFAULT", StandardCharsets.UTF_8),
                    "application/x-www-form-urlencoded");
            if (clear < 200 || clear >= 300) {
                OUT.println("清空失败: CLEAR DEFAULT http=" + clear);
                return 1;
            }
        }
        int put = httpStatus("PUT", FUSEKI_BASE + "/" + dataset + "/data?default", ttl,
                "text/turtle; charset=utf-8");
        if (put < 200 || put >= 300) {
            OUT.println("装载失败: PUT http=" + put);
            return 1;
        }
        long triples = queryCount(FUSEKI_BASE + "/" + dataset + "/sparql",
                "SELECT (COUNT(*) AS ?c) WHERE {?s ?p ?o}");
        OUT.println((clearFirst ? "reload" : "load") + " ok: " + file.toAbsolutePath().normalize()
                + " -> " + dataset + " triples=" + triples);
        return triples > 0 ? 0 : 1;
    }

    private static Path resolveOntology(String explicit) {
        List<Path> candidates = new ArrayList<>();
        if (explicit != null && !explicit.isBlank()) candidates.add(Path.of(explicit));
        candidates.add(Path.of("graphdb", "import", "pmg-ontology-v4.ttl"));
        candidates.add(Path.of("ontology", "pmg-ontology-v4.ttl"));
        candidates.add(Path.of("..", "graphdb", "import", "pmg-ontology-v4.ttl"));
        candidates.add(Path.of("..", "ontology", "pmg-ontology-v4.ttl"));
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) return p;
        }
        return null;
    }

    // ---------------- seed ----------------
    private static int seed(Map<String, String> opts) throws Exception {
        String dirStr = opts.getOrDefault("dir", "onto/db/seed");
        Path dir = Path.of(dirStr);
        if (!Files.isDirectory(dir)) dir = Path.of("db", "seed");
        if (!Files.isDirectory(dir)) dir = Path.of("..", "db", "seed");
        if (!Files.isDirectory(dir)) {
            OUT.println("未找到种子目录: " + dirStr);
            return 2;
        }
        String user = opts.getOrDefault("user", env("DB_ROOT_USER", "root"));
        String pwd = opts.get("password");
        if (pwd == null) pwd = System.getenv("DB_ROOT_PASSWORD");
        if (pwd == null || pwd.isEmpty()) {
            OUT.println("缺少数据库口令：请设置环境变量 DB_ROOT_PASSWORD 或传 --password");
            return 2;
        }
        String url = DbConfig.load().jdbcUrl();
        Map<String, Long> before = new LinkedHashMap<>();
        Map<String, Long> after = new LinkedHashMap<>();
        String[] files = {"01-business.sql", "02-governance.sql", "03-audit.sql"};
        try (Connection conn = DriverManager.getConnection(url, user, pwd)) {
            before = counts(conn);
            for (String fname : files) {
                Path f = dir.resolve(fname);
                if (!Files.isRegularFile(f)) {
                    OUT.println("跳过缺失种子文件: " + fname);
                    continue;
                }
                int n = applySqlFile(conn, f);
                OUT.println("applied " + fname + " statements=" + n);
            }
            after = counts(conn);
        }
        OUT.println("seed done（幂等：已有行不重复）");
        for (String t : after.keySet()) {
            long b = before.getOrDefault(t, 0L), a = after.get(t);
            OUT.println("  " + t + ": " + b + " -> " + a + (a != b ? " (+" + (a - b) + ")" : ""));
        }
        return 0;
    }

    private static Map<String, Long> counts(Connection conn) throws Exception {
        Map<String, Long> m = new LinkedHashMap<>();
        String[] tables = {"t_project", "t_event", "t_voucher", "t_ext_fact", "t_action_log",
                "bkn_project_test", "t_user_token", "t_query_role", "t_gate_config", "t_authz_scope",
                "t_query_log", "t_audit_head", "t_audit_anchor"};
        try (Statement st = conn.createStatement()) {
            for (String t : tables) {
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + t)) {
                    rs.next();
                    m.put(t, rs.getLong(1));
                }
            }
        }
        return m;
    }

    /** 执行种子 SQL 文件：按分号切分语句、跳过注释行与空块。返回执行语句数。 */
    static int applySqlFile(Connection conn, Path file) throws Exception {
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        int n = 0;
        try (Statement st = conn.createStatement()) {
            for (String stmt : splitSql(raw)) {
                st.execute(stmt);
                n++;
            }
        }
        return n;
    }

    /** 极简 SQL 切分：去注释行，按分号切分（种子文件语句不含字符串内分号）。 */
    static List<String> splitSql(String raw) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String line : raw.split("\\r?\\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("--")) continue;
            cur.append(line).append('\n');
            if (t.endsWith(";")) {
                String s = cur.toString().trim();
                s = s.substring(0, s.length() - 1).trim();
                if (!s.isEmpty()) out.add(s);
                cur.setLength(0);
            }
        }
        String rest = cur.toString().trim();
        if (!rest.isEmpty()) out.add(rest);
        return out;
    }

    // ---------------- HTTP helpers ----------------
    private static long queryCount(String sparqlEndpoint, String query) throws Exception {
        String body = "query=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
        HttpURLConnection conn = open(sparqlEndpoint, "POST");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
        conn.setRequestProperty("Accept", "application/sparql-results+json");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        conn.setDoOutput(true);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(bytes);
        }
        int st = conn.getResponseCode();
        String resp = readAll(st >= 400 ? conn.getErrorStream() : conn.getInputStream());
        conn.disconnect();
        if (st < 200 || st >= 300) throw new IOException("SPARQL http=" + st);
        // 轻量解析：取 "value" : "<digits>"
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"value\"\\s*:\\s*\"([0-9]+)\"").matcher(resp);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }

    private static int httpStatus(String method, String url, String body, String contentType) throws Exception {
        HttpURLConnection conn = open(url, method);
        if (contentType != null) conn.setRequestProperty("Content-Type", contentType);
        if (body != null) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
        }
        int st = conn.getResponseCode();
        readAll(st >= 400 ? conn.getErrorStream() : conn.getInputStream());
        conn.disconnect();
        return st;
    }

    private static HttpURLConnection open(String url, String method) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection(Proxy.NO_PROXY);
        conn.setRequestMethod(method);
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(30000);
        return conn;
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toString(StandardCharsets.UTF_8);
        }
    }

    private static Map<String, String> parseOptions(String[] args) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 1; i < args.length; i++) {
            String a = args[i];
            if (!a.startsWith("--")) continue;
            String key = a.substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                m.put(key, args[++i]);
            } else {
                m.put(key, "true");
            }
        }
        return m;
    }

    private static String env(String k, String dflt) {
        String v = System.getenv(k);
        return (v == null || v.isBlank()) ? dflt : v;
    }

    private static PrintStream utf8(PrintStream fallback) {
        try {
            return new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8");
        } catch (Exception e) {
            return fallback;
        }
    }
}
