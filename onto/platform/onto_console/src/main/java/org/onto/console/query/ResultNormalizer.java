package org.onto.console.query;

import org.eclipse.rdf4j.model.BNode;
import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Literal;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.model.vocabulary.RDFS;
import org.eclipse.rdf4j.query.BindingSet;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.query.TupleQueryResult;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.onto.console.profile.FieldDescriptor;
import org.onto.console.profile.ProfileDefaults;
import org.onto.console.profile.TargetDef;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 查询结果归一化（设计 §4.1、§4.3）：schema 对齐、ref 批量补标签、多值恒为数组、空结果 []。
 * 所有输出键集合严格等于 schema.fields[].key。
 */
public final class ResultNormalizer {

    private static final String SKOS_PREF_LABEL = "http://www.w3.org/2004/02/skos/core#prefLabel";
    private static final String SCHEMA_NAME = "http://schema.org/name";
    private static final List<String> FALLBACK_LABELS = List.of(
            RDFS.LABEL.stringValue(), SKOS_PREF_LABEL, SCHEMA_NAME, RDFS.COMMENT.stringValue());

    private final ProfileDefaults.EffectiveProfile effective;

    public ResultNormalizer(ProfileDefaults.EffectiveProfile effective) {
        this.effective = effective;
    }

    /** 统一 schema 对象。 */
    public Map<String, Object> schema(String layer, String target, List<FieldDescriptor> fields) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("layer", layer);
        out.put("target", target);
        out.put("layerName", effective.layers().get(layer) == null
                ? layer : effective.layers().get(layer).name());
        List<Map<String, Object>> schemaFields = new ArrayList<>();
        for (FieldDescriptor f : fields) {
            schemaFields.add(f.toSchemaMap());
        }
        out.put("fields", schemaFields);
        return out;
    }

    /** IRI 前缀简写；未匹配任何命名空间时返回 &lt;完整 IRI&gt;。 */
    public String compact(String iri) {
        if (iri == null) {
            return null;
        }
        String bestPrefix = null;
        String bestNs = null;
        for (Map.Entry<String, String> e : effective.prefixes().entrySet()) {
            String ns = e.getValue();
            if (ns != null && iri.startsWith(ns) && (bestNs == null || ns.length() > bestNs.length())) {
                bestNs = ns;
                bestPrefix = e.getKey();
            }
        }
        return bestPrefix == null ? "<" + iri + ">" : bestPrefix + ":" + iri.substring(bestNs.length());
    }

    /** 展开前缀缩写或完整 IRI；非法形态返回 null。 */
    public String expand(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.trim();
        if (v.startsWith("<") && v.endsWith(">") && v.length() > 2) {
            return v.substring(1, v.length() - 1);
        }
        if (v.contains("://")) {
            return v;
        }
        int colon = v.indexOf(':');
        if (colon > 0 && !v.substring(0, colon).contains("/")) {
            String ns = effective.prefixes().get(v.substring(0, colon));
            return ns == null ? null : ns + v.substring(colon + 1);
        }
        return null;
    }

    /** IRI 白名单：根标识与引用过滤值必须落在 Profile 声明的命名空间前缀内（设计 §4.4）。 */
    public boolean allowedIri(String fullIri) {
        if (fullIri == null || fullIri.isBlank()) {
            return false;
        }
        for (String ns : effective.prefixes().values()) {
            if (ns != null && !ns.isBlank() && fullIri.startsWith(ns)) {
                return true;
            }
        }
        return false;
    }

    /** 将批量取值结果归一化为符合五条不变式的行集合。 */
    public List<Map<String, Object>> normalize(
            List<String> iris,
            List<FieldDescriptor> fields,
            Map<String, Map<String, List<Value>>> fetched,
            RepositoryConnection conn
    ) {
        List<Map<String, Object>> rows = new ArrayList<>();
        if (iris == null || iris.isEmpty()) {
            return rows;
        }
        LabelIndex labels = fetchLabels(collectRefIris(iris, fields, fetched), conn);
        for (String iri : iris) {
            Map<String, List<Value>> rowValues = fetched.getOrDefault(iri, Map.of());
            Map<String, Object> row = new LinkedHashMap<>();
            for (FieldDescriptor f : fields) {
                List<Value> values = sortedUnique(rowValues.getOrDefault(f.key(), List.of()));
                if ("many".equals(f.cardinality())) {
                    List<Object> list = new ArrayList<>();
                    for (Value v : values) {
                        list.add(toJson(v, f, labels));
                    }
                    row.put(f.key(), list);
                } else {
                    row.put(f.key(), values.isEmpty() ? null : toJson(values.get(0), f, labels));
                }
            }
            rows.add(row);
        }
        return rows;
    }

    private Set<String> collectRefIris(List<String> iris, List<FieldDescriptor> fields,
                                       Map<String, Map<String, List<Value>>> fetched) {
        Set<String> out = new LinkedHashSet<>();
        for (FieldDescriptor f : fields) {
            if (!"ref".equals(f.datatype())) {
                continue;
            }
            for (String subject : iris) {
                Map<String, List<Value>> row = fetched.get(subject);
                if (row == null) {
                    continue;
                }
                for (Value v : row.getOrDefault(f.key(), List.of())) {
                    if (v instanceof IRI iri) {
                        out.add(iri.stringValue());
                    }
                }
            }
        }
        return out;
    }

    /** 一次附加查询补齐所有引用资源的标签，杜绝按行 N+1。 */
    private LabelIndex fetchLabels(Set<String> refIris, RepositoryConnection conn) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        if (refIris.isEmpty()) {
            return new LabelIndex(out, List.of());
        }
        List<String> predicates = new ArrayList<>();
        for (TargetDef t : effective.targets()) {
            if (t.labelProperty() != null) {
                String expanded = ProfileDefaults.expand(t.labelProperty(), effective.prefixes());
                if (expanded != null && !predicates.contains(expanded)) {
                    predicates.add(expanded);
                }
            }
        }
        for (String p : FALLBACK_LABELS) {
            if (!predicates.contains(p)) {
                predicates.add(p);
            }
        }
        String sparql = "SELECT ?s ?p ?o WHERE { VALUES ?s { " + TripleFetcher.values(refIris)
                + " } ?s ?p ?o . FILTER(?p IN (" + TripleFetcher.iriList(predicates) + ")) }";
        TupleQuery tq = conn.prepareTupleQuery(sparql);
        try (TupleQueryResult result = tq.evaluate()) {
            while (result.hasNext()) {
                BindingSet bs = result.next();
                if (bs.getValue("s") instanceof IRI s && bs.getValue("p") instanceof IRI p
                        && bs.getValue("o") instanceof Literal lit) {
                    out.computeIfAbsent(s.stringValue(), k -> new LinkedHashMap<>())
                            .putIfAbsent(p.stringValue(), lit.stringValue());
                }
            }
        }
        return new LabelIndex(out, predicates);
    }

    private String labelOf(String iri, LabelIndex labels) {
        Map<String, String> byPredicate = labels.byIri().get(iri);
        if (byPredicate != null) {
            for (String p : labels.priority()) {
                String v = byPredicate.get(p);
                if (v != null) {
                    return v;
                }
            }
            for (String v : byPredicate.values()) {
                return v;
            }
        }
        return compact(iri);
    }

    private Object toJson(Value value, FieldDescriptor field, LabelIndex labels) {
        if ("ref".equals(field.datatype())) {
            String id = value instanceof IRI iri ? iri.stringValue() : value.stringValue();
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("id", compact(id));
            ref.put("label", labelOf(id, labels));
            return ref;
        }
        if (value instanceof IRI iri) {
            return compact(iri.stringValue());
        }
        String raw = value.stringValue();
        return switch (field.datatype() == null ? "string" : field.datatype()) {
            case "integer" -> parseInt(raw);
            case "decimal" -> parseDecimal(raw);
            default -> raw;
        };
    }

    private static Object parseInt(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            return raw;
        }
    }

    private static Object parseDecimal(String raw) {
        try {
            return new BigDecimal(raw);
        } catch (NumberFormatException e) {
            return raw;
        }
    }

    private static List<Value> sortedUnique(Collection<Value> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<Value> out = new ArrayList<>(new LinkedHashSet<>(values));
        out.sort(Comparator.comparing(Value::stringValue));
        return out;
    }

    /** 供过滤与排序使用的确定性原始值表达（IRI 用完整 IRI，字面量用 stringValue）。 */
    public static String rawValue(Value value) {
        if (value instanceof IRI iri) {
            return iri.stringValue();
        }
        if (value instanceof BNode bn) {
            return bn.getID();
        }
        return value.stringValue();
    }

    private record LabelIndex(Map<String, Map<String, String>> byIri, List<String> priority) {
    }
}
