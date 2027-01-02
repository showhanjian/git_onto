package org.onto.console.query;

import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Literal;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.query.BindingSet;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.query.TupleQueryResult;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.onto.console.profile.FieldDescriptor;
import org.onto.console.profile.ProfileDefaults;
import org.onto.console.profile.TargetDef;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 分层校验（设计 §4.2 validate、§9 风险 R5）。
 *
 * <p>仅对能从 TTL 自动判定的规则输出「成立 / 不成立」；判据原文等不可自动评估项显式标注「不可判定」，
 * 不臆造结论；无适用规则时标注「—」。聚合优先级：不成立 &gt; 不可判定 &gt; 成立 &gt; —。</p>
 */
public final class ValidationService {

    public static final String HOLD = "成立";
    public static final String BREAK = "不成立";
    public static final String UNDECIDABLE = "不可判定";
    public static final String NOT_APPLICABLE = "—";

    private static final List<FieldDescriptor> SCHEMA_FIELDS = List.of(
            new FieldDescriptor("id", "@id", "标识", "iri", null, "one", "id", false),
            new FieldDescriptor("label", "label", "名称", "string", null, "one", null, false),
            new FieldDescriptor("layer", "layer", "层", "string", null, "one", null, false),
            new FieldDescriptor("target", "target", "目标", "string", null, "one", null, false),
            new FieldDescriptor("status", "status", "校验状态", "enum", null, "one", null, false),
            new FieldDescriptor("rule", "rule", "规则", "string", null, "many", null, false),
            new FieldDescriptor("message", "message", "校验说明", "string", null, "one", null, false)
    );

    private static final int MAX_SCAN = 2000;

    private ValidationService() {
    }

    public static List<FieldDescriptor> schemaFields() {
        return SCHEMA_FIELDS;
    }

