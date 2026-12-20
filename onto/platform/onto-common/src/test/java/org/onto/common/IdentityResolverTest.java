package org.onto.common;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.*;

/** T3-1b：身份解析（真库）+ SQL 异常映射（1062/1142/1644）。 */
class IdentityResolverTest {

    private HikariDataSource ds() {
        DbConfig cfg = DbConfig.load();
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(cfg.govJdbcUrl());
        hc.setUsername("onto_gov_app");
        hc.setPassword(cfg.require("ONTO_GOV_APP_PASSWORD"));
        hc.setDriverClassName("org.mariadb.jdbc.Driver");
        hc.setMaximumPoolSize(2);
        return new HikariDataSource(hc);
    }

    @Test
    void resolveByRealToken() {
        // 取一个 active 令牌对应的 user_id 与 role，验证解析一致
        HikariDataSource ds = ds();
        try (Connection c = ds.getConnection();
             Statement st = c.createStatement();
             java.sql.ResultSet rs = st.executeQuery(
                     "SELECT token_jti, user_id, role FROM t_user_token WHERE status='active' ORDER BY user_id LIMIT 1")) {
            assertTrue(rs.next(), "onto 库应有 active 令牌");
            String jti = rs.getString(1), uid = rs.getString(2), role = rs.getString(3);
            try (IdentityResolver r = new IdentityResolver(ds)) {
                IdentityResolver.Principal p = r.resolve(jti, uid);
                assertEquals(uid, p.userId);
                assertEquals(role, p.role);
                assertEquals(jti, p.tokenJti);
            }
        } catch (SQLException e) {
            fail("DB 查询失败: " + e.getMessage());
        } finally {
            ds.close();
        }
    }

    @Test
    void resolveRejectsMismatchOperator() {
        HikariDataSource ds = ds();
        try (Connection c = ds.getConnection();
             Statement st = c.createStatement();
             java.sql.ResultSet rs = st.executeQuery(
                     "SELECT token_jti FROM t_user_token WHERE status='active' ORDER BY user_id LIMIT 1")) {
            assertTrue(rs.next());
            String jti = rs.getString(1);
            try (IdentityResolver r = new IdentityResolver(ds)) {
                ApiException e = assertThrows(ApiException.class, () -> r.resolve(jti, "__wrong_operator__"));
                assertEquals(ErrorCode.UNAUTHORIZED, e.error());
            }
        } catch (SQLException e) {
            fail("DB 查询失败: " + e.getMessage());
        } finally {
            ds.close();
        }
    }

    @Test
    void resolveRejectsMissingToken() {
        HikariDataSource ds = ds();
        try (IdentityResolver r = new IdentityResolver(ds)) {
            ApiException e = assertThrows(ApiException.class, () -> r.resolve(null, null));
            assertEquals(ErrorCode.UNAUTHORIZED, e.error());
        } finally {
            ds.close();
        }
    }

    @Test
    void sqlErrnoMappingCoversThreeClasses() {
        // 1062 幂等 / 1142 权限 / 1644 审计拒改
        assertEquals(409, ErrorCode.fromSqlError(1062).httpStatus());
        assertEquals("idempotent_conflict", ErrorCode.fromSqlError(1062).code());
        assertEquals(503, ErrorCode.fromSqlError(1142).httpStatus());
        assertEquals("audit_rejected", ErrorCode.fromSqlError(1644).code());
    }
}
