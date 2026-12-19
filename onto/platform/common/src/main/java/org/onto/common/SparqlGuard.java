package org.onto.common;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SPARQL 形态判定（T1/T2 共用，忠实移植自原型 graphdb/common/sparql_guard.py）。
 * 只做「能不能安全执行」的形状判断，不解析语法、不做谓词白名单：
 *   analyze(sparql)         → 空 / 多条 / 非 SELECT 判定（query_empty / query_not_single / query_not_select）
 *   ensureLimit(sparql, n)  → 未写 LIMIT 时补默认上限
 * 先清注释、抹掉字符串与 IRI 内容（保留分隔符），再按顶层分号分句，
 * 使谓宾 `;`、`separator=";"`、IRI 内 `;` 不被误判。
 */
public final class SparqlGuard {
    private SparqlGuard() {}

    // 前缀名可省略（默认命名空间 `PREFIX : <...>`，PoC E01/E02 模板即此写法）
    private static final Pattern PREFIX_DECL = Pattern.compile(
            "^(?:PREFIX\\s+(?:[A-Za-z_][\\w.-]*)?:\\s*<[^>]*>|BASE\\s*<[^>]*>)\\s*",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern HAS_LIMIT = Pattern.compile("\\bLIMIT\\s+\\d+", Pattern.CASE_INSENSITIVE);

    /** 判定结果：code 为 null 表示放行。 */
    public record AnalyzeResult(boolean ok, String code, String detail) {}

    public static AnalyzeResult analyze(String sparql) {
        if (sparql == null || sparql.trim().isEmpty()) {
            return new AnalyzeResult(false, "query_empty", "sparql 为空");
        }
        List<String> parts = statements(blank(sparql));
        if (parts.isEmpty()) {
            return new AnalyzeResult(false, "query_empty", "sparql 为空（仅注释）");
        }
        if (parts.size() > 1) {
            return new AnalyzeResult(false, "query_not_single",
                    "检出 " + parts.size() + " 条语句，只接受 1 条");
        }
        String kw = firstKeyword(parts.get(0));
        if (!"SELECT".equals(kw)) {
            return new AnalyzeResult(false, "query_not_select",
                    "首关键字为 " + (kw.isEmpty() ? "（空）" : kw) + "，只接受 SELECT");
        }
        return new AnalyzeResult(true, null, null);
    }

    /** 守卫入口：不合法时抛 ApiException（对应 400 具名错误码）。返回原查询便于链式。 */
    public static String requireSelect(String sparql) {
        AnalyzeResult r = analyze(sparql);
        if (!r.ok()) {
            switch (r.code()) {
                case "query_empty":
                    throw new ApiException(ErrorCode.QUERY_EMPTY, r.detail());
                case "query_not_single":
                    throw new ApiException(ErrorCode.QUERY_NOT_SINGLE, r.detail());
                default:
                    throw new ApiException(ErrorCode.QUERY_NOT_SELECT, r.detail());
            }
        }
        return sparql;
    }

    /** 兼容旧名（组合守卫 = 单条 + 只读 = 仅 SELECT）。 */
    public static String guard(String sparql) {
        return requireSelect(sparql);
    }

    /** 兼容旧名：只读守卫即要求首关键字 SELECT。 */
    public static String requireReadOnly(String sparql) {
        return requireSelect(sparql);
    }

    /** 兼容旧名：单条守卫。 */
    public static String requireSingle(String sparql) {
        return requireSelect(sparql);
    }

    public static boolean hasLimit(String sparql) {
        return HAS_LIMIT.matcher(blank(sparql == null ? "" : sparql)).find();
    }

    /** 未写 LIMIT 时补默认上限；已写则原样返回。 */
    public static String ensureLimit(String sparql, int n) {
        String q = sparql == null ? "" : sparql.stripTrailing();
        if (q.endsWith(";")) {
            q = q.substring(0, q.length() - 1).stripTrailing();
        }
        if (hasLimit(q)) {
            return q;
        }
        return q + "\nLIMIT " + n;
    }

    /** 清空注释、抹掉字符串与 IRI 内容，保留分隔符。 */
    static String blank(String s) {
        StringBuilder out = new StringBuilder();
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '#') {
                int j = s.indexOf('\n', i);
                if (j < 0) break;
                i = j;
                continue;
            }
            if (i + 3 <= n && ("\"\"\"".equals(s.substring(i, i + 3)) || "'''".equals(s.substring(i, i + 3)))) {
                String q = s.substring(i, i + 3);
                int j = s.indexOf(q, i + 3);
                j = j < 0 ? n : j + 3;
                out.append(q).append(" ".repeat(Math.max(0, j - i - 6))).append(q);
                i = j;
                continue;
            }
            if (c == '"' || c == '\'') {
                int j = i + 1;
                while (j < n) {
                    if (s.charAt(j) == '\\') {
                        j += 2;
                        continue;
                    }
                    if (s.charAt(j) == c) break;
                    j++;
                }
                out.append(c).append(" ".repeat(Math.max(0, j - i - 1))).append(c);
                i = j + 1;
                continue;
            }
            if (c == '<' && i + 1 < n && s.charAt(i + 1) != '=' && s.charAt(i + 1) != ' ') {
                int j = s.indexOf('>', i + 1);
                if (j > 0 && s.substring(i, j).indexOf('\n') < 0) {
                    out.append('<').append(" ".repeat(j - i - 1)).append('>');
                    i = j + 1;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /** 按顶层 ';' 分句（花括号/圆括号内的 ';' 不算分句）。 */
    static List<String> statements(String blanked) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < blanked.length(); i++) {
            char c = blanked.charAt(i);
            if (c == '{' || c == '(') depth++;
            else if (c == '}' || c == ')') depth = Math.max(0, depth - 1);
            if (c == ';' && depth == 0) {
                String p = cur.toString().strip();
                if (!p.isEmpty()) parts.add(p);
                cur.setLength(0);
                continue;
            }
            cur.append(c);
        }
        String p = cur.toString().strip();
        if (!p.isEmpty()) parts.add(p);
        return parts;
    }

    /** 跳过前导 PREFIX/BASE 声明后的首个关键字（大写）。 */
    static String firstKeyword(String stmt) {
        String s = stmt;
        while (true) {
            Matcher m = PREFIX_DECL.matcher(s);
            if (!m.find()) break;
            s = s.substring(m.end());
        }
        Matcher kw = Pattern.compile("^[A-Za-z]+").matcher(s.stripLeading());
        return kw.find() ? kw.group().toUpperCase() : "";
    }
}
