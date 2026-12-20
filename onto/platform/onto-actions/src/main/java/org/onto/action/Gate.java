package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import org.onto.common.SparqlHttpClient;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 三道闸门（原型 graphdb/t3/gate.py 等价移植）：
 *   G1 authorize()    permission ∧ ¬prohibition（禁止优先）；A-03 duty 需一次性授权码
 *   G2 validate()     参数族 → 必填/类型/枚举（缺字段可出卡，值非法拒）
 *   G3 precondition() 形状判据 → SPARQL 取证 → guard_unmet / shape_unsupported / skipped
 * 纯判定，不写库不调外部（取证经注入的 Ask）。
 */
public final class Gate {
    private Gate() {}

    public static final String PREFIX_BLOCK =
            "PREFIX pm: <http://example.org/pmg#>\n"
                    + "PREFIX sh: <http://www.w3.org/ns/shacl#>\n"
                    + "PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>\n"
                    + "PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>\n";

    public interface Ask {
        List<JsonNode> apply(String query);
    }

    public static class Result {
        public boolean ok;
        public String code = "pass";
        public String reason;
        public Object detail;
        public int http = 200;
        public boolean needInput;
        public String matched;
        public final List<Map<String, Object>> missing = new ArrayList<>();
        public final List<Map<String, Object>> invalid = new ArrayList<>();
        public Map<String, Object> params = new LinkedHashMap<>();
        public final List<String> ignored = new ArrayList<>();
        public final List<Map<String, Object>> failures = new ArrayList<>();
        public final List<Map<String, Object>> skipped = new ArrayList<>();
        public final List<String> checked = new ArrayList<>();
    }

    private static Result ok() {
        Result r = new Result();
        r.ok = true;
        return r;
    }

    private static Result deny(String code, String reason, int http) {
        Result r = new Result();
        r.ok = false;
        r.code = code;
        r.reason = reason;
        r.http = http;
        return r;
    }

    // ---------------------------------------------------------------- G1

    public static Result authorize(Spec s, String actionId, List<String> roles, Boolean authCodeOk) {
        Spec.Action a = s.actions.get(actionId);
        if (a == null) return deny("unknown_action", "动作未在本体声明", 404);
        String allowedBy = null;
        List<String> blocked = new ArrayList<>();
        for (String r : roles == null ? List.<String>of() : roles) {
            if (a.prohibition.contains(r)) {
                blocked.add(r);
                continue;
            }
            if (a.permission.contains(r)) {
                allowedBy = r;
                break;
            }
        }
        if (allowedBy == null) {
            if (!blocked.isEmpty()) {
                Result d = deny("prohibition", "角色 " + String.join(",", blocked) + " 被本动作明确禁止", 403);
                d.detail = Map.of("prohibition", a.prohibition);
                return d;
            }
            List<String> rs = roles == null || roles.isEmpty() ? List.of("<空>") : roles;
            Result d = deny("no_permission", "角色 " + String.join(",", rs) + " 未获本动作许可", 403);
            d.detail = Map.of("permission", a.permission);
            return d;
        }
        if (!a.duty.isEmpty() && !Boolean.TRUE.equals(authCodeOk)) {
            Result d = deny("duty_unmet", "本动作需先由 " + a.duty.get(0).split(":")[0] + " 签发一次性授权码", 403);
            d.detail = Map.of("duty", a.duty);
            return d;
        }
        Result r = ok();
        r.matched = allowedBy;
        return r;
    }

    // ---------------------------------------------------------------- G2

