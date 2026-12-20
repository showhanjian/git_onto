package org.onto.common;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * 数据库配置：从环境变量读取，环境变量缺失时回退读 conf/db.env（不入库）。
 * 键与 T1-1 db.env.example 一致：DB_URL / ONTO_RO_PASSWORD / ONTO_GOV_APP_PASSWORD 等。
 * 绝不写死口令。
 */
public final class DbConfig {
    private final Map<String, String> values;

    private DbConfig(Map<String, String> values) {
        this.values = values;
    }

    public static DbConfig load() {
        Map<String, String> m = new HashMap<>();
        // 环境变量优先
        for (String k : new String[]{"DB_URL", "DB_HOST", "DB_PORT", "DB_NAME",
                "ONTO_APP_PASSWORD", "ONTO_RO_PASSWORD", "ONTO_GOV_APP_PASSWORD", "ONTO_AUDIT_APP_PASSWORD"}) {
            String v = System.getenv(k);
            if (v != null && !v.isEmpty()) m.put(k, v);
        }
        // 回退 db.env：常见位置 conf/db.env（相对工作目录）
        Path env = Path.of("conf", "db.env");
        if (!Files.exists(env)) env = Path.of("onto", "conf", "db.env");
        if (Files.exists(env)) {
            try {
                for (String line : Files.readAllLines(env, StandardCharsets.UTF_8)) {
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith("#") || !t.contains("=")) continue;
                    int i = t.indexOf('=');
                    m.putIfAbsent(t.substring(0, i).trim(), t.substring(i + 1).trim());
                }
            } catch (IOException e) {
                throw ApiException.dependencyUnavailable("读取 db.env 失败: " + e.getMessage());
            }
        }
        return new DbConfig(m);
    }

    public String get(String key, String def) {
        return values.getOrDefault(key, def);
    }

    public String require(String key) {
        String v = values.get(key);
        if (v == null || v.isEmpty()) {
            throw ApiException.dependencyUnavailable("缺少配置项 " + key + "（环境变量或 conf/db.env）");
        }
        return v;
    }

    /** 治理库 JDBC URL（onto 单库 + onto_gov_app 账号）。 */
    public String govJdbcUrl() {
        String host = get("DB_HOST", "127.0.0.1");
        String port = get("DB_PORT", "3306");
        String db = get("DB_NAME", "onto");
        return "jdbc:mariadb://" + host + ":" + port + "/" + db
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai"
                // 容器不可达/暂停时连接与读操作有界（T4-3 故障注入：停容器 → 503，不悬挂）
                + "&connectTimeout=3000&socketTimeout=4000";
    }
}
