package org.onto.common;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数据库配置（N2：远端 MySQL 5.7）。
 *
 * 读取优先级（高 → 低）：
 *   1) 进程环境变量（DB_HOST/DB_PORT/DB_NAME/密码键…）
 *   2) ONTO_DB_ENV 指向的覆盖文件（测试 profile 用 conf/db.test.env，仅覆盖 DB_NAME=onto_test）
 *   3) conf/db.env（或 onto/conf/db.env，不入库；本地生成，含四账号随机口令与连接参数）
 *
 * 分库（双库）：
 *   - 平台库 = DB_NAME（默认 onto）：治理 4 表 + 审计 3 表 + t_action_log + t_ext_fact + 源宽表。
 *   - 业务库 = DB_NAME_BIZ（默认回落 DB_NAME，即未分库的单库形态）：t_project/t_event/t_voucher（VKG 投影）。
 *   - jdbcUrl()/govJdbcUrl()/dataSource() 仍指平台库，既有调用方零改动；
 *     仅 CardStore.createProject 用 bizDataSource() 写业务库。
 *   - 测试 profile：db.test.env 同时覆盖 DB_NAME=onto_test 与 DB_NAME_BIZ=onto_test（测试库保持单库合一）。
 *
 * 连接统一约定：
 *   - TLS：DB_SSL_MODE（trust / verify-ca / verify-full；空或 disable 关闭）
 *   - 会话时区固定 UTC（sessionVariables=time_zone='+00:00'）：本地 MariaDB 历史数据按 UTC 写入，
 *     远端 MySQL 服务器时区为 CST(+8)，必须按会话对齐，否则 NOW() 生成的审计时间与历史差 8 小时
 *   - 不写死口令；业务账号仅使用 onto_app / onto_ro / onto_gov_app / onto_audit_app。
 */
public final class DbConfig {
    private static final String[] KEYS = {
            "DB_URL", "DB_HOST", "DB_PORT", "DB_NAME", "DB_NAME_BIZ", "DB_SSL_MODE",
            "DB_CONNECT_TIMEOUT", "DB_SOCKET_TIMEOUT",
            "ONTO_APP_PASSWORD", "ONTO_RO_PASSWORD", "ONTO_GOV_APP_PASSWORD", "ONTO_AUDIT_APP_PASSWORD"
    };

    /** 进程内连接池缓存（key = jdbcUrl|user），避免每次 DbConfig.load() 重复建池。 */
    private static final Map<String, HikariDataSource> POOLS = new ConcurrentHashMap<>();

    private final Map<String, String> values;

    private DbConfig(Map<String, String> values) {
        this.values = values;
    }

    public static DbConfig load() {
        Map<String, String> m = new HashMap<>();
        // 3) 基础：conf/db.env（从当前目录向上逐级查找，兼容 Maven 模块目录/脚本子目录启动）
        Path env = resolveBaseEnv();
        if (env != null) readEnvFile(env, m, true);
        // 2) 覆盖：ONTO_DB_ENV（测试 profile；文件缺失必须显式失败，避免误连生产库）
        String overlay = System.getenv("ONTO_DB_ENV");
        if (overlay != null && !overlay.isBlank()) {
            Path ov = resolveOverlay(overlay.trim());
            if (ov == null) {
                throw new IllegalStateException("ONTO_DB_ENV 指向的文件不存在: " + overlay);
            }
            readEnvFile(ov, m, false);
        }
        // 1) 最高：进程环境变量
        for (String k : KEYS) {
            String v = System.getenv(k);
            if (v != null && !v.isEmpty()) m.put(k, v);
        }
        return new DbConfig(m);
    }

