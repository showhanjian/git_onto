package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import org.onto.common.ApiException;
import org.onto.common.ErrorCode;
import org.onto.common.SparqlHttpClient;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本体规格快照（原型 graphdb/t3/spec.py 等价移植）：
 * 14 动作（权限矩阵/角色/参数族/守卫/幂等键）+ 6 参数族（字段规格）+ 形状（4 类判据）。
 * 每请求实时加载（判据跟随本体）：定义库 4 查 + 实例库 1 次批量存在性探测。
 */
public class Spec {
    private static final String PREFIX =
            "PREFIX pm: <http://example.org/pmg#> PREFIX odrl: <http://www.w3.org/ns/odrl/2/> "
                    + "PREFIX hitl: <http://example.org/pmg/hitl#> PREFIX sh: <http://www.w3.org/ns/shacl#> "
                    + "PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> "
                    + "PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> ";

    private static final String Q_ACTIONS = PREFIX + """
            SELECT ?aid ?label
             (GROUP_CONCAT(DISTINCT ?permS; separator=",") AS ?perm)
             (GROUP_CONCAT(DISTINCT ?prohS; separator=",") AS ?proh)
             (GROUP_CONCAT(DISTINCT ?dutyS; separator=",") AS ?duty)
             (GROUP_CONCAT(DISTINCT ?actorS; separator=",") AS ?actor)
             (GROUP_CONCAT(DISTINCT ?reqS; separator=",") AS ?req)
             (GROUP_CONCAT(DISTINCT ?parS; separator=",") AS ?par)
             (GROUP_CONCAT(DISTINCT ?grdS; separator=",") AS ?grd)
             (GROUP_CONCAT(DISTINCT ?keyS; separator=",") AS ?key)
             (GROUP_CONCAT(DISTINCT ?appS; separator=",") AS ?applies)
            WHERE {
              ?a a pm:Action ; rdfs:label ?label ; pm:hasPolicy ?pol .
              BIND(REPLACE(STR(?a), "^.*#", "") AS ?aid)
              OPTIONAL { ?pol odrl:permission  [ odrl:assignee ?p  ; odrl:action ?a ] . BIND(REPLACE(STR(?p),  "^.*#", "") AS ?permS) }
              OPTIONAL { ?pol odrl:prohibition [ odrl:assignee ?pr ; odrl:action ?a ] . BIND(REPLACE(STR(?pr), "^.*#", "") AS ?prohS) }
              OPTIONAL { ?pol odrl:duty        [ odrl:assignee ?d  ; odrl:action ?da ] . BIND(CONCAT(REPLACE(STR(?d), "^.*#", ""), ":", REPLACE(STR(?da), "^.*#", "")) AS ?dutyS) }
              OPTIONAL { ?a hitl:actor ?ac . BIND(REPLACE(STR(?ac), "^.*#", "") AS ?actorS) }
              OPTIONAL { ?a hitl:required ?rq . BIND(STR(?rq) AS ?reqS) }
              OPTIONAL { ?a pm:hasParameter ?pp . BIND(REPLACE(STR(?pp), "^.*#", "") AS ?parS) }
              OPTIONAL { ?a pm:guardedBy ?gg . BIND(REPLACE(STR(?gg), "^.*#", "") AS ?grdS) }
              OPTIONAL { ?a pm:idempotencyKey ?kk . BIND(STR(?kk) AS ?keyS) }
              OPTIONAL { ?a pm:appliesTo ?ap . BIND(REPLACE(STR(?ap), "^.*#", "") AS ?appS) }
            }
            GROUP BY ?aid ?label ORDER BY ?aid""";

    private static final String Q_PARAMS = PREFIX + """
            SELECT ?setLabel ?pname ?dt ?minC ?maxC ?order ?desc ?dep
             (GROUP_CONCAT(DISTINCT ?enumV; separator="|") AS ?enum)
            WHERE {
              ?set a pm:ParameterSet ; rdfs:label ?setLabel ; sh:property ?f .
              ?f sh:path ?path ; sh:order ?order .
              BIND(REPLACE(STR(?path), "^.*#param-", "") AS ?pname)
              OPTIONAL { ?f sh:datatype ?d . BIND(REPLACE(STR(?d), "^.*#", "") AS ?dt) }
              OPTIONAL { ?f sh:minCount ?minC }
              OPTIONAL { ?f sh:maxCount ?maxC }
              OPTIONAL { ?f sh:description ?desc }
              OPTIONAL { ?f pm:deprecated ?dp . BIND(STR(?dp) AS ?dep) }
              OPTIONAL { ?f sh:in ?list . ?list rdf:rest*/rdf:first ?ev . BIND(REPLACE(STR(?ev), "^.*#", "") AS ?enumV) }
            }
            GROUP BY ?setLabel ?pname ?dt ?minC ?maxC ?order ?desc ?dep""";

