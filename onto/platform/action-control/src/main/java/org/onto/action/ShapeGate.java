package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import org.onto.common.SparqlHttpClient;

import java.util.*;
import java.util.regex.Pattern;

/**
 * G3 ShaclGate（自研，不用 jena-shacl）：原样移植 4 类形状判据。
 * 从本体加载 sh:NodeShape 的 sh:property（hasValue/minCount/maxCount/enum）与
 * sh:sparql（sh:select，含 $this 占位），按动作 guards 逐形状取证，返回 failures[]。
 * 取证用 Ontop vkg 端点；NOT EXISTS 改写为 OPTIONAL+!BOUND（design §1 S-9）。
 */
public class ShapeGate {
    private static final String PREFIX =
            "PREFIX pm: <http://example.org/pmg#> PREFIX sh: <http://www.w3.org/ns/shacl#> "
                    + "PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> "
                    + "PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> ";
    private static final String Q_PROP = PREFIX + """
            SELECT ?shape ?slabel ?msg ?path ?hasValue ?minC ?maxC
             (GROUP_CONCAT(DISTINCT ?enumV; separator="|") AS ?enum)
            WHERE {
              ?shape a sh:NodeShape ; sh:property ?ps .
              ?ps sh:path ?path .
              OPTIONAL { ?shape rdfs:label ?slabel }
              OPTIONAL { ?ps sh:message ?msg }
              OPTIONAL { ?ps sh:hasValue ?hv . BIND(REPLACE(STR(?hv), "^.*#", "") AS ?hasValue) }
              OPTIONAL { ?ps sh:minCount ?minC }
              OPTIONAL { ?ps sh:maxCount ?maxC }
              OPTIONAL { ?ps sh:in ?l . ?l rdf:rest*/rdf:first ?ev .
                         BIND(REPLACE(STR(?ev), "^.*#", "") AS ?enumV) }
            }
            GROUP BY ?shape ?slabel ?msg ?path ?hasValue ?minC ?maxC ORDER BY ?shape""";
    private static final String Q_SPARQL = PREFIX + """
            SELECT ?shape ?slabel ?msg ?sel WHERE {
              ?shape a sh:NodeShape ; sh:sparql ?sp .
              ?sp sh:select ?sel .
              OPTIONAL { ?shape rdfs:label ?slabel }
              OPTIONAL { ?sp sh:message ?msg }
            } ORDER BY ?shape ?msg""";
    private static final Pattern NOT_EXISTS = Pattern.compile(
            "FILTER\\s+NOT\\s+EXISTS\\s*\\{([^{}]*)\\}", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private final Map<String, List<Rule>> rules = new LinkedHashMap<>();
    private final Map<String, String> labels = new LinkedHashMap<>();
    private final SparqlHttpClient vkg;

    public static class Rule {
        String kind;      // sparql / hasValue / maxCount0 / minCount1
        String select;
        String path;
        String expect;
        String msg;
        Set<String> enums = new HashSet<>();
    }

    public ShapeGate(SparqlHttpClient defClient, SparqlHttpClient vkgClient) {
        this.vkg = vkgClient;
        load(defClient);
    }

    private void load(SparqlHttpClient def) {
        JsonNode props = def.query(Q_PROP);
        for (JsonNode b : props.path("results").path("bindings")) {
            String shape = shortName(val(b, "shape"));
            labels.putIfAbsent(shape, val(b, "slabel"));
            Rule r = new Rule();
            r.msg = val(b, "msg");
            r.path = shortName(val(b, "path"));
            String hasValue = val(b, "hasValue");
            String minC = val(b, "minC"), maxC = val(b, "maxC");
            String en = val(b, "enum");
            for (String e : en.isEmpty() ? new String[0] : en.split("\\|")) if (!e.isEmpty()) r.enums.add(e);
            if (!hasValue.isEmpty()) { r.kind = "hasValue"; r.expect = hasValue; }
            else if ("0".equals(maxC)) { r.kind = "maxCount0"; }
            else if (!minC.isEmpty() && Integer.parseInt(minC) >= 1) { r.kind = "minCount1"; }
            else continue;
            rules.computeIfAbsent(shape, k -> new ArrayList<>()).add(r);
        }
        JsonNode sps = def.query(Q_SPARQL);
        for (JsonNode b : sps.path("results").path("bindings")) {
            String shape = shortName(val(b, "shape"));
            labels.putIfAbsent(shape, val(b, "slabel"));
            Rule r = new Rule();
            r.kind = "sparql";
            r.msg = val(b, "msg");
            r.select = val(b, "sel");
            rules.computeIfAbsent(shape, k -> new ArrayList<>()).add(r);
        }
    }

    /** 判据结果。 */
    public static class Result {
        public boolean ok;
        public final List<Map<String, Object>> failures = new ArrayList<>();
        public final List<String> checked = new ArrayList<>();

        Result(boolean ok) { this.ok = ok; }
    }

    /** 对一个项目的动作守卫逐个判据。projectId 为内部序号。 */
    public Result precondition(ActionSpec.Action action, String projectId) {
        Result out = new Result(true);
        if (projectId == null || projectId.isEmpty()) {
            // 无项目上下文（如 A-14 SPARQL）不判形状
            return out;
        }
        String iri = "http://example.org/pmg#project/" + projectId;
        for (String g : action.guards) {
            List<Rule> rs = rules.get(g);
            if (rs == null || rs.isEmpty()) continue; // 形状未定义：跳过（与现网 skipped 口径一致）
            out.checked.add(g);
            for (Rule r : rs) {
                String q = buildQuery(r, iri);
                if (q == null) continue;
                List<Map<String, Object>> rows;
                try {
                    rows = SparqlHttpClient.bindings(vkg.query(q));
                } catch (Exception e) {
                    // 取证失败视为跳过（数据源未就绪），不阻断
                    continue;
                }
                boolean violated = false;
                Map<String, Object> failure = new LinkedHashMap<>();
                failure.put("shape", g);
                failure.put("label", labels.getOrDefault(g, ""));
                failure.put("why", r.msg == null ? "约束未满足" : r.msg);
                switch (r.kind) {
                    case "sparql":
                        violated = !rows.isEmpty();
                        break;
                    case "maxCount0":
                        violated = !rows.isEmpty();
                        break;
                    case "minCount1":
                        violated = rows.isEmpty();
                        if (!violated && !r.enums.isEmpty()) {
                            Set<String> names = new HashSet<>();
                            for (Map<String, Object> row : rows) {
                                Object v = row.get("v");
                                if (v instanceof Map) names.add(local(String.valueOf(((Map<?, ?>) v).get("value"))));
                            }
                            Collections.disjoint(names, r.enums);
                            violated = Collections.disjoint(names, r.enums);
                        }
                        break;
                    case "hasValue":
                        Set<String> names = new HashSet<>();
                        for (Map<String, Object> row : rows) {
                            Object v = row.get("v");
                            if (v instanceof Map) names.add(local(String.valueOf(((Map<?, ?>) v).get("value"))));
                        }
                        violated = !names.contains(r.expect);
                        break;
                    default:
                        break;
                }
                if (violated) {
                    out.failures.add(failure);
                    break; // 每形状首个违反即停
                }
            }
        }
        out.ok = out.failures.isEmpty();
        return out;
    }

    private static String buildQuery(Rule r, String iri) {
        if ("sparql".equals(r.kind)) {
            String sel = rewriteNotExists(r.select);
            sel = sel.replaceAll("SELECT\\s+\\$this\\s+WHERE", "SELECT * WHERE");
            sel = sel.replace("$this", "<" + iri + ">");
            return sel;
        }
        if (r.path == null || r.path.isEmpty()) return null;
        return "PREFIX pm: <http://example.org/pmg#> SELECT ?v WHERE { <" + iri + "> pm:" + r.path + " ?v }";
    }

    private static String rewriteNotExists(String sel) {
        java.util.regex.Matcher m = NOT_EXISTS.matcher(sel);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            m.appendReplacement(sb, "OPTIONAL { " + m.group(1).trim() + " BIND(1 AS ?__np) } FILTER(!BOUND(?__np))");
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String shortName(String iri) {
        if (iri == null) return "";
        int i = iri.lastIndexOf('#');
        if (i >= 0) return iri.substring(i + 1);
        i = iri.lastIndexOf('/');
        return i >= 0 ? iri.substring(i + 1) : iri;
    }

    private static String local(String iri) {
        return shortName(iri);
    }

    private static String val(JsonNode b, String k) {
        JsonNode v = b.get(k);
        return v == null ? "" : v.path("value").asText();
    }
}
