package org.onto.instances;

import com.zaxxer.hikari.HikariDataSource;
import org.onto.common.DbConfig;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 闸门运行参数（on t_gate_config，经 onto_gov_app 只读；与原型 gate_config 口径一致）。
 * 读取失败时回退默认值（scope_mode=off / max_rows=200），不因配置表抖动改变默认放行策略。
 */
public class GateConfig {
    private final DbConfig cfg;
    private final HikariDataSource ds;

    public GateConfig(DbConfig cfg) {
        this.cfg = cfg;
        this.ds = cfg.dataSource("onto_gov_app", "ONTO_GOV_APP_PASSWORD", 2);
    }

    public Map<String, String> all() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("scope_mode", "off");
        m.put("max_rows", "200");
        m.put("reg_ttl_sec", "300");
        String sql = "SELECT cfg_key, cfg_value FROM t_gate_config";
        try (Connection c = ds.getConnection();
             PreparedStatement ps = c.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) m.put(rs.getString(1), rs.getString(2));
        } catch (SQLException ignored) {
            // 回退默认值（与原型一致）
        }
        return m;
    }

    /** scope_mode（行级范围开关）：on 即对自由 SPARQL 拒绝，避免静默放行。 */
    public boolean scopeModeOn() {
        return "on".equalsIgnoreCase(all().getOrDefault("scope_mode", "off"));
    }
}