    private static final String Q_SHAPE_PROP = PREFIX + """
            SELECT ?shape ?slabel ?msg ?path ?hasValue ?minC ?maxCount
             (GROUP_CONCAT(DISTINCT ?enumV; separator="|") AS ?enum)
            WHERE {
              ?shape a sh:NodeShape ; sh:property ?ps .
              ?ps sh:path ?path .
              OPTIONAL { ?shape rdfs:label ?slabel }
              OPTIONAL { ?ps sh:message ?msg }
              OPTIONAL { ?ps sh:hasValue ?hv . BIND(REPLACE(STR(?hv), "^.*#", "") AS ?hasValue) }
              OPTIONAL { ?ps sh:minCount ?minC }
              OPTIONAL { ?ps sh:maxCount ?maxCount }
              OPTIONAL { ?ps sh:in ?l . ?l rdf:rest*/rdf:first ?ev . BIND(REPLACE(STR(?ev), "^.*#", "") AS ?enumV) }
            }
            GROUP BY ?shape ?slabel ?msg ?path ?hasValue ?minC ?maxCount ORDER BY ?shape""";

    private static final String Q_SHAPE_SPARQL = PREFIX + """
            SELECT ?shape ?slabel ?msg ?sel WHERE {
              ?shape a sh:NodeShape ; sh:sparql ?sp .
              ?sp sh:select ?sel .
              OPTIONAL { ?shape rdfs:label ?slabel }
              OPTIONAL { ?sp sh:message ?msg }
            } ORDER BY ?shape ?msg""";

    private static final Map<String, String> SET_NAME = Map.of(
            "签约登记族参数", "sign-register",
            "登记族参数", "register",
            "变更族参数", "change",
            "完成族参数", "complete",
            "作废族参数", "void",
            "查询族参数", "query");

    public static class Action {
        public String id, label, hitlRequired = "false", params = "", idemKey = "";
        public final List<String> permission = new ArrayList<>(), prohibition = new ArrayList<>(),
                duty = new ArrayList<>(), hitlActor = new ArrayList<>(), guards = new ArrayList<>(),
                appliesTo = new ArrayList<>();
    }

    public static class Field {
        public String name, type = "string", desc = "";
        public boolean required, deprecated;
        public int maxCount = 1, order = 99;
        public final List<String> enums = new ArrayList<>();
    }

    public static class ParamSet {
        public String label, name;
        public final List<Field> fields = new ArrayList<>(), active = new ArrayList<>();
        public final List<String> deprecated = new ArrayList<>();
    }

    public static class Rule {
        public String kind, path, hasValue = "", select = "", msg = "";
        public int minCount;
        public Integer maxCount;
        public final List<String> enums = new ArrayList<>();
    }

    public static class Shape {
        public String name, label = "", kind = "unknown", reason = "";
        public boolean available = true;
        public final List<Rule> rules = new ArrayList<>();
        public final List<String> deps = new ArrayList<>();
    }

    public final Map<String, Action> actions = new LinkedHashMap<>();
    public final Map<String, ParamSet> paramSets = new LinkedHashMap<>();
    public final Map<String, Shape> shapes = new LinkedHashMap<>();

    public Spec() {}

    /** 每请求实时加载：定义库 + 实例库形状可用性探测。 */
    public static Spec load(SparqlHttpClient def, SparqlHttpClient vkg) {
        Spec s = new Spec();
        s.loadActions(def.query(Q_ACTIONS));
        s.loadParams(def.query(Q_PARAMS));
        s.loadShapes(def.query(Q_SHAPE_PROP), def.query(Q_SHAPE_SPARQL));
        s.probeShapes(vkg);
        return s;
    }

    private void loadActions(JsonNode r) {
        for (JsonNode b : bindings(r)) {
            Action a = new Action();
            a.id = val(b, "aid");
            a.label = val(b, "label");
            splitComma(val(b, "perm"), a.permission);
            splitComma(val(b, "proh"), a.prohibition);
            splitComma(val(b, "duty"), a.duty);
            splitComma(val(b, "actor"), a.hitlActor);
            List<String> req = new ArrayList<>();
            splitComma(val(b, "req"), req);
            a.hitlRequired = req.isEmpty() ? "false" : req.get(0);
            List<String> par = new ArrayList<>();
            splitComma(val(b, "par"), par);
            a.params = par.isEmpty() ? "" : par.get(0);
            splitComma(val(b, "grd"), a.guards);
            List<String> key = new ArrayList<>();
            splitComma(val(b, "key"), key);
            a.idemKey = key.isEmpty() ? "" : key.get(0);
            splitComma(val(b, "applies"), a.appliesTo);
            actions.put(a.id, a);
        }
    }

