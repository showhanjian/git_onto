package org.onto.console.profile;

import org.onto.console.query.TtlStore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 只读扫描当前 TTL，给出候选目标、字段描述符与主前缀建议（设计 §3.5、§6）。
 * 不写入任何文件，不绑定任何具体领域 IRI。
 */
public final class ProfileDiscover {

    private ProfileDiscover() {
    }

    public static Map<String, Object> discover(TtlStore store, List<String> warnings) {
        TtlInspector inspector = TtlInspector.scan(store.repository());
        Map<String, String> prefixes = inspector.prefixes();

        List<Map<String, Object>> candidates = new ArrayList<>();
        Map<String, String> classToKey = new LinkedHashMap<>();
        Set<String> sortedClasses = new java.util.TreeSet<>(inspector.usedClasses());
        for (String cls : sortedClasses) {
            String key = camelCase(localName(cls));
            if (key.isEmpty() || classToKey.containsValue(key)) {
                continue;
            }
            classToKey.put(cls, key);
        }
        for (String cls : sortedClasses) {
            String key = classToKey.get(cls);
            if (key == null) {
                continue;
            }
            String layer = inferLayer(cls);
            List<Map<String, Object>> fields = new ArrayList<>();
            fields.add(new FieldDescriptor("id", "@id", "标识", "iri", null, "one", null, false).toMap());
            fields.addAll(inferFields(cls, classToKey, prefixes, inspector));
            Map<String, Object> target = new LinkedHashMap<>();
            target.put("key", key);
            target.put("layer", layer);
            target.put("type", inspector.prefixFor(cls));
            target.put("instanceCount", inspector.classInstanceCounts().getOrDefault(cls, 0));
            target.put("fields", fields);
            candidates.add(target);
        }

        List<String> factRelations = new ArrayList<>();
        for (String pred : new java.util.TreeSet<>(inspector.usedPredicates())) {
            String iri = pred;
            if (iri.contains("#") || iri.contains("/")) {
                boolean objectIsTyped = false;
                for (String cls : inspector.usedClasses()) {
                    Set<String> preds = inspector.predicatesByObjectType().get(cls);
                    if (preds != null && preds.contains(iri)) {
                        objectIsTyped = true;
                        break;
                    }
                }
                if (objectIsTyped && !iri.endsWith("#type")) {
                    factRelations.add(inspector.prefixFor(iri));
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("primaryPrefix", inspector.derivePrimaryPrefix(inspector.usedClasses()));
        result.put("prefixes", prefixes);
        result.put("tripleCount", inspector.tripleCount());
        result.put("targets", candidates);
        result.put("factRelations", factRelations);
        result.put("warnings", warnings == null ? List.of() : warnings);
        return result;
    }

    private static List<Map<String, Object>> inferFields(String cls, Map<String, String> classToKey,
                                                         Map<String, String> prefixes, TtlInspector inspector) {
        Set<String> predicates = new LinkedHashSet<>();
        for (Map<String, List<String>> preds : inspector.subjectPredicateValues().values()) {
            predicates.addAll(preds.keySet());
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (String pred : new java.util.TreeSet<>(predicates)) {
            if (pred.endsWith("#type")) {
                continue;
            }
            boolean onClass = false;
            boolean many = false;
            Set<String> values = new LinkedHashSet<>();
            for (Map.Entry<String, Map<String, List<String>>> e : inspector.subjectPredicateValues().entrySet()) {
                List<String> vals = e.getValue().get(pred);
                if (vals == null || vals.isEmpty()) {
                    continue;
                }
                if (hasType(inspector, e.getKey(), cls)) {
                    onClass = true;
                    values.addAll(vals);
                    if (vals.size() > 1) {
                        many = true;
                    }
                }
            }
            if (!onClass) {
                continue;
            }
            String datatype = "string";
            String ref = null;
            boolean anyIri = false;
            for (String v : values) {
                if (v.startsWith("IRI:")) {
                    anyIri = true;
                    String targetIri = v.substring(4);
                    String refKey = classToKey.get(targetIri);
                    if (refKey != null && !refKey.equals(classToKey.get(cls))) {
                        datatype = "ref";
                        ref = refKey;
                        break;
                    }
                } else {
                    String lit = v.substring(Math.min(4, v.length()));
                    datatype = inferLiteralDatatype(lit);
                }
            }
            if (anyIri && !"ref".equals(datatype)) {
                datatype = "iri";
            }
            String predLabel = inspector.prefixFor(pred);
            String key = camelCase(localName(pred));
            out.add(new FieldDescriptor(
                    key, predLabel, key, datatype, ref,
                    many ? "many" : "one", null,
                    FieldDescriptor.inferFilterable(datatype, predLabel)
            ).toMap());
        }
        return out;
    }

    private static boolean hasType(TtlInspector inspector, String subjectIri, String cls) {
        Map<String, List<String>> preds = inspector.subjectPredicateValues().get(subjectIri);
        if (preds == null) {
            return false;
        }
        List<String> types = preds.get("http://www.w3.org/1999/02/22-rdf-syntax-ns#type");
        return types != null && types.contains("IRI:" + cls);
    }

    private static String inferLiteralDatatype(String lit) {
        if (lit.length() > 200) {
            return "text";
        }
        if (lit.matches("-?\\d+")) {
            return "integer";
        }
        if (lit.matches("-?\\d+\\.\\d+")) {
            return "decimal";
        }
        if (lit.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
            return "date";
        }
        return "string";
    }

    private static String inferLayer(String cls) {
        String lower = localName(cls).toLowerCase(Locale.ROOT);
        if (lower.contains("meta")) {
            return "L1";
        }
        if (lower.contains("concept") || lower.contains("ontology") || lower.contains("property")) {
            return "L2";
        }
        if (lower.contains("rule") || lower.contains("constraint") || lower.contains("transition")
                || lower.contains("criterion") || lower.contains("state")) {
            return "L4";
        }
        if (lower.contains("action") || lower.contains("policy") || lower.contains("parameter")
                || lower.contains("hitl")) {
            return "L5";
        }
        if (lower.contains("event") || lower.contains("receipt") || lower.contains("audit")
                || lower.contains("governance")) {
            return "L6";
        }
        return "L3";
    }

    private static String localName(String iri) {
        int cut = Math.max(iri.lastIndexOf('#'), iri.lastIndexOf('/'));
        return cut >= 0 ? iri.substring(cut + 1) : iri;
    }

    private static String camelCase(String s) {
        StringBuilder sb = new StringBuilder();
        boolean upper = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c)) {
                upper = true;
                continue;
            }
            sb.append(upper ? Character.toUpperCase(c) : (i == 0 ? Character.toLowerCase(c) : c));
            upper = false;
        }
        return sb.toString();
    }
}