    public static Result validate(Spec s, String actionId, Map<String, Object> params,
                                  Map<String, List<String>> extraRequired) {
        Spec.Action a = s.actions.get(actionId);
        if (a == null) return deny("unknown_action", "动作未在本体声明", 404);
        Spec.ParamSet ps = s.paramSetOf(actionId);
        if (ps == null) return deny("param_spec_missing", "动作未声明参数族", 501);
        String pname = a.params.replace("params-", "");
        Set<String> extra = new HashSet<>();
        if (extraRequired != null) {
            if (extraRequired.get(pname) != null) extra.addAll(extraRequired.get(pname));
            if (extraRequired.get(actionId) != null) extra.addAll(extraRequired.get(actionId));
        }
        Map<String, Object> p = params == null ? Collections.emptyMap() : params;
        List<Map<String, Object>> missing = new ArrayList<>(), invalid = new ArrayList<>();
        Map<String, Object> accepted = new LinkedHashMap<>();
        Set<String> activeNames = new HashSet<>();
        for (Spec.Field f : ps.active) {
            activeNames.add(f.name);
            Object v = p.get(f.name);
            boolean required = f.required || extra.contains(f.name);
            if (v == null || "".equals(v) || (v instanceof List && ((List<?>) v).isEmpty())) {
                if (required) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("field", f.name);
                    m.put("desc", f.desc);
                    m.put("type", f.type);
                    m.put("enum", f.enums);
                    m.put("required", true);
                    missing.add(m);
                }
                continue;
            }
            Object cv = coerce(f.type, v);
            if (cv == null) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("field", f.name);
                m.put("value", v);
                m.put("why", "类型应为 " + f.type);
                invalid.add(m);
                continue;
            }
            if (!f.enums.isEmpty() && !enumOk(f.enums, cv)) {
                List<String> shorts = new ArrayList<>();
                for (String e : f.enums) shorts.add(e.replaceFirst("^[a-z]+-", ""));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("field", f.name);
                m.put("value", v);
                m.put("why", "取值应为 " + String.join("/", shorts));
                invalid.add(m);
                continue;
            }
            accepted.put(f.name, cv);
        }
        if (!invalid.isEmpty()) {
            Result d = deny("param_invalid", "参数值非法", 400);
            d.invalid.addAll(invalid);
            return d;
        }
        if (!missing.isEmpty()) {
            Result d = deny("param_missing", "缺少必填参数", 200);
            d.needInput = true;
            d.missing.addAll(missing);
            d.params = accepted;
            return d;
        }
        Result r = ok();
        r.params = accepted;
        for (String k : p.keySet()) if (!activeNames.contains(k)) r.ignored.add(k);
        return r;
    }

    private static Object coerce(String specType, Object v) {
        if (specType == null) specType = "";
        switch (specType) {
            case "decimal":
            case "double":
            case "float":
            case "integer":
            case "int":
                try {
                    double f = Double.parseDouble(String.valueOf(v));
                    return (specType.equals("integer") || specType.equals("int")) ? (Object) (int) f : (Object) f;
                } catch (Exception e) {
                    return null;
                }
            case "date":
            case "dateTime": {
                String str = String.valueOf(v);
                return Pattern.compile("^\\d{4}-\\d{2}-\\d{2}").matcher(str).find() ? str : null;
            }
            default:
                return String.valueOf(v);
        }
    }

    private static boolean enumOk(List<String> enumIris, Object v) {
        String str = String.valueOf(v);
        for (String e : enumIris) {
            if (str.equals(e) || str.equals(e.replaceFirst("^[a-z]+-", ""))) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- G3

    private static final Pattern NOT_EXISTS = Pattern.compile(
            "FILTER\\s+NOT\\s+EXISTS\\s*\\{((?:[^{}]|\\{[^{}]*\\})*)\\}", Pattern.CASE_INSENSITIVE);

    public static String rewriteNotExists(String sel) {
        Matcher m = NOT_EXISTS.matcher(sel);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String body = m.group(1).trim();
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    "OPTIONAL { " + body + " BIND(1 AS ?__np) } FILTER(!BOUND(?__np))"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static String shapeQuery(Spec.Rule rule, String iri) {
        if ("sparql".equals(rule.kind)) {
            if (rule.select == null || rule.select.isEmpty()) return null;
            String sel = rewriteNotExists(rule.select);
            sel = sel.replaceAll("(?i)SELECT\\s+\\$this\\s+WHERE", "SELECT * WHERE");
            return sel.replace("$this", "<" + iri + ">");
        }
        if (rule.path == null || rule.path.isEmpty()) return null;
        return "SELECT ?v WHERE { <" + iri + "> pm:" + rule.path + " ?v }";
    }

    public static Result precondition(Spec s, String actionId, String project, Ask ask, boolean strictUnavailable) {
        Spec.Action a = s.actions.get(actionId);
        if (a == null) return deny("unknown_action", "动作未在本体声明", 404);
        String iri = "http://example.org/pmg#project/" + project;
        List<Map<String, Object>> failures = new ArrayList<>(), skipped = new ArrayList<>();
        List<String> checked = new ArrayList<>();
        for (String g : a.guards) {
            Spec.Shape sh = s.shapes.get(g);
            if (sh == null) return deny("shape_unsupported", "形状 " + g + " 未定义", 501);
            if (!sh.available && !strictUnavailable) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("shape", g);
                m.put("label", sh.label);
                m.put("why", sh.reason.isEmpty() ? "数据源未就绪" : sh.reason);
                skipped.add(m);
                continue;
            }
            if (sh.rules.isEmpty()) return deny("shape_unsupported", "形状 " + g + " 模式无法解释", 501);
            for (Spec.Rule rule : sh.rules) if ("unknown".equals(rule.kind)) {
                return deny("shape_unsupported", "形状 " + g + " 模式无法解释", 501);
            }
            for (Spec.Rule rule : sh.rules) {
                String msg = rule.msg == null || rule.msg.isEmpty()
                        ? (sh.label == null || sh.label.isEmpty() ? "约束未满足" : sh.label) : rule.msg;
                if ("sparql".equals(rule.kind)) {
                    String q = shapeQuery(rule, iri);
                    if (q == null) continue;
                    if (!ask.apply(q).isEmpty()) {
                        failures.add(failure(g, sh.label, msg));
                        break;
                    }
                    continue;
                }
                String q = shapeQuery(rule, iri);
                if (q == null) continue;
                List<JsonNode> rows = ask.apply(q);
                List<String> vals = new ArrayList<>();
                for (JsonNode row : rows) {
                    String v = row.path("v").path("value").asText("");
                    if (!v.isEmpty()) vals.add(v);
                }
                if ("hasValue".equals(rule.kind)) {
                    Set<String> names = new TreeSet<>();
                    for (String v : vals) names.add(Spec.local(v));
                    if (!names.contains(rule.hasValue)) {
                        Map<String, Object> f = failure(g, sh.label, msg);
                        f.put("expect", rule.hasValue);
                        f.put("actual", new ArrayList<>(names));
                        failures.add(f);
                        break;
                    }
                } else if ("maxCount0".equals(rule.kind)) {
                    if (!vals.isEmpty()) {
                        Set<String> names = new TreeSet<>();
                        for (String v : vals) names.add(Spec.local(v));
                        Map<String, Object> f = failure(g, sh.label, msg);
                        f.put("actual", new ArrayList<>(names));
                        failures.add(f);
                        break;
                    }
                } else if ("minCount1".equals(rule.kind)) {
                    if (vals.isEmpty()) {
                        Map<String, Object> f = failure(g, sh.label, msg);
                        f.put("actual", "空");
                        failures.add(f);
                        break;
                    }
                    if (!rule.enums.isEmpty()) {
                        Set<String> names = new TreeSet<>();
                        for (String v : vals) names.add(Spec.local(v));
                        boolean hit = false;
                        for (String n : names) if (rule.enums.contains(n)) hit = true;
                        if (!hit) {
                            Map<String, Object> f = failure(g, sh.label, msg);
                            f.put("actual", new ArrayList<>(names));
                            f.put("allowed", rule.enums);
                            failures.add(f);
                            break;
                        }
                    }
                }
            }
            checked.add(g);
        }
        if (!failures.isEmpty()) {
            Result d = deny("guard_unmet", "前置条件未满足", 409);
            d.failures.addAll(failures);
            d.skipped.addAll(skipped);
            d.checked.addAll(checked);
            return d;
        }
        Result r = ok();
        r.skipped.addAll(skipped);
        r.checked.addAll(checked);
        return r;
    }

    private static Map<String, Object> failure(String g, String label, String why) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("shape", g);
        f.put("label", label);
        f.put("why", why);
        return f;
    }

    /** 默认取证函数：打虚拟图（Ontop），无 PREFIX 时注入公共前缀块。 */
    public static Ask askOf(SparqlHttpClient vkg) {
        return query -> {
            if (query == null || query.isEmpty()) return Collections.emptyList();
            String q = query.stripLeading().toUpperCase().startsWith("PREFIX") ? query : PREFIX_BLOCK + query;
            JsonNode r = vkg.query(q);
            JsonNode b = r.path("results").path("bindings");
            List<JsonNode> out = new ArrayList<>();
            if (b.isArray()) for (JsonNode x : b) out.add(x);
            return out;
        };
    }

    /** 兼容旧调用：map 化取证（[field -> value]）。 */
    public static Ask askMap(SparqlHttpClient vkg) {
        Ask inner = askOf(vkg);
        return query -> inner.apply(query);
    }

    /** 便于旧代码/工具函数：按动作规格构造取值函数占位。 */
    public static Function<String, String> unused() {
        return x -> x;
    }
}