    private void loadParams(JsonNode r) {
        for (JsonNode b : bindings(r)) {
            String label = val(b, "setLabel");
            String name = mapSetName(label);
            ParamSet ps = paramSets.computeIfAbsent(name, k -> {
                ParamSet p = new ParamSet();
                p.name = k;
                p.label = label;
                return p;
            });
            Field f = new Field();
            f.name = val(b, "pname");
            String dt = val(b, "dt");
            f.type = dt.isEmpty() ? "string" : dt;
            f.required = parseInt(val(b, "minC"), 0) >= 1;
            String mx = val(b, "maxC");
            f.maxCount = mx.isEmpty() ? 1 : parseInt(mx, 1);
            f.order = parseInt(val(b, "order"), 99);
            f.desc = val(b, "desc");
            splitPipe(val(b, "enum"), f.enums);
            f.deprecated = "true".equalsIgnoreCase(val(b, "dep"));
            ps.fields.add(f);
        }
        for (ParamSet ps : paramSets.values()) {
            ps.fields.sort(Comparator.comparingInt(f -> f.order));
            for (Field f : ps.fields) {
                if (f.deprecated) ps.deprecated.add(f.name);
                else ps.active.add(f);
            }
        }
    }

    private void loadShapes(JsonNode props, JsonNode sps) {
        for (JsonNode b : bindings(props)) {
            String name = local(val(b, "shape"));
            Shape sh = shapes.computeIfAbsent(name, k -> {
                Shape x = new Shape();
                x.name = k;
                return x;
            });
            if (sh.label.isEmpty()) sh.label = val(b, "slabel");
            Rule rule = new Rule();
            String hv = val(b, "hasValue"), mn = val(b, "minC"), mx = val(b, "maxCount");
            rule.path = local(val(b, "path"));
            rule.hasValue = hv;
            rule.minCount = parseInt(mn, 0);
            rule.maxCount = mx.isEmpty() ? null : parseInt(mx, 0);
            splitPipe(val(b, "enum"), rule.enums);
            rule.msg = val(b, "msg");
            if (!hv.isEmpty()) rule.kind = "hasValue";
            else if ("0".equals(mx)) rule.kind = "maxCount0";
            else if (!mn.isEmpty() && parseInt(mn, 0) >= 1) rule.kind = "minCount1";
            else rule.kind = "unknown";
            if (sh.kind.equals("unknown")) sh.kind = rule.kind;
            sh.rules.add(rule);
        }
        for (JsonNode b : bindings(sps)) {
            String name = local(val(b, "shape"));
            Shape sh = shapes.computeIfAbsent(name, k -> {
                Shape x = new Shape();
                x.name = k;
                return x;
            });
            if (sh.label.isEmpty()) sh.label = val(b, "slabel");
            sh.kind = "sparql";
            Rule rule = new Rule();
            rule.kind = "sparql";
            rule.select = val(b, "sel");
            rule.msg = val(b, "msg");
            sh.rules.add(rule);
        }
    }

    private static final Pattern PM_PRED = Pattern.compile("pm:([A-Za-z][A-Za-z0-9_]*)");

    private void probeShapes(SparqlHttpClient vkg) {
        Map<String, List<String>> depsOf = new LinkedHashMap<>();
        Set<String> all = new TreeSet<>();
        for (Shape sh : shapes.values()) {
            if (!"sparql".equals(sh.kind)) continue;
            Set<String> preds = new TreeSet<>();
            for (Rule rule : sh.rules) {
                if (!"sparql".equals(rule.kind)) continue;
                Matcher m = PM_PRED.matcher(rule.select);
                while (m.find()) {
                    String p = m.group(1);
                    if (p.startsWith("project") || p.equals("voucherType")) preds.add(p);
                }
            }
            sh.deps.addAll(preds);
            depsOf.put(sh.name, new ArrayList<>(preds));
            all.addAll(preds);
        }
        if (all.isEmpty()) return;
        StringBuilder values = new StringBuilder();
        for (String p : all) values.append("pm:").append(p).append(" ");
        String q = PREFIX + "SELECT ?p (COUNT(?s) AS ?n) WHERE { VALUES ?p { " + values.toString().trim()
                + " } ?s ?p ?o } GROUP BY ?p";
        Map<String, Integer> present = new HashMap<>();
        try {
            for (JsonNode b : bindings(vkg.query(q))) {
                present.put(local(val(b, "p")), parseInt(val(b, "n"), 0));
            }
        } catch (ApiException e) {
            // 实例库不可达/超时 → fail-closed 503（Spec.load 抛错 → ActionHandler 503）
            if (e.error() == ErrorCode.DEPENDENCY_UNAVAILABLE || e.error() == ErrorCode.TIMEOUT) {
                throw e;
            }
            // 其它（如引擎不支持探测构造）→ 全部视为未就绪（SKIP 降级，不误判业务违规）
            present.clear();
        } catch (Exception e) {
            // 解析异常等 → 全部视为未就绪（SKIP 降级，不误判业务违规）
            present.clear();
        }
        for (Map.Entry<String, List<String>> e : depsOf.entrySet()) {
            List<String> unbound = new ArrayList<>();
            for (String p : e.getValue()) if (present.getOrDefault(p, 0) == 0) unbound.add(p);
            if (!unbound.isEmpty()) {
                Shape sh = shapes.get(e.getKey());
                sh.available = false;
                sh.reason = "实例库无 " + String.join(",", unbound) + " 数据（mapping 未覆盖）";
            }
        }
    }

