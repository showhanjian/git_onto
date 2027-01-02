package org.onto.console.query;

import org.eclipse.rdf4j.query.BindingSet;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.query.TupleQueryResult;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.onto.console.profile.FieldDescriptor;
import org.onto.console.profile.ProfileDefaults;
import org.onto.console.profile.TargetDef;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 层目录（设计 §4.2 describe）：层名、目标列表、字段描述符、关系白名单、当前计数与可编辑标记。
 */
public final class LayerCatalog {

    private static final List<FieldDescriptor> CATALOG_FIELDS = List.of(
            new FieldDescriptor("key", "key", "目标键", "string", null, "one", "id", false),
            new FieldDescriptor("label", "label", "名称", "string", null, "one", null, false),
            new FieldDescriptor("layer", "layer", "层", "string", null, "one", null, false),
            new FieldDescriptor("type", "type", "类型", "iri", null, "one", null, false),
            new FieldDescriptor("count", "count", "实例数", "integer", null, "one", null, false),
            new FieldDescriptor("editable", "editable", "可编辑", "enum", null, "one", null, false),
            new FieldDescriptor("fields", "fields", "字段描述符", "string", null, "many", null, false),
            new FieldDescriptor("relations", "relations", "关系白名单", "string", null, "many", null, false)
    );

    private LayerCatalog() {
    }

    public static QueryResponse describe(QueryRequest req, ProfileDefaults.EffectiveProfile effective,
                                         RepositoryConnection conn, ResultNormalizer normalizer) {
        String layer = req.layer();
        List<TargetDef> all = targetsOfLayer(layer, effective);
        List<TargetDef> selected = req.target() == null ? all
                : all.stream().filter(t -> t.key().equals(req.target())).toList();

        List<Map<String, Object>> catalogTargets = new ArrayList<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        for (TargetDef t : selected) {
            long count = countInstances(conn, normalizer.expand(t.type()));
            boolean editable = effective.editTargets().contains(t.key());
            List<String> fieldKeys = new ArrayList<>();
            for (FieldDescriptor f : t.fields()) {
                fieldKeys.add(f.key());
            }
            List<String> relations = new ArrayList<>(t.relations());

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", t.key());
            item.put("label", t.key());
            item.put("layer", t.layer());
            item.put("type", t.type());
            item.put("count", count);
            item.put("editable", editable ? "true" : "false");
            item.put("fields", fieldKeys);
            item.put("relations", relations);
            catalogTargets.add(item);

            Map<String, Object> row = new LinkedHashMap<>();
            for (FieldDescriptor f : CATALOG_FIELDS) {
                row.put(f.key(), item.get(f.key()));
            }
            rows.add(row);
        }

        Map<String, Object> catalog = new LinkedHashMap<>();
        catalog.put("layer", layer);
        catalog.put("layerName", effective.layers().get(layer) == null
                ? layer : effective.layers().get(layer).name());
        catalog.put("enabled", !all.isEmpty());
        catalog.put("targets", catalogTargets);

        return new QueryResponse(
                normalizer.schema(layer, req.target(), CATALOG_FIELDS),
                rows,
                rows.size(),
                Map.of(),
                false,
                catalog
        );
    }

    public static List<TargetDef> targetsOfLayer(String layer, ProfileDefaults.EffectiveProfile effective) {
        List<TargetDef> out = new ArrayList<>();
        for (TargetDef t : effective.targets()) {
            if (layer.equals(t.layer())) {
                out.add(t);
            }
        }
        return out;
    }

    private static long countInstances(RepositoryConnection conn, String typeIri) {
        if (typeIri == null) {
            return 0L;
        }
        String sparql = "SELECT (COUNT(DISTINCT ?s) AS ?c) WHERE { ?s a " + TripleFetcher.iri(typeIri) + " }";
        TupleQuery tq = conn.prepareTupleQuery(sparql);
        try (TupleQueryResult result = tq.evaluate()) {
            if (result.hasNext()) {
                BindingSet bs = result.next();
                if (bs.getValue("c") instanceof org.eclipse.rdf4j.model.Literal lit) {
                    try {
                        return Long.parseLong(lit.stringValue());
                    } catch (NumberFormatException ignored) {
                        return 0L;
                    }
                }
            }
        }
        return 0L;
    }
}
