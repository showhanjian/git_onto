package org.onto.common;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JDBC 身份解析（design S-7 / §6.3 / 原型 identity.py 口径）：
 * - 角色只从令牌解析，绝不接受请求体自报 roles；
 * - 令牌查不到/停用 → 401 unauthorized；
 * - 令牌与 operatorId 不一致 → 401 unauthorized（防冒名）；
 * - 治理库不可用 → 503 dependency_unavailable；
 * - 本模块只说「谁」，不说「能不能」（判权交 ODRL/A-14）。
 * 数据源 t_user_token（onto 单库，onto_gov_app 只读账号）。
 */
public class IdentityResolver implements AutoCloseable {
    private final HikariDataSource ds;

    public IdentityResolver(DbConfig cfg) {
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(cfg.govJdbcUrl());
        hc.setUsername("onto_gov_app");
        hc.setPassword(cfg.require("ONTO_GOV_APP_PASSWORD"));
        hc.setDriverClassName("org.mariadb.jdbc.Driver");
        hc.setMaximumPoolSize(4);
        hc.setConnectionTimeout(5000);
        // 启动不因治理库暂不可达而崩溃：请求期连接失败统一映射 503 dependency_unavailable（T4-3 故障注入）
        hc.setInitializationFailTimeout(-1);
        hc.setPoolName("identity-pool");
        this.ds = new HikariDataSource(hc);
    }

    /** 仅用于单测注入数据源。 */
    IdentityResolver(HikariDataSource ds) {
        this.ds = ds;
    }

    public static class Principal {
        public final String userId;
        public final String name;
        public final String role;
        public final String org;
        public final String tokenJti;

        Principal(String userId, String name, String role, String org, String tokenJti) {
            this.userId = userId;
            this.name = name;
            this.role = role;
            this.org = org;
            this.tokenJti = tokenJti;
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", userId);
            m.put("name", name);
            m.put("role", role);
            m.put("org", org);
            m.put("tokenJti", tokenJti);
            return m;
        }
    }

    /** 按 JTI 解析主体；operatorId 非空时校验一致性。 */
    public Principal resolve(String tokenJti, String operatorId) {
        if (tokenJti == null || tokenJti.isEmpty()) {
            throw ApiException.unauthorized("缺少 tokenJti：角色只由令牌解析，不接受请求体 roles");
        }
        String sql = "SELECT user_id, display_name, role, org_code FROM t_user_token "
                + "WHERE token_jti=? AND status='active'";
        try (Connection c = ds.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, tokenJti);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw ApiException.unauthorized("令牌无效或已停用");
                }
                String uid = rs.getString(1);
                String name = rs.getString(2);
                String role = rs.getString(3);
                String org = rs.getString(4);
                if (operatorId != null && !operatorId.isEmpty() && !operatorId.equals(uid)) {
                    throw ApiException.unauthorized("令牌与操作者不一致：令牌属 " + uid + "，请求自称 " + operatorId);
                }
                return new Principal(uid, name, role, org, tokenJti);
            }
        } catch (SQLException e) {
            ErrorCode ec = ErrorCode.fromSqlError(e.getErrorCode());
            if (ec != ErrorCode.INTERNAL) {
                throw new ApiException(ec, "SQL 错误 " + e.getErrorCode() + ": " + e.getMessage());
            }
            throw ApiException.dependencyUnavailable("治理库不可用: " + e.getMessage());
        }
    }

    @Override
    public void close() {
        if (ds != null && !ds.isClosed()) ds.close();
    }
}