    /** 自当前工作目录向上查找 conf/db.env 或 onto/conf/db.env（仓库任意子目录均可定位）。 */
    private static Path resolveBaseEnv() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path a = dir.resolve("conf").resolve("db.env");
            if (Files.isRegularFile(a)) return a;
            Path b = dir.resolve("onto").resolve("conf").resolve("db.env");
            if (Files.isRegularFile(b)) return b;
        }
        return null;
    }

    private static Path resolveOverlay(String p) {
        Path path = Path.of(p);
        if (Files.isRegularFile(path)) return path;
        Path underOnto = Path.of("onto").resolve(p);
        if (Files.isRegularFile(underOnto)) return underOnto;
        Path underConf = Path.of("onto", "conf").resolve(p);
        if (Files.isRegularFile(underConf)) return underConf;
        Path underConf2 = Path.of("conf").resolve(p);
        if (Files.isRegularFile(underConf2)) return underConf2;
        return null;
    }

    private static void readEnvFile(Path file, Map<String, String> m, boolean putIfAbsent) {
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#") || !t.contains("=")) continue;
                int i = t.indexOf('=');
                String k = t.substring(0, i).trim();
                String v = t.substring(i + 1).trim();
                if (putIfAbsent) m.putIfAbsent(k, v);
                else m.put(k, v);
            }
        } catch (IOException e) {
            throw ApiException.dependencyUnavailable("读取数据库配置失败(" + file + "): " + e.getMessage());
        }
    }

    public String get(String key, String def) {
        String v = values.get(key);
        return (v == null || v.isEmpty()) ? def : v;
    }

    public String require(String key) {
        String v = values.get(key);
        if (v == null || v.isEmpty()) {
            throw ApiException.dependencyUnavailable("缺少配置项 " + key + "（环境变量或 conf/db.env）");
        }
        return v;
    }

    /** 业务 JDBC URL（含 TLS、超时、会话 UTC）。 */
    public String jdbcUrl() {
        return jdbcUrl(get("DB_NAME", "onto"));
    }

    /** 指定默认库名的 JDBC URL；db 为空表示不选库（服务端运维连接）。 */
    public String jdbcUrl(String db) {
        String host = get("DB_HOST", "127.0.0.1");
        String port = get("DB_PORT", "3306");
        String connTimeout = get("DB_CONNECT_TIMEOUT", "3000");
        String sockTimeout = get("DB_SOCKET_TIMEOUT", "4000");
        StringBuilder sb = new StringBuilder("jdbc:mariadb://").append(host).append(':').append(port).append('/');
        if (db != null && !db.isEmpty()) sb.append(db);
        sb.append("?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai")
                .append("&connectTimeout=").append(connTimeout)
                .append("&socketTimeout=").append(sockTimeout)
                // 历史数据与审计哈希链按 UTC 写入：会话时区固定 +00:00（驱动原样拼入 SET 语句，无需 URL 编码）
                .append("&sessionVariables=time_zone='+00:00'");
        String ssl = get("DB_SSL_MODE", "");
        if (!ssl.isEmpty() && !"disable".equalsIgnoreCase(ssl)) {
            sb.append("&sslMode=").append(ssl);
        }
        return sb.toString();
    }

    /** 业务库名：缺省回落 DB_NAME（单库形态），分库时由 DB_NAME_BIZ 指定（如 pmg）。 */
    public String bizDbName() {
        return get("DB_NAME_BIZ", get("DB_NAME", "onto"));
    }

    /** 业务库 JDBC URL（VKG 投影业务事实：t_project/t_event/t_voucher）。 */
    public String bizJdbcUrl() {
        return jdbcUrl(bizDbName());
    }

    /** 兼容旧调用名：治理库 JDBC URL（平台库 + onto_gov_app 账号）。 */
    public String govJdbcUrl() {
        return jdbcUrl();
    }

    /** 供运维/诊断连接服务端（不选库）。 */
    public String serverJdbcUrl() {
        return jdbcUrl("");
    }

    /** 直接建立连接（含 TLS 与会话 UTC，参数已在 URL 中）。 */
    public Connection connect(String user, String password) throws SQLException {
        return DriverManager.getConnection(jdbcUrl(), user, password);
    }

    /**
     * 获取业务账号的 Hikari 连接池（进程内按 URL+账号复用）。
     * 启动不因数据库暂不可达而崩溃（initializationFailTimeout=-1），请求期失败统一映射 503。
     */
    public HikariDataSource dataSource(String user, String pwdKey, int maxPoolSize) {
        return pool(jdbcUrl(), user, pwdKey, maxPoolSize);
    }

    /** 业务库连接池（分库后写 t_project/t_event/t_voucher）；单库形态等价于 dataSource()。 */
    public HikariDataSource bizDataSource(String user, String pwdKey, int maxPoolSize) {
        return pool(bizJdbcUrl(), user, pwdKey, maxPoolSize);
    }

    private HikariDataSource pool(String url, String user, String pwdKey, int maxPoolSize) {
        String key = url + "|" + user;
        return POOLS.computeIfAbsent(key, k -> {
            HikariConfig hc = new HikariConfig();
            hc.setJdbcUrl(url);
            hc.setUsername(user);
            hc.setPassword(require(pwdKey));
            hc.setDriverClassName("org.mariadb.jdbc.Driver");
            hc.setMaximumPoolSize(Math.max(1, maxPoolSize));
            hc.setMinimumIdle(1);
            hc.setConnectionTimeout(5000);
            hc.setValidationTimeout(3000);
            hc.setIdleTimeout(60000);
            hc.setMaxLifetime(600000);
            hc.setInitializationFailTimeout(-1);
            hc.setPoolName("onto-" + user + "-pool");
            return new HikariDataSource(hc);
        });
    }
}
