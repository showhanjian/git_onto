package org.onto.action;

import com.fasterxml.jackson.databind.JsonNode;
import org.onto.common.SparqlHttpClient;

import java.util.*;

/**
 * 动作规格加载器（G1）：从本体（Fuseki def）加载 13 动作的能力目录与字段规格。
 * 采用与原型 spec.py Q_ACTIONS 相同的 SPARQL，字段与 svc-t3-actions 一致。
 */
public class ActionSpec {
    private static final String PREFIX =
            "PREFIX pm: <http://example.org/pmg#> "
                    + "PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> "
                    + "PREFIX odrl: <http://www.w3.org/ns/odrl/2/> "
                    + "PREFIX hitl: <http://example.org/pmg/hitl#> ";
    private static final String Q_ACTIONS = PREFIX + """
            SELECT ?aid ?label
             (GROUP_CONCAT(DISTINCT ?permS; separator=",") AS ?perm)
             (GROUP_CONCAT(DISTINCT ?prohS; separator=",") AS ?proh)
             (GROUP_CONCAT(DISTINCT ?dutyS; separator=",") AS ?duty)
             (GROUP_CONCAT(DISTINCT ?reqS; separator=",") AS ?req)
             (GROUP_CONCAT(DISTINCT ?parS; separator=",") AS ?par)
             (GROUP_CONCAT(DISTINCT ?grdS; separator=",") AS ?grd)
             (GROUP_CONCAT(DISTINCT ?appS; separator=",") AS ?applies)
            WHERE {
              ?a a pm:Action ; rdfs:label ?label ; pm:hasPolicy ?pol .
              BIND(REPLACE(STR(?a), "^.*#", "") AS ?aid)
              OPTIONAL { ?pol odrl:permission [ odrl:assignee ?p ; odrl:action ?a ] .
                         BIND(REPLACE(STR(?p), "^.*#", "") AS ?permS) }
              OPTIONAL { ?pol odrl:prohibition [ odrl:assignee ?pr ; odrl:action ?a ] .
                         BIND(REPLACE(STR(?pr), "^.*#", "") AS ?prohS) }
              OPTIONAL { ?pol odrl:duty [ odrl:assignee ?d ; odrl:action ?da ] .
                         BIND(CONCAT(REPLACE(STR(?d),"^.*#",""),":",REPLACE(STR(?da),"^.*#","")) AS ?dutyS) }
              OPTIONAL { ?a hitl:required ?rq . BIND(STR(?rq) AS ?reqS) }
              OPTIONAL { ?a pm:hasParameter ?pp . BIND(REPLACE(STR(?pp), "^.*#", "") AS ?parS) }
              OPTIONAL { ?a pm:guardedBy ?gg . BIND(REPLACE(STR(?gg), "^.*#", "") AS ?grdS) }
              OPTIONAL { ?a pm:appliesTo ?ap . BIND(REPLACE(STR(?ap), "^.*#", "") AS ?appS) }
            }
            GROUP BY ?aid ?label ORDER BY ?aid""";

    public static class Action {
        public final String id;
        public final String title;
        public final List<String> permission = new ArrayList<>();
        public final List<String> prohibition = new ArrayList<>();
        public final List<String> duty = new ArrayList<>();
        public final String hitlRequired;
        public final String params;
        public final List<String> guards = new ArrayList<>();
        public final List<String> appliesTo = new ArrayList<>();

        Action(String id, String title, String hitlRequired, String params) {
            this.id = id;
            this.title = title;
            this.hitlRequired = hitlRequired;
            this.params = params;
        }
    }

    private final Map<String, Action> actions = new LinkedHashMap<>();

    public ActionSpec(SparqlHttpClient defClient) {
        JsonNode r = defClient.query(Q_ACTIONS);
        for (JsonNode b : r.path("results").path("bindings")) {
            String id = val(b, "aid");
            if (id.isEmpty()) continue;
            // 动力层只含 A-01~A-13；A-14（SPARQL 查询）不属 kinetic 能力目录（原型 spec.kinetic_actions）
            java.util.regex.Matcher km = java.util.regex.Pattern.compile("^A-(\\d\\d)$").matcher(id);
            if (!km.matches() || Integer.parseInt(km.group(1)) < 1 || Integer.parseInt(km.group(1)) > 13) continue;
            String title = val(b, "label");
            Action a = new Action(id, title, val(b, "req"), val(b, "par"));
            split(val(b, "perm"), a.permission);
            split(val(b, "proh"), a.prohibition);
            split(val(b, "duty"), a.duty);
            split(val(b, "grd"), a.guards);
            split(val(b, "applies"), a.appliesTo);
            actions.put(id, a);
        }
    }

    public Action get(String id) {
        return actions.get(id);
    }

    public int count() {
        return actions.size();
    }

    public Collection<Action> all() {
        return actions.values();
    }

    /** 能力目录响应（字段与 svc-t3-actions 对齐）。 */
    public List<Map<String, Object>> catalog() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Action a : actions.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("actionId", a.id);
            m.put("title", a.title);
            m.put("permission", a.permission);
            m.put("prohibition", a.prohibition);
            m.put("duty", a.duty);
            m.put("params", a.params.replace("params-", ""));
            m.put("hitlRequired", a.hitlRequired);
            m.put("guards", a.guards);
            m.put("appliesTo", a.appliesTo);
            out.add(m);
        }
        return out;
    }

    private static String val(JsonNode b, String k) {
        JsonNode v = b.get(k);
        return v == null ? "" : v.path("value").asText();
    }

    private static void split(String s, List<String> out) {
        if (s == null || s.isEmpty()) return;
        for (String x : s.split(",")) {
            if (!x.isEmpty()) out.add(x);
        }
    }
}