    /** 返回一条目标资源对应的校验行；状态取自当前层规则集的聚合结果。 */
    public static Map<String, Object> evaluate(
            String iri,
            TargetDef target,
            Map<String, List<Value>> values,
            String label,
            ProfileDefaults.EffectiveProfile eff,
            ResultNormalizer normalizer,
            RepositoryFacts facts
    ) {
        List<RuleResult> results = new ArrayList<>();
        String layer = target.layer();
        boolean hasLabel = label != null && !label.isBlank();
        add(results, "label", hasLabel ? HOLD : BREAK,
                hasLabel ? "标签已声明" : "缺少标签（labelProperty 或标准标签谓词）");

        switch (layer) {
            case "L1" -> l1(results, target, values, facts);
            case "L2" -> l2(results, target, values);
            case "L3" -> l3(results, target, values, facts);
            case "L4" -> l4(results, target, values, facts);
            case "L5" -> l5(results, target, values, facts);
            case "L6" -> l6(results, target, values, facts, eff);
            default -> results.add(new RuleResult("layer", UNDECIDABLE, "未知层键，无可用校验规则"));
        }

        String status = aggregate(results);
        List<String> ruleNames = new ArrayList<>();
        List<String> messages = new ArrayList<>();
        for (RuleResult r : results) {
            ruleNames.add(r.name());
            messages.add(r.name() + ": " + r.status() + "（" + r.message() + "）");
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", normalizer.compact(iri));
        row.put("label", label);
        row.put("layer", layer);
        row.put("target", target.key());
        row.put("status", status);
        row.put("rule", ruleNames);
        row.put("message", String.join("；", messages));
        return row;
    }

    private static void l1(List<RuleResult> out, TargetDef target,
                           Map<String, List<Value>> values, RepositoryFacts facts) {
        List<FieldDescriptor> assertions = target.fields().stream()
                .filter(f -> !"@id".equals(f.path())).toList();
        if (assertions.isEmpty()) {
            out.add(new RuleResult("fields", NOT_APPLICABLE, "目标未声明可断言字段"));
        } else {
            boolean any = false;
            for (FieldDescriptor f : assertions) {
                if (!values.getOrDefault(f.key(), List.of()).isEmpty()) {
                    any = true;
                    break;
                }
            }
            add(out, "fields", any ? HOLD : BREAK,
                    any ? "元类型/装配谓词存在字段断言" : "缺少字段断言，元层定义不完整");
        }
        List<String> predicates = new ArrayList<>();
        for (FieldDescriptor f : assertions) {
            String p = predicateOf(f, facts.prefixes());
            if (p != null && !p.startsWith("^") && !predicates.contains(p)) {
                predicates.add(p);
            }
        }
        if (predicates.isEmpty()) {
            out.add(new RuleResult("schema", NOT_APPLICABLE, "无非内建谓词可校验"));
        } else {
            List<String> missing = new ArrayList<>();
            for (String p : predicates) {
                if (!facts.predicates().contains(p)) {
                    missing.add(p);
                }
            }
            add(out, "schema", missing.isEmpty() ? HOLD : BREAK,
                    missing.isEmpty() ? "描述符声明谓词在 TTL 中均存在"
                            : "描述符声明谓词未在 TTL 中出现: " + String.join(", ", missing));
        }
    }

    private static void l2(List<RuleResult> out, TargetDef target, Map<String, List<Value>> values) {
        add(out, "type", HOLD, "实例rdf:type与目标声明一致（由候选集保证）");
        datatype(out, target, values, "datatype");
    }

    private static void l3(List<RuleResult> out, TargetDef target,
                           Map<String, List<Value>> values, RepositoryFacts facts) {
        add(out, "type", HOLD, "事实实例rdf:type与目标声明一致（由候选集保证）");
        datatype(out, target, values, "datatype");
        reference(out, target, values, facts, "ref");
    }

    private static void l4(List<RuleResult> out, TargetDef target, Map<String, List<Value>> values,
                           RepositoryFacts facts) {
        List<String> criterionFields = new ArrayList<>();
        boolean hasCriterionText = false;
        for (FieldDescriptor f : target.fields()) {
            if ("criterion".equals(f.effectiveFacet()) || "text".equals(f.datatype())) {
                criterionFields.add(f.key());
                if (!values.getOrDefault(f.key(), List.of()).isEmpty()) {
                    hasCriterionText = true;
                }
            }
        }
        if (criterionFields.isEmpty()) {
            out.add(new RuleResult("criterion", NOT_APPLICABLE, "未声明判据文本字段"));
        } else if (hasCriterionText) {
            out.add(new RuleResult("criterion", UNDECIDABLE,
                    "判据为文本，非可执行查询，仅展示判据原文，不臆造成立/不成立结论"));
        } else {
            out.add(new RuleResult("criterion", UNDECIDABLE, "缺少可自动评估的判据"));
        }
        reference(out, target, values, facts, "endpoint");
    }

    private static void l5(List<RuleResult> out, TargetDef target,
                           Map<String, List<Value>> values, RepositoryFacts facts) {
        List<FieldDescriptor> requiredRefs = new ArrayList<>();
        for (FieldDescriptor f : target.fields()) {
            if ("ref".equals(f.datatype()) && "one".equals(f.cardinality())) {
                requiredRefs.add(f);
            }
        }
        if (requiredRefs.isEmpty()) {
            out.add(new RuleResult("assembly", NOT_APPLICABLE, "未声明必填装配引用"));
        } else {
            List<String> missing = new ArrayList<>();
            for (FieldDescriptor f : requiredRefs) {
                if (values.getOrDefault(f.key(), List.of()).isEmpty()) {
                    missing.add(f.key());
                }
            }
            add(out, "assembly", missing.isEmpty() ? HOLD : BREAK,
                    missing.isEmpty() ? "动作装配引用完整"
                            : "缺少装配引用: " + String.join(", ", missing));
        }
        reference(out, target, values, facts, "ref");
    }

    private static void l6(List<RuleResult> out, TargetDef target, Map<String, List<Value>> values,
                           RepositoryFacts facts, ProfileDefaults.EffectiveProfile eff) {
        reference(out, target, values, facts, "ref");
        List<FieldDescriptor> refs = target.fields().stream()
                .filter(f -> "ref".equals(f.datatype())).toList();
        if (refs.isEmpty()) {
            out.add(new RuleResult("trace", NOT_APPLICABLE, "未声明可追溯引用字段"));
            return;
        }
        List<String> unresolved = new ArrayList<>();
        for (FieldDescriptor f : refs) {
            for (Value v : values.getOrDefault(f.key(), List.of())) {
                if (!(v instanceof IRI iri)) {
                    unresolved.add(f.key() + "=" + v.stringValue());
                    continue;
                }
                String full = iri.stringValue();
                if (!facts.presentIris().contains(full)) {
                    unresolved.add(f.key() + "->" + normalizerCompact(eff, full));
                } else if (!facts.declaredLayerIris().contains(full)) {
                    unresolved.add(f.key() + "->" + normalizerCompact(eff, full) + "(未声明层)");
                }
            }
        }
        add(out, "trace", unresolved.isEmpty() ? HOLD : BREAK,
                unresolved.isEmpty() ? "关联事件/回执可追溯至已声明层资源"
                        : "追溯链断裂: " + String.join(", ", unresolved));
    }

    private static void datatype(List<RuleResult> out, TargetDef target,
                                 Map<String, List<Value>> values, String ruleName) {
        List<String> invalid = new ArrayList<>();
        for (FieldDescriptor f : target.fields()) {
            String dt = f.datatype();
            for (Value v : values.getOrDefault(f.key(), List.of())) {
                if (!matchesDatatype(v, dt)) {
                    invalid.add(f.key() + "(" + dt + ")=" + v.stringValue());
                }
            }
        }
        add(out, ruleName, invalid.isEmpty() ? HOLD : BREAK,
                invalid.isEmpty() ? "字段取值符合描述符 datatype"
                        : "字段取值与 datatype 不符: " + String.join(", ", invalid));
    }

    private static void reference(List<RuleResult> out, TargetDef target,
                                  Map<String, List<Value>> values, RepositoryFacts facts, String ruleName) {
        List<FieldDescriptor> refs = target.fields().stream()
                .filter(f -> ("ref".equals(f.datatype()) || "iri".equals(f.datatype()))
                        && !"@id".equals(f.path())).toList();
        if (refs.isEmpty()) {
            out.add(new RuleResult(ruleName, NOT_APPLICABLE, "未声明引用字段"));
            return;
        }
        List<String> dangling = new ArrayList<>();
        for (FieldDescriptor f : refs) {
            for (Value v : values.getOrDefault(f.key(), List.of())) {
                if (!(v instanceof IRI iri) || !facts.presentIris().contains(iri.stringValue())) {
                    dangling.add(f.key() + "->" + v.stringValue());
                }
            }
        }
        add(out, ruleName, dangling.isEmpty() ? HOLD : BREAK,
                dangling.isEmpty() ? "全部引用指向 TTL 中存在的资源"
                        : "悬空引用: " + String.join(", ", dangling));
    }

    private static boolean matchesDatatype(Value v, String datatype) {
        if (datatype == null || "@id".equals(datatype) || "iri".equals(datatype)
                || "ref".equals(datatype)) {
            return v instanceof IRI;
        }
        if (!(v instanceof Literal lit)) {
            return false;
        }
        String raw = lit.stringValue();
        return switch (datatype) {
            case "integer" -> parseLong(raw);
            case "decimal" -> parseDecimal(raw);
            case "date" -> parseDate(raw);
            case "string", "text", "enum" -> true;
            default -> true;
        };
    }

    private static boolean parseLong(String raw) {
        try {
            Long.parseLong(raw);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean parseDecimal(String raw) {
        try {
            new BigDecimal(raw);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean parseDate(String raw) {
        try {
            LocalDate.parse(raw);
            return true;
        } catch (RuntimeException ignored) {
            try {
                OffsetDateTime.parse(raw);
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        }
    }

    private static String predicateOf(FieldDescriptor f, Map<String, String> prefixes) {
        String p = f.path();
        if (p == null || "@id".equals(p) || "@type".equals(p)) {
            return null;
        }
        String expanded = ProfileDefaults.expand(p, prefixes);
        return expanded == null ? null : (p.startsWith("^") ? "^" + expanded : expanded);
    }

    private static String normalizerCompact(ProfileDefaults.EffectiveProfile eff, String iri) {
        String bestPrefix = null;
        String bestNs = null;
        for (Map.Entry<String, String> e : eff.prefixes().entrySet()) {
            String ns = e.getValue();
            if (ns != null && iri.startsWith(ns) && (bestNs == null || ns.length() > bestNs.length())) {
                bestNs = ns;
                bestPrefix = e.getKey();
            }
        }
        return bestPrefix == null ? "<" + iri + ">" : bestPrefix + ":" + iri.substring(bestNs.length());
    }

    private static void add(List<RuleResult> out, String name, String status, String message) {
        out.add(new RuleResult(name, status, message));
    }

    static String aggregate(List<RuleResult> results) {
        if (results.isEmpty()) {
            return NOT_APPLICABLE;
        }
        boolean hasUndecidable = false;
        boolean hasHold = false;
        for (RuleResult r : results) {
            if (BREAK.equals(r.status())) {
                return BREAK;
            }
            if (UNDECIDABLE.equals(r.status())) {
                hasUndecidable = true;
            } else if (HOLD.equals(r.status())) {
                hasHold = true;
            }
        }
        if (hasUndecidable) {
            return UNDECIDABLE;
        }
        return hasHold ? HOLD : NOT_APPLICABLE;
    }

    /** 从内存仓一次性收集校验所需的事实索引，避免逐资源查询。 */
    public static RepositoryFacts facts(RepositoryConnection conn,
                                        ProfileDefaults.EffectiveProfile eff,
                                        ResultNormalizer normalizer) {
        Set<String> presentIris = new LinkedHashSet<>();
        Set<String> predicates = new LinkedHashSet<>();
        Set<String> declaredLayerIris = new LinkedHashSet<>();
        String sparql = "SELECT DISTINCT ?s ?p ?o WHERE { ?s ?p ?o } LIMIT " + (MAX_SCAN * 2);
        TupleQuery tq = conn.prepareTupleQuery(sparql);
        try (TupleQueryResult result = tq.evaluate()) {
            while (result.hasNext()) {
                BindingSet bs = result.next();
                if (bs.getValue("s") instanceof IRI s) {
                    presentIris.add(s.stringValue());
                }
                if (bs.getValue("p") instanceof IRI p) {
                    predicates.add(p.stringValue());
                }
            }
        }
        Set<String> declaredTypes = new LinkedHashSet<>();
        for (TargetDef t : eff.targets()) {
            String expanded = normalizer.expand(t.type());
            if (expanded != null) {
                declaredTypes.add(expanded);
            }
        }
        if (!declaredTypes.isEmpty()) {
            String typeSparql = "SELECT DISTINCT ?s ?t WHERE { ?s a ?t . FILTER(?t IN ("
                    + TripleFetcher.iriList(declaredTypes) + ")) } LIMIT " + (MAX_SCAN * 2);
            TupleQuery typeQuery = conn.prepareTupleQuery(typeSparql);
            try (TupleQueryResult result = typeQuery.evaluate()) {
                while (result.hasNext()) {
                    BindingSet bs = result.next();
                    if (bs.getValue("s") instanceof IRI s) {
                        declaredLayerIris.add(s.stringValue());
                    }
                }
            }
        }
        return new RepositoryFacts(presentIris, predicates, declaredLayerIris, eff.prefixes());
    }

    public record RuleResult(String name, String status, String message) {
    }

    public record RepositoryFacts(Set<String> presentIris, Set<String> predicates,
                                  Set<String> declaredLayerIris, Map<String, String> prefixes) {
    }
}
