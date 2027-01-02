package org.onto.console.profile;

import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Statement;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.repository.RepositoryConnection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 对当前 TTL 内存仓做一次顺序扫描，供 Profile 默认值推导、对账与「从 TTL 发现」共用。
 */
public record TtlInspector(
        Map<String, String> prefixes,
        Set<String> usedPredicates,
        Set<String> usedClasses,
        Map<String, Integer> namespaceTripleCounts,
        Map<String, Set<String>> predicatesByObjectType,
        Map<String, Map<String, List<String>>> subjectPredicateValues,
        Map<String, Integer> classInstanceCounts,
        int tripleCount
) {
    public static TtlInspector scan(Repository repository) {
        Map<String, String> prefixes = new LinkedHashMap<>();
        Set<String> usedPredicates = new HashSet<>();
        Set<String> usedClasses = new HashSet<>();
        Map<String, Integer> namespaceCounts = new HashMap<>();
        Map<String, Set<String>> predicateByObjectType = new HashMap<>();
        Map<String, Map<String, List<String>>> spValues = new HashMap<>();
        Map<String, Integer> classCounts = new HashMap<>();
        int[] count = {0};

        try (RepositoryConnection conn = repository.getConnection()) {
            conn.getNamespaces().forEach(ns -> prefixes.put(ns.getPrefix(), ns.getName()));
            for (Statement st : conn.getStatements(null, null, null, false)) {
                count[0]++;
                IRI pred = st.getPredicate();
                usedPredicates.add(pred.stringValue());
                bumpNamespace(namespaceCounts, st.getSubject());
                bumpNamespace(namespaceCounts, st.getObject());

                if (org.eclipse.rdf4j.model.vocabulary.RDF.TYPE.equals(pred) && st.getObject() instanceof IRI cls) {
                    usedClasses.add(cls.stringValue());
                    classCounts.merge(cls.stringValue(), 1, Integer::sum);
                    if (st.getSubject() instanceof IRI subj) {
                        bumpNamespace(namespaceCounts, subj);
                    }
                }
                if (st.getSubject() instanceof IRI subj) {
                    Map<String, List<String>> preds = spValues.computeIfAbsent(subj.stringValue(), k -> new HashMap<>());
                    preds.computeIfAbsent(pred.stringValue(), k -> new ArrayList<>()).add(valueKey(st.getObject()));
                }
                if (st.getObject() instanceof IRI obj) {
                    for (String cls : typesOf(conn, obj)) {
                        predicateByObjectType.computeIfAbsent(cls, k -> new HashSet<>()).add(pred.stringValue());
                    }
                }
            }
        }
        return new TtlInspector(prefixes, usedPredicates, usedClasses, namespaceCounts,
                predicateByObjectType, spValues, classCounts, count[0]);
    }

    private static void bumpNamespace(Map<String, Integer> counts, Value value) {
        if (value instanceof IRI iri) {
            String s = iri.stringValue();
            int cut = Math.max(s.lastIndexOf('#'), s.lastIndexOf('/'));
            String ns = cut >= 0 ? s.substring(0, cut + 1) : s;
            counts.merge(ns, 1, Integer::sum);
        }
    }

    private static Set<String> typesOf(RepositoryConnection conn, IRI iri) {
        Set<String> out = new HashSet<>();
        conn.getStatements(iri, org.eclipse.rdf4j.model.vocabulary.RDF.TYPE, null, false)
                .forEach(st -> {
                    if (st.getObject() instanceof IRI cls) {
                        out.add(cls.stringValue());
                    }
                });
        return out;
    }

    private static String valueKey(Value value) {
        return value instanceof IRI iri ? "IRI:" + iri.stringValue() : "LIT:" + value.stringValue();
    }

    /** 从 TTL @prefix 推导主前缀：目标类型命中最多的命名空间；无目标时取三元组最多的命名空间。 */
    public String derivePrimaryPrefix(Set<String> candidateTypeIris) {
        Map<String, Integer> scores = new HashMap<>();
        if (!candidateTypeIris.isEmpty()) {
            for (String type : candidateTypeIris) {
                String ns = namespaceOf(type);
                scores.merge(ns, 1, Integer::sum);
            }
        }
        if (scores.isEmpty()) {
            namespaceTripleCounts.forEach((ns, c) -> scores.put(ns, c));
        }
        return scores.entrySet().stream()
                .sorted((a, b) -> {
                    int cmp = Integer.compare(b.getValue(), a.getValue());
                    return cmp != 0 ? cmp : a.getKey().compareTo(b.getKey());
                })
                .map(Map.Entry::getKey)
                .findFirst()
                .orElse("");
    }

    public String prefixFor(String iri) {
        for (Map.Entry<String, String> e : prefixes.entrySet()) {
            if (!e.getKey().isBlank() && iri.startsWith(e.getValue())) {
                return e.getKey() + ":" + iri.substring(e.getValue().length());
            }
        }
        return "<" + iri + ">";
    }

    public static String namespaceOf(String iri) {
        int cut = Math.max(iri.lastIndexOf('#'), iri.lastIndexOf('/'));
        return cut >= 0 ? iri.substring(0, cut + 1) : iri;
    }
}
