package org.onto.console.query;

import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.model.ValueFactory;
import org.eclipse.rdf4j.model.impl.SimpleValueFactory;
import org.eclipse.rdf4j.model.vocabulary.RDF;
import org.eclipse.rdf4j.query.BindingSet;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.query.TupleQueryResult;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.eclipse.rdf4j.rio.helpers.NTriplesUtil;
import org.onto.console.profile.FieldDescriptor;
import org.onto.console.profile.ProfileDefaults;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 批量字段取值器（设计 §4.3「ref 资源批量补 label，避免 N+1」）。
 *
 * <p>对一组资源 IRI 与一组字段描述符，只用「1 次正向查询 + 1 次反向查询」取回全部断言，
 * 返回 resource IRI → field key → RDF4J Value 列表；不按资源逐条查询。</p>
 */
public final class TripleFetcher {

    private static final int BATCH_SIZE = 200;
    private static final ValueFactory VF = SimpleValueFactory.getInstance();

    private TripleFetcher() {
    }

    public static Map<String, Map<String, List<Value>>> fetch(
            RepositoryConnection conn,
            Collection<String> subjects,
            List<FieldDescriptor> fields,
            Map<String, String> prefixes
    ) {
        Map<String, Map<String, List<Value>>> out = new LinkedHashMap<>();
        if (subjects == null || subjects.isEmpty() || fields == null || fields.isEmpty()) {
            return out;
        }
        Set<String> ordered = new LinkedHashSet<>(subjects);
        for (String s : ordered) {
            Map<String, List<Value>> row = new LinkedHashMap<>();
            for (FieldDescriptor f : fields) {
                row.put(f.key(), new ArrayList<>());
                if ("@id".equals(f.path())) {
                    row.get(f.key()).add(VF.createIRI(s));
                }
            }
            out.put(s, row);
        }

        Map<String, List<FieldDescriptor>> forward = new LinkedHashMap<>();
        Map<String, List<FieldDescriptor>> inverse = new LinkedHashMap<>();
        for (FieldDescriptor f : fields) {
            String path = f.path();
            if (path == null || "@id".equals(path)) {
                continue;
            }
            if ("@type".equals(path)) {
                forward.computeIfAbsent(RDF.TYPE.stringValue(), k -> new ArrayList<>()).add(f);
            } else if (path.startsWith("^")) {
                String expanded = ProfileDefaults.expand(path, prefixes);
                if (expanded != null) {
                    inverse.computeIfAbsent(expanded, k -> new ArrayList<>()).add(f);
                }
            } else {
                String expanded = ProfileDefaults.expand(path, prefixes);
                if (expanded != null) {
                    forward.computeIfAbsent(expanded, k -> new ArrayList<>()).add(f);
                }
            }
        }

        List<String> all = new ArrayList<>(ordered);
        for (int i = 0; i < all.size(); i += BATCH_SIZE) {
            List<String> batch = all.subList(i, Math.min(i + BATCH_SIZE, all.size()));
            if (!forward.isEmpty()) {
                String sparql = "SELECT ?s ?p ?o WHERE { VALUES ?s { " + values(batch)
                        + " } ?s ?p ?o . FILTER(?p IN (" + iriList(forward.keySet()) + ")) }";
                query(conn, sparql, (p, o, s) -> {
                    for (FieldDescriptor f : forward.getOrDefault(p, List.of())) {
                        add(out, s, f.key(), o);
                    }
                });
            }
            if (!inverse.isEmpty()) {
                String sparql = "SELECT ?s ?p ?o WHERE { VALUES ?s { " + values(batch)
                        + " } ?o ?p ?s . FILTER(?p IN (" + iriList(inverse.keySet()) + ")) }";
                query(conn, sparql, (p, o, s) -> {
                    for (FieldDescriptor f : inverse.getOrDefault(p, List.of())) {
                        add(out, s, f.key(), o);
                    }
                });
            }
        }
        return out;
    }

    private static void add(Map<String, Map<String, List<Value>>> out,
                            String subject, String fieldKey, Value value) {
        Map<String, List<Value>> row = out.get(subject);
        if (row != null && row.containsKey(fieldKey)) {
            row.get(fieldKey).add(value);
        }
    }

    private static void query(RepositoryConnection conn, String sparql, RowConsumer consumer) {
        TupleQuery tq = conn.prepareTupleQuery(sparql);
        try (TupleQueryResult result = tq.evaluate()) {
            while (result.hasNext()) {
                BindingSet bs = result.next();
                Value s = bs.getValue("s");
                Value p = bs.getValue("p");
                Value o = bs.getValue("o");
                if (s instanceof IRI sir && p instanceof IRI pir && o != null) {
                    consumer.accept(pir.stringValue(), o, sir.stringValue());
                }
            }
        }
    }

    @FunctionalInterface
    private interface RowConsumer {
        void accept(String predicate, Value object, String subject);
    }

    /** 生成 SPARQL VALUES 用的 IRI 列表；按 N-Triples 规则做完整 IRI 转义并包裹 &lt;...&gt;。 */
    public static String values(Collection<String> iris) {
        StringBuilder sb = new StringBuilder();
        for (String iri : iris) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(iri(iri));
        }
        return sb.toString();
    }

    public static String iri(String iri) {
        return NTriplesUtil.toNTriplesString(VF.createIRI(iri));
    }

    /** 生成 SPARQL FILTER(?p IN (...)) 用的逗号分隔 IRI 列表。 */
    public static String iriList(Collection<String> iris) {
        StringBuilder sb = new StringBuilder();
        for (String iri : iris) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(iri(iri));
        }
        return sb.toString();
    }
}
