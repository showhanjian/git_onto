package org.onto.instances;

import org.onto.common.ApiException;
import org.onto.common.DbConfig;
import org.onto.common.ErrorCode;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * 审计链写入（design §7.2）：经 onto_audit_app 调 onto.sp_audit_append（18 参数）。
 * 只追加，不重算哈希（哈希链由过程内部维护）。审计失败 → 503 dependency_unavailable，
 * 结果不返回（"写不进则不返回数据"）。
 */
public class AuditWriter {
    private final DbConfig cfg;
    private static final String TPL_VERSION = "v4.0.0";
    private static final String MAP_VERSION = "obda-8";

    public AuditWriter(DbConfig cfg) {
        this.cfg = cfg;
        try {
            Class.forName("org.mariadb.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            throw ApiException.dependencyUnavailable("MariaDB 驱动加载失败");
        }
    }

    /** 生成 26 位请求号（现网 regNo 口径，如 2EF8D53C5F9A4909A242171F70）。 */
    public static String newRequestId() {
        String u = UUID.randomUUID().toString().replace("-", "").toUpperCase();
        return u.substring(0, 26);
    }

    /** 追加一条审计事件；返回 seq_。 */
    public long append(String event, String requestId, String user, String role,
                       String sparql, String decision, String reason, int status,
                       int rows, int elapsedMs, String ip) {
        String sql = "CALL onto.sp_audit_append(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (Connection c = DriverManager.getConnection(
                cfg.govJdbcUrl(), "onto_audit_app",
                cfg.require("ONTO_AUDIT_APP_PASSWORD"));
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, event);         // register / result
            ps.setString(2, requestId);
            ps.setString(3, user == null ? "" : user);
            ps.setString(4, role == null ? "" : role);
            ps.setString(5, "RAW_SPARQL");  // template
            ps.setNull(6, java.sql.Types.LONGVARCHAR); // slots
            ps.setNull(7, java.sql.Types.LONGVARCHAR); // scope
            ps.setString(8, "");            // intent
            ps.setString(9, sparql == null ? "" : sparql);
            ps.setString(10, decision);     // allow / deny
            ps.setString(11, reason == null ? "" : reason.length() > 128 ? reason.substring(0, 128) : reason);
            ps.setInt(12, status);
            ps.setInt(13, rows);
            ps.setNull(14, java.sql.Types.CHAR); // digest
            ps.setInt(15, elapsedMs);
            ps.setString(16, MAP_VERSION);
            ps.setString(17, TPL_VERSION);
            ps.setString(18, ip == null ? "127.0.0.1" : ip);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getLong("seq_");
            }
            return -1;
        } catch (SQLException e) {
            ErrorCode ec = ErrorCode.fromSqlError(e.getErrorCode());
            throw new ApiException(ec, "审计写入失败(" + e.getErrorCode() + "): " + e.getMessage());
        }
    }
}