    /** 动力层 = A-01..A-13（A-14 查询不属本轮）。 */
    public List<String> kineticActions() {
        List<String> out = new ArrayList<>();
        for (String id : new TreeSet<>(actions.keySet())) {
            if (id.matches("^A-\\d\\d$")) {
                int n = Integer.parseInt(id.substring(2));
                if (n >= 1 && n <= 13) out.add(id);
            }
        }
        return out;
    }

    /** 39 格判定真值表：permission ∧ ¬prohibition。值 [verdict, why]。 */
    public Map<String, String[]> decisionTable() {
        Map<String, String[]> out = new LinkedHashMap<>();
        for (String aid : kineticActions()) {
            Action a = actions.get(aid);
            for (String role : List.of("role-A", "role-B", "role-C")) {
                if (a.prohibition.contains(role)) out.put(aid + "|" + role, new String[]{"DENY", "prohibition"});
                else if (a.permission.contains(role)) out.put(aid + "|" + role, new String[]{"ALLOW", "permission"});
                else out.put(aid + "|" + role, new String[]{"DENY", "no_permission"});
            }
        }
        return out;
    }

    public ParamSet paramSetOf(String actionId) {
        Action a = actions.get(actionId);
        if (a == null) return null;
        return paramSets.get(a.params.replace("params-", ""));
    }

    /** 字段规格（供卡片渲染与能力目录共用）：value 取自 present（可空）。 */
    public List<Map<String, Object>> fieldSpec(String actionId, Map<String, Object> present) {
        ParamSet ps = paramSetOf(actionId);
        List<Map<String, Object>> out = new ArrayList<>();
        if (ps == null) return out;
        Map<String, Object> pv = present == null ? Collections.emptyMap() : present;
        for (Field f : ps.active) {
            List<String> shortEnums = new ArrayList<>();
            for (String e : f.enums) shortEnums.add(e.replaceFirst("^[a-z]+-", ""));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", f.name);
            m.put("label", f.desc == null || f.desc.isEmpty() ? f.name : f.desc);
            m.put("type", f.type);
            m.put("required", f.required);
            m.put("enum", shortEnums);
            m.put("order", f.order);
            m.put("desc", f.desc);
            m.put("value", pv.get(f.name));
            out.add(m);
        }
        return out;
    }

    /** 能力目录：13 个动力层动作（与原型 api.catalog 字段一致）。 */
    public List<Map<String, Object>> catalog() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String aid : kineticActions()) {
            Action a = actions.get(aid);
            String family = a.params == null ? "" : a.params.replace("params-", "");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("actionId", aid);
            m.put("title", a.label == null || a.label.isEmpty() ? aid : a.label);
            m.put("permission", a.permission);
            m.put("prohibition", a.prohibition);
            m.put("duty", a.duty);
            m.put("params", family.isEmpty() ? null : family);
            m.put("hitlRequired", a.hitlRequired);
            m.put("guards", a.guards);
            m.put("appliesTo", a.appliesTo);
            m.put("fields", fieldSpec(aid, null));
            out.add(m);
        }
        return out;
    }

    // ---------------- 工具 ----------------

    private static String mapSetName(String label) {
        return SET_NAME.getOrDefault(label, label);
    }

    public static String local(String iri) {
        if (iri == null) return "";
        int i = Math.max(iri.lastIndexOf('#'), iri.lastIndexOf('/'));
        return i >= 0 ? iri.substring(i + 1) : iri;
    }

    private static Iterable<JsonNode> bindings(JsonNode r) {
        JsonNode b = r.path("results").path("bindings");
        return b.isArray() ? b : Collections.emptyList();
    }

    private static String val(JsonNode b, String k) {
        JsonNode v = b.get(k);
        return v == null ? "" : v.path("value").asText("");
    }

    private static int parseInt(String s, int dflt) {
        try { return Integer.parseInt(s); } catch (Exception e) { return dflt; }
    }

    private static void splitComma(String s, List<String> out) {
        if (s == null || s.isEmpty()) return;
        for (String x : s.split(",")) {
            String t = x.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
    }

    private static void splitPipe(String s, List<String> out) {
        if (s == null || s.isEmpty()) return;
        for (String x : s.split("\\|")) {
            String t = x.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
    }
}
