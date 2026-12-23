package org.onto.admin;

import org.onto.common.DbConfig;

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
 * N2 数据库运维子命令（把原先 docker exec mariadb 的能力迁到 JDBC，不依赖本地容器）：
 *   db-ping            以业务账号做 TCP+TLS+认证+SELECT 1 探测（脚本就绪门禁/健康检查用）
 *   db-run             执行 SQL 文件或语句（支持 DELIMITER 存储过程块、引号/注释感知切分），输出结果集 TSV
 *   db-provision-test  从生产库复制 schema+数据到测试库（用于 mvn test 隔离，ji 拒绝覆盖生产库）
 * 口令一律来自环境变量 / conf/db.env，不写死、不打印。
 */
final class DbAdmin {
    private DbAdmin() {}

    static int ping(Map<String, String> opts) {
        DbConfig cfg = DbConfig.load();
        String user = opts.getOrDefault("user", "onto_gov_app");
        String pwdKey = opts.getOrDefault("password-env", "ONTO_GOV_APP_PASSWORD");
        String pwd = resolvePassword(opts, user, pwdKey, cfg);
        if (pwd == null) {
            System.out.println("FAIL 缺少口令（" + pwdKey + "）");
            return 2;
        }
        long t0 = System.nanoTime();
        try (Connection c = DriverManager.getConnection(cfg.jdbcUrl(), user, pwd);
             Statement st = c.createStatement()) {
            String ver, tz, db;
            try (ResultSet rs = st.executeQuery("SELECT VERSION(), @@session.time_zone, DATABASE()")) {
                rs.next();
                ver = rs.getString(1);
                tz = rs.getString(2);
                db = rs.getString(3);
            }
            String cipher = "";
            try (ResultSet rs = st.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_cipher'")) {
                if (rs.next()) cipher = rs.getString(2);
            }
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            System.out.println("OK version=" + ver + " tz=" + tz + " db=" + db
                    + " cipher=" + (cipher == null || cipher.isEmpty() ? "off" : cipher)
                    + " rttMs=" + ms + " host=" + cfg.get("DB_HOST", "") + ":" + cfg.get("DB_PORT", ""));
            return 0;
        } catch (Exception e) {
            System.out.println("FAIL " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return 1;
        }
    }

    static int runSql(Map<String, String> opts) {
        String file = opts.get("file");
        String sql = opts.get("sql");
        String user = opts.getOrDefault("user", "root");
        DbConfig cfg = DbConfig.load();
        String pwdKey = opts.get("password-env");
        if (pwdKey == null) pwdKey = "root".equals(user) ? "DB_ROOT_PASSWORD" : null;
        String pwd = resolvePassword(opts, user, pwdKey, cfg);
        if (pwd == null) {
            System.out.println("ERROR 缺少口令（root 默认读环境变量 DB_ROOT_PASSWORD；其他账号用 --password-env）");
            return 2;
        }
        String raw;
        try {
            if (file != null) raw = Files.readString(Path.of(file), StandardCharsets.UTF_8);
            else if (sql != null) raw = sql;
            else {
                System.out.println("ERROR db-run 需要 --file 或 --sql");
                return 2;
            }
        } catch (Exception e) {
            System.out.println("ERROR 读取 SQL 失败: " + e.getMessage());
            return 2;
        }
        String database = opts.get("database");
        String url = (database == null || database.isBlank()) ? cfg.serverJdbcUrl() : cfg.jdbcUrl(database.trim());
        List<String> stmts = new SqlScript().split(raw);
        try (Connection c = DriverManager.getConnection(url, user, pwd)) {
            for (int i = 0; i < stmts.size(); i++) {
                try (Statement st = c.createStatement()) {
                    boolean hasRs = st.execute(stmts.get(i));
                    if (hasRs) {
                        try (ResultSet rs = st.getResultSet()) {
                            printTsv(rs);
                        }
                    }
                } catch (SQLException e) {
                    System.out.println("ERROR stmt#" + i + " errno=" + e.getErrorCode()
                            + " sqlState=" + e.getSQLState() + " msg=" + e.getMessage());
                    return 1;
                }
            }
            return 0;
        } catch (Exception e) {
            System.out.println("ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return 1;
        }
    }

    private static void printTsv(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        int cols = md.getColumnCount();
        StringBuilder sb = new StringBuilder();
        while (rs.next()) {
            sb.setLength(0);
            for (int i = 1; i <= cols; i++) {
                if (i > 1) sb.append('\t');
                Object v = rs.getObject(i);
                sb.append(v == null ? "NULL" : String.valueOf(v));
            }
            System.out.println(sb);
        }
    }

    static int provisionTest(Map<String, String> opts) {
        String source = opts.getOrDefault("source", "onto");
        String target = opts.getOrDefault("target", "onto_test");
        if (!source.matches("[A-Za-z0-9_]+") || !target.matches("[A-Za-z0-9_]+")) {
            System.out.println("ERROR 非法库名");
            return 2;
        }
        if (source.equals(target) || !target.endsWith("_test") || source.endsWith("_test")) {
            System.out.println("ERROR 仅允许 源非 _test库 → 目标 *_test 库（拒绝覆盖生产库）");
            return 2;
        }
        Path schemaDir = findSchemaDir(opts.get("schema-dir"));
        if (schemaDir == null) {
            System.out.println("ERROR 未找到 schema 目录（可用 --schema-dir 指定）");
            return 2;
        }
        String[] schemaFiles = {"01-business.sql", "02-governance.sql", "03-audit.sql", "04-check-triggers.sql"};
        for (String f : schemaFiles) {
            if (!Files.isRegularFile(schemaDir.resolve(f))) {
                System.out.println("ERROR 缺少 schema 文件: " + schemaDir.resolve(f));
                return 2;
            }
        }
        String user = opts.getOrDefault("user", "root");
        DbConfig cfg = DbConfig.load();
        String pwd = resolvePassword(opts, user, opts.get("password-env"), cfg);
        if (pwd == null) {
            System.out.println("ERROR 缺少口令（DB_ROOT_PASSWORD）");
            return 2;
        }
        String[] tables = {"t_project", "t_event", "t_voucher", "t_ext_fact", "t_action_log",
                "bkn_project_test", "t_user_token", "t_query_role", "t_gate_config", "t_authz_scope",
                "t_query_log", "t_audit_head", "t_audit_anchor"};
        try (Connection c = DriverManager.getConnection(cfg.serverJdbcUrl(), user, pwd)) {
            exec(c, "DROP DATABASE IF EXISTS `" + target + "`");
            exec(c, "CREATE DATABASE `" + target + "` CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci");
            exec(c, "USE `" + target + "`");
            for (String f : schemaFiles) {
                List<String> stmts = new SqlScript().split(Files.readString(schemaDir.resolve(f), StandardCharsets.UTF_8));
                for (String s : stmts) exec(c, s);
                System.out.println("[schema] " + f + " statements=" + stmts.size());
            }
            // 数据复制（单服务器内 INSERT ... SELECT；遵循 FK 顺序）
            for (String t : tables) {
                exec(c, "INSERT INTO `" + target + "`.`" + t + "` SELECT * FROM `" + source + "`.`" + t + "`");
                long sc = count(c, source, t), tc = count(c, target, t);
                System.out.println("[data] " + t + " source=" + sc + " target=" + tc);
                if (sc != tc) {
                    System.out.println("ERROR 数据行数不一致: " + t);
                    return 1;
                }
            }
            // 自增计数与源库对齐
            Map<String, Long> ai = new LinkedHashMap<>();
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT TABLE_NAME, AUTO_INCREMENT FROM information_schema.TABLES "
                         + "WHERE TABLE_SCHEMA='" + source + "' AND AUTO_INCREMENT IS NOT NULL")) {
                while (rs.next()) ai.put(rs.getString(1), rs.getLong(2));
            }
            for (Map.Entry<String, Long> e : ai.entrySet()) {
                if (!e.getKey().matches("[A-Za-z0-9_]+")) continue;
                exec(c, "ALTER TABLE `" + target + "`.`" + e.getKey() + "` AUTO_INCREMENT = " + e.getValue());
            }
            System.out.println("PROVISION OK source=" + source + " target=" + target
                    + " schemaDir=" + schemaDir.toAbsolutePath().normalize());
            return 0;
        } catch (Exception e) {
            System.out.println("ERROR " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return 1;
        }
    }

    private static Path findSchemaDir(String explicit) {
        List<Path> cands = new ArrayList<>();
        if (explicit != null && !explicit.isBlank()) cands.add(Path.of(explicit));
        cands.add(Path.of("onto", "db", "schema"));
        cands.add(Path.of("db", "schema"));
        cands.add(Path.of("..", "db", "schema"));
        cands.add(Path.of("..", "..", "db", "schema"));
        for (Path p : cands) {
            if (Files.isDirectory(p) && Files.isRegularFile(p.resolve("01-business.sql"))) return p;
        }
        return null;
    }

    private static void exec(Connection c, String sql) throws SQLException {
        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }

    private static long count(Connection c, String db, String table) throws SQLException {
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM `" + db + "`.`" + table + "`")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static String resolvePassword(Map<String, String> opts, String user, String pwdKey, DbConfig cfg) {
        String pwd = opts.get("password");
        if (pwd != null && !pwd.isBlank()) return pwd;
        String key = pwdKey;
        if (key == null) key = "root".equals(user) ? "DB_ROOT_PASSWORD" : null;
        if (key == null) return null;
        String v = System.getenv(key);
        if (v != null && !v.isBlank()) return v;
        v = cfg.get(key, null);
        return (v != null && !v.isBlank()) ? v : null;
    }

    /**
     * SQL 脚本切分：识别 DELIMITER 指令、单/双/反引号字符串、-- / # / 块注释，按当前定界符切句。
     * 用于 schema 脚本（含 DELIMITER $$ 存储过程/触发器块）与授权/校验脚本。
     */
    static final class SqlScript {
        List<String> split(String raw) {
            List<String> out = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            String delim = ";";
            int i = 0, n = raw.length();
            while (i < n) {
                boolean lineStart = (i == 0 || raw.charAt(i - 1) == '\n');
                if (lineStart) {
                    int j = i;
                    while (j < n && (raw.charAt(j) == ' ' || raw.charAt(j) == '\t')) j++;
                    if (regionMatchesIC(raw, j, "DELIMITER")) {
                        int k = j + "DELIMITER".length();
                        if (k < n && (raw.charAt(k) == ' ' || raw.charAt(k) == '\t')) {
                            while (k < n && (raw.charAt(k) == ' ' || raw.charAt(k) == '\t')) k++;
                            int e = k;
                            while (e < n && !Character.isWhitespace(raw.charAt(e))) e++;
                            String d = raw.substring(k, e).trim();
                            int le = raw.indexOf('\n', e);
                            i = le < 0 ? n : le + 1;
                            if (!d.isEmpty()) delim = d;
                            cur.setLength(0);
                            continue;
                        }
                    }
                }
                char ch = raw.charAt(i);
                if (ch == '-' && i + 1 < n && raw.charAt(i + 1) == '-'
                        && (i + 2 >= n || Character.isWhitespace(raw.charAt(i + 2)))) {
                    int le = raw.indexOf('\n', i);
                    i = le < 0 ? n : le;
                    continue;
                }
                if (ch == '#') {
                    int le = raw.indexOf('\n', i);
                    i = le < 0 ? n : le;
                    continue;
                }
                if (ch == '/' && i + 1 < n && raw.charAt(i + 1) == '*') {
                    int ce = raw.indexOf("*/", i + 2);
                    i = ce < 0 ? n : ce + 2;
                    cur.append(' ');
                    continue;
                }
                if (ch == '\'' || ch == '"' || ch == '`') {
                    char q = ch;
                    cur.append(ch);
                    i++;
                    while (i < n) {
                        char c2 = raw.charAt(i);
                        cur.append(c2);
                        if (c2 == '\\' && q != '`' && i + 1 < n) {
                            cur.append(raw.charAt(i + 1));
                            i += 2;
                            continue;
                        }
                        i++;
                        if (c2 == q) {
                            if (i < n && raw.charAt(i) == q) { // 转义的双写引号
                                cur.append(q);
                                i++;
                                continue;
                            }
                            break;
                        }
                    }
                    continue;
                }
                if (raw.startsWith(delim, i)) {
                    String s = cur.toString().trim();
                    if (!s.isEmpty()) out.add(s);
                    cur.setLength(0);
                    i += delim.length();
                    continue;
                }
                cur.append(ch);
                i++;
            }
            String rest = cur.toString().trim();
            if (!rest.isEmpty()) out.add(rest);
            return out;
        }

        private static boolean regionMatchesIC(String s, int off, String sub) {
            return off + sub.length() <= s.length() && s.regionMatches(true, off, sub, 0, sub.length());
        }
    }
}
