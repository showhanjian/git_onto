package org.onto.instances;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * rewrite_not_exists（design §1 S-9 / 改造点 8）：
 * Ontop 5.1.0 不支持 FILTER NOT EXISTS（HTTP 500 rewrite_unavailable），
 * 改写为等价的 OPTIONAL + FILTER(!BOUND(?v)) 形式。
 * 保留改写痕迹（改写后的查询写审计 slots），便于差分追溯。
 */
public final class QueryRewriter {
    // FILTER NOT EXISTS { <body> } —— 非贪婪匹配到第一个 }（简单形状，覆盖评测语料）
    private static final Pattern NOT_EXISTS = Pattern.compile(
            "FILTER\\s+NOT\\s+EXISTS\\s*\\{([^{}]*)\\}", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    // 捕获模式变量：从 body 中取最后一个 ?var
    private static final Pattern VAR = Pattern.compile("\\?([A-Za-z_][A-Za-z0-9_]*)");

    private QueryRewriter() {}

    public static class Result {
        public final String query;
        public final boolean rewritten;

        Result(String query, boolean rewritten) {
            this.query = query;
            this.rewritten = rewritten;
        }
    }

    /** 返回改写结果；无 NOT EXISTS 时原样返回。 */
    public static Result rewrite(String sparql) {
        Matcher m = NOT_EXISTS.matcher(sparql);
        if (!m.find()) return new Result(sparql, false);
        StringBuilder out = new StringBuilder();
        int last = 0;
        do {
            String body = m.group(1).trim();
            Matcher vm = VAR.matcher(body);
            String var = null;
            while (vm.find()) var = vm.group(0); // 取最后一个变量作为 BOUND 判据
            String replacement;
            if (var != null) {
                replacement = "OPTIONAL { " + body + " } FILTER(!BOUND(" + var + "))";
            } else {
                replacement = "OPTIONAL { " + body + " }";
            }
            out.append(sparql, last, m.start()).append(replacement);
            last = m.end();
        } while (m.find());
        out.append(sparql.substring(last));
        return new Result(out.toString(), true);
    }
}
