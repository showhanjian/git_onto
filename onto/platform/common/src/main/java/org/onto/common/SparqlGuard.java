package org.onto.common;

import java.util.regex.Pattern;

/**
 * SPARQL 守卫（design §6.3 / 改造点）：单条检查 + 只读检查。
 * - 单条：禁止多个查询/更新串接（防注入多条）。
 * - 只读：拒绝更新类关键字（INSERT/DELETE/CLEAR/DROP/CREATE/LOAD/WITH/UPDATE/
 *   ADD/COPY/MOVE/GRAPH），用于 def 与 vkg 的只读查询入口。
 * 违规 → ApiException(400, query_invalid)。
 */
public final class SparqlGuard {
    private static final Pattern UPDATE_KW = Pattern.compile(
            "\\b(INSERT|DELETE|CLEAR|DROP|CREATE|LOAD|WITH|UPDATE|ADD|COPY|MOVE|GRAPH)\\b",
            Pattern.CASE_INSENSITIVE);
    // 分号在非字符串字面量中出现视为多条嫌疑（简化：仅检测 "; " 后接关键字，避免过度拒绝）
    private static final Pattern MULTI = Pattern.compile(
            ";\\s*(SELECT|ASK|CONSTRUCT|DESCRIBE|INSERT|DELETE|WITH|CLEAR|DROP)\\b",
            Pattern.CASE_INSENSITIVE);

    private SparqlGuard() {}

    /** 只读守卫：拒绝更新类关键字。返回原查询（便于链式调用）。 */
    public static String requireReadOnly(String sparql) {
        checkBase(sparql);
        if (UPDATE_KW.matcher(sparql).find()) {
            throw ApiException.queryInvalid("只读查询不接受更新类关键字（INSERT/DELETE/CLEAR 等）");
        }
        return sparql;
    }

    /** 单条守卫：拒绝明显的多语句串接。 */
    public static String requireSingle(String sparql) {
        checkBase(sparql);
        if (MULTI.matcher(sparql).find()) {
            throw ApiException.queryInvalid("一次只接受一条 SPARQL 查询");
        }
        return sparql;
    }

    /** 组合守卫（只读 + 单条），服务入口统一调用。 */
    public static String guard(String sparql) {
        return requireSingle(requireReadOnly(sparql));
    }

    private static void checkBase(String sparql) {
        if (sparql == null || sparql.trim().isEmpty()) {
            throw ApiException.queryInvalid("sparql 不能为空");
        }
    }
}
