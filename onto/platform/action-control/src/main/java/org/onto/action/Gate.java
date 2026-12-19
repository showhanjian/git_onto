package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import org.onto.common.SparqlHttpClient;

import java.util.*;
import java.util.regex.Pattern;

/**
 * G1 判权 + G2 参数校验（原型 gate.py 移植）。
 * G1：permission ∧ ¬prohibition（禁止优先），A-03 duty 需授权码。
 * G2：本体参数族 → 必填/类型/枚举；缺字段→出卡（need_input），值非法→400。
 */
public class Gate {
    private static final String PREFIX =
            "PREFIX pm: <http://example.org/pmg#> PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> "
                    + "PREFIX sh: <http://www.w3.org/ns/shacl#> "
                    + "PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> ";
    private static final String Q_PARAMS = PREFIX + """
            SELECT ?setLabel ?pname ?dt ?minC ?order ?desc
             (GROUP_CONCAT(DISTINCT ?enumV; separator="|") AS ?enum)
            WHERE {
              ?set a pm:ParameterSet ; sh:property ?f .
              BIND(REPLACE(STR(?set), "^.*#", "") AS ?setLabel)
              ?f sh:path ?path ; sh:order ?order .
              BIND(REPLACE(STR(?path), "^.*#param-", "") AS ?pname)
              OPTIONAL { ?f sh:datatype ?d . BIND(REPLACE(STR(?d), "^.*#", "") AS ?dt) }
              OPTIONAL { ?f sh:minCount ?minC }
              OPTIONAL { ?f sh:description ?desc }
              OPTIONAL { ?f sh:in ?l . ?l rdf:rest*/rdf:first ?ev .
                         BIND(REPLACE(STR(?ev), "^.*#", "") AS ?enumV) }
            }
            GROUP BY ?setLabel ?pname ?dt ?minC ?order ?desc ORDER BY ?setLabel ?order""";
    private static final Pattern DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}");

    public static class Field {
        public final String name, type, desc;
        public final boolean required;
        public final int order;
        public final Set<String> enums = new HashSet<>();

        Field(String name, String type, String desc, boolean required, int order) {
            this.name = name;
            this.type = type;
            this.desc = desc;
            this.required = required;
            this.order = order;
        }
    }

    private final Map<String, List<Field>> paramSets = new LinkedHashMap<>();

    public Gate(SparqlHttpClient defClient) {
        JsonNode r = defClient.query(Q_PARAMS);
        for (JsonNode b : r.path("results").path("bindings")) {
            String set = val(b, "setLabel").replace("params-", "");
            String name = val(b, "pname");
            if (name.isEmpty()) continue;
            String dt = val(b, "dt");
            boolean req = "1".equals(val(b, "minC")) || (val(b, "minC").isEmpty() ? false : Integer.parseInt(val(b, "minC")) >= 1);
            int order = val(b, "order").isEmpty() ? 99 : Integer.parseInt(val(b, "order"));
            Field f = new Field(name, dt, val(b, "desc"), req, order);
            String en = val(b, "enum");
            for (String e : en.isEmpty() ? new String[0] : en.split("\\|")) if (!e.isEmpty()) f.enums.add(e);
            paramSets.computeIfAbsent(set, k -> new ArrayList<>()).add(f);
        }
        for (List<Field> fs : paramSets.values()) fs.sort(Comparator.comparingInt(f -> f.order));
    }

    public List<Field> fields(String paramsFamily) {
        String fam = paramsFamily.replace("params-", "");
        return paramSets.getOrDefault(fam, Collections.emptyList());
    }

    /** G1 判权结果。 */
    public static class AuthResult {
        public final boolean ok;
        public final String code;
        public final String detail;

        AuthResult(boolean ok, String code, String detail) {
            this.ok = ok;
            this.code = code;
            this.detail = detail;
        }
    }

    public static AuthResult authorize(ActionSpec.Action a, List<String> roles, boolean authCodeOk) {
        if (a == null) return new AuthResult(false, "unknown_action", "动作未在本体声明");
        String matched = null;
        List<String> blocked = new ArrayList<>();
        for (String r : roles) {
            if (a.prohibition.contains(r)) { blocked.add(r); continue; }
            if (a.permission.contains(r)) { matched = r; break; }
        }
        if (matched == null) {
            if (!blocked.isEmpty()) return new AuthResult(false, "prohibition", "角色 " + String.join(",", blocked) + " 被本动作明确禁止");
            return new AuthResult(false, "no_permission", "角色 " + (roles.isEmpty() ? "<空>" : String.join(",", roles)) + " 未获本动作许可");
        }
        if (!a.duty.isEmpty() && !authCodeOk) {
            return new AuthResult(false, "duty_unmet", "本动作需先由 " + a.duty.get(0).split(":")[0] + " 签发一次性授权码");
        }
        return new AuthResult(true, null, null);
    }

    /** G2 校验结果。 */
    public static class ValidateResult {
        public boolean ok;
        public boolean needInput;
        public String code;
        public final List<Map<String, Object>> missing = new ArrayList<>();
        public final List<Map<String, Object>> invalid = new ArrayList<>();
        public final Map<String, Object> accepted = new LinkedHashMap<>();

        ValidateResult(boolean ok, boolean needInput, String code) {
            this.ok = ok;
            this.needInput = needInput;
            this.code = code;
        }
    }

    public ValidateResult validate(ActionSpec.Action a, Map<String, Object> params,
                                   Set<String> extraRequired) {
        List<Field> fs = fields(a.params);
        if (fs.isEmpty()) return new ValidateResult(false, false, "param_spec_missing");
        ValidateResult out = new ValidateResult(true, false, null);
        Map<String, Object> p = params == null ? Collections.emptyMap() : params;
        for (Field f : fs) {
            Object v = p.get(f.name);
            boolean required = f.required || extraRequired.contains(f.name) || extraRequired.contains(a.id);
            if (v == null || "".equals(v)) {
                if (required) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("field", f.name);
                    m.put("desc", f.desc);
                    m.put("type", f.type);
                    m.put("enum", new ArrayList<>(f.enums));
                    m.put("required", true);
                    out.missing.add(m);
                }
                continue;
            }
            Object cv = coerce(f.type, v);
            if (cv == null) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("field", f.name);
                m.put("value", v);
                m.put("why", "类型应为 " + f.type);
                out.invalid.add(m);
                continue;
            }
            if (!f.enums.isEmpty() && !enumOk(f.enums, cv)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("field", f.name);
                m.put("value", v);
                m.put("why", "取值应为 " + String.join("/", f.enums));
                out.invalid.add(m);
                continue;
            }
            out.accepted.put(f.name, cv);
        }
        if (!out.invalid.isEmpty()) { out.ok = false; out.code = "param_invalid"; }
        else if (!out.missing.isEmpty()) { out.ok = false; out.needInput = true; out.code = "param_missing"; }
        return out;
    }

    private static Object coerce(String type, Object v) {
        if (type == null || type.isEmpty()) return String.valueOf(v);
        if (type.equals("integer") || type.equals("int")) {
            try { return (int) Double.parseDouble(String.valueOf(v)); } catch (Exception e) { return null; }
        }
        if (type.equals("decimal") || type.equals("double") || type.equals("float")) {
            try { return Double.parseDouble(String.valueOf(v)); } catch (Exception e) { return null; }
        }
        if (type.equals("date") || type.equals("dateTime")) {
            return DATE.matcher(String.valueOf(v)).find() ? String.valueOf(v) : null;
        }
        return String.valueOf(v);
    }

    private static boolean enumOk(Set<String> enums, Object v) {
        String s = String.valueOf(v);
        for (String e : enums) {
            if (s.equals(e) || s.equals(e.replaceFirst("^[a-z]+-", ""))) return true;
        }
        return false;
    }

    private static String val(JsonNode b, String k) {
        JsonNode v = b.get(k);
        return v == null ? "" : v.path("value").asText();
    }
}
