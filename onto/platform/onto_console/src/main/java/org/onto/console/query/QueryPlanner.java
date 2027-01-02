package org.onto.console.query;

import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.query.BindingSet;
import org.eclipse.rdf4j.query.BooleanQuery;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.query.TupleQueryResult;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.onto.console.ConsoleProperties;
import org.onto.console.profile.FieldDescriptor;
import org.onto.console.profile.ProfileDefaults;
import org.onto.console.profile.ProfileRegistry;
import org.onto.console.profile.TargetDef;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 统一只读查询规划器（设计 §4.1–§4.4、§9.1 T5）。
 *
 * <p>请求校验 → 模板或参数化构造 → TTL 内存仓执行 → 结果归一化 → 响应包 meta。
 * 无自由 SPARQL 文本入口；每请求超时默认 10s，并发信号量默认 4，单次扫描上限 2000 行。</p>
 */
@Component
public class QueryPlanner {

    private static final Logger log = LoggerFactory.getLogger(QueryPlanner.class);

    public static final Set<String> SUPPORTED_VERBS = Set.of("describe", "list", "get");
    private static final Set<String> ORDER_DIRS = Set.of("asc", "desc", "none");
    private static final int MAX_CONCURRENT = 4;
    private static final int MAX_SCAN = 2000;
    private static final int MAX_PAGE_SIZE = 500;
    private static final String RDFS_LABEL = "<http://www.w3.org/2000/01/rdf-schema#label>";

    private final ProfileRegistry profileRegistry;
    private final TtlStore store;
    private final TemplateRegistry templates;
    private final ConsoleProperties properties;
    private final Semaphore permits = new Semaphore(MAX_CONCURRENT);
    private final ExecutorService executor;

    public QueryPlanner(ProfileRegistry profileRegistry, TtlStore store,
                        TemplateRegistry templates, ConsoleProperties properties) {
        this.profileRegistry = profileRegistry;
        this.store = store;
        this.templates = templates;
        this.properties = properties;
        this.executor = Executors.newFixedThreadPool(MAX_CONCURRENT, r -> {
            Thread t = new Thread(r, "onto-console-query");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    public Map<String, Object> execute(QueryRequest req) {
        return execute(req, properties.getTimeoutMs());
    }

    /** 包内可见，便于单元测试精确触发 504 超时路径。 */
    Map<String, Object> execute(QueryRequest req, long timeoutMs) {
        long start = System.nanoTime();
        if (!permits.tryAcquire()) {
            throw new ApiException(ErrorCode.BUSY, "查询并发已满，请稍后重试");
        }
        Future<Map<String, Object>> future = executor.submit(() -> plan(req, start));
        try {
            return future.get(Math.max(0L, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new ApiException(ErrorCode.QUERY_TIMEOUT, "查询超时，建议缩小范围或增加 console.timeout-ms");
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.QUERY_TIMEOUT, "查询被中断");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof ApiException api) {
                throw api;
            }
            log.error("查询执行异常", cause);
            throw new ApiException(ErrorCode.INTERNAL, "查询执行失败");
        } finally {
            permits.release();
        }
    }

    private Map<String, Object> plan(QueryRequest req, long startNanos) {
        if (req == null) {
            throw bad("body", "请求包不能为空");
        }
        req = normalize(req);
        ProfileDefaults.EffectiveProfile eff = profileRegistry.effective();
        ResultNormalizer normalizer = new ResultNormalizer(eff);
        String verb = validate(req, eff, normalizer);

        try (RepositoryConnection conn = store.repository().getConnection()) {
            QueryResponse response = switch (verb) {
                case "describe" -> LayerCatalog.describe(req, eff, conn, normalizer);
                case "list" -> list(req, eff, conn, normalizer);
                case "get" -> get(req, eff, conn, normalizer);
                default -> throw bad("verb", "当前版本支持 describe / list / get: " + verb);
            };
            return withMeta(response, eff, startNanos);
        }
    }

    private static QueryRequest normalize(QueryRequest req) {
        String layer = req.layer() == null ? null : req.layer().trim().toUpperCase(Locale.ROOT);
        String verb = req.verb() == null ? null : req.verb().trim().toLowerCase(Locale.ROOT);
        String target = req.target() == null || req.target().isBlank() ? null : req.target().trim();
        return new QueryRequest(layer, target, verb, req.id(), req.select(), req.where(),
                req.orderBy(), req.page(), req.include(), req.plane(), req.focus(),
                req.inspect(), req.category());
    }

    private String validate(QueryRequest req, ProfileDefaults.EffectiveProfile eff,
                            ResultNormalizer normalizer) {
        String verb = req.verb() == null ? null : req.verb().trim().toLowerCase(Locale.ROOT);
        if (verb == null || !SUPPORTED_VERBS.contains(verb)) {
            throw bad("verb", "非法或当前不支持的 verb: " + req.verb()
                    + "（支持 " + String.join(" / ", SUPPORTED_VERBS) + "）");
        }
        String layer = req.layer() == null ? null : req.layer().trim().toUpperCase(Locale.ROOT);
        if (layer == null || !ProfileDefaults.STANDARD_LAYER_KEYS.contains(layer)) {
            throw bad("layer", "非法层键: " + req.layer() + "（须为 L1…L6）");
        }
        if (req.target() != null) {
            TargetDef declared = eff.target(req.target());
            if (declared == null || !layer.equals(declared.layer())) {
                throw new ApiException(ErrorCode.TARGET_NOT_FOUND,
                        "Profile 未声明该层目标: " + layer + " / " + req.target(),
                        Map.of("target", req.target(), "layer", layer));
            }
        }
        if (req.pageFrom() < 0) {
            throw bad("page.from", "page.from 不能为负");
        }
        Integer size = req.pageSize();
        if (size != null && (size < 1 || size > MAX_PAGE_SIZE)) {
            throw bad("page.size", "page.size 须在 1.." + MAX_PAGE_SIZE + " 之间");
        }
        if (req.orderBy() != null) {
            for (QueryRequest.OrderBy ob : req.orderBy()) {
                if (ob == null || ob.field() == null) {
                    throw bad("orderBy", "orderBy 项须包含 field");
                }
                String dir = ob.dir() == null ? "asc" : ob.dir().trim().toLowerCase(Locale.ROOT);
                if (!ORDER_DIRS.contains(dir)) {
                    throw bad("orderBy.dir", "排序方向仅支持 asc / desc / none: " + ob.dir());
                }
            }
        }
        if ("get".equals(verb)) {
            if (req.id() == null || req.id().isBlank()) {
                throw bad("id", "verb=get 时 id 必填");
            }
            String expanded = normalizer.expand(req.id());
            if (!normalizer.allowedIri(expanded)) {
                throw bad("id", "id 不在 Profile 声明的命名空间白名单内: " + req.id());
            }
        }
        if ("list".equals(verb)) {
            TargetDef target = resolveTarget(req, eff);
            if (target != null) {
                validateSelect(req, target);
                validateWhere(req, target, eff, normalizer);
                validateOrderBy(req, target);
            }
        } else if ("get".equals(verb) && req.hasSelect()) {
            TargetDef target = resolveTarget(req, eff);
            if (target != null) {
                validateSelect(req, target);
            }
        }
        return verb;
    }

    private static void validateSelect(QueryRequest req, TargetDef target) {
        if (!req.hasSelect()) {
            return;
        }
        Set<String> keys = fieldKeys(target);
        for (String key : req.select()) {
            if (key == null || !keys.contains(key)) {
                throw bad("select", "字段不在目标描述符中: " + key, "field", key);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void validateWhere(QueryRequest req, TargetDef target,
                                      ProfileDefaults.EffectiveProfile eff, ResultNormalizer normalizer) {
        Map<String, Object> where = req.where();
        if (where == null || where.isEmpty()) {
            return;
        }
        Map<String, FieldDescriptor> byKey = new LinkedHashMap<>();
        for (FieldDescriptor f : target.fields()) {
            byKey.put(f.key(), f);
        }
        List<String> conditions = new ArrayList<>(where.keySet());
        for (String key : conditions) {
            if ("text".equals(key)) {
                if (where.get(key) != null && !(where.get(key) instanceof String)) {
                    throw bad("where.text", "where.text 须为字符串");
                }
                continue;
            }
            if ("filter".equals(key)) {
                Object filterObj = where.get(key);
                if (filterObj == null) {
                    continue;
                }
                if (!(filterObj instanceof Map<?, ?> filter)) {
                    throw bad("where.filter", "where.filter 须为对象");
                }
                for (Map.Entry<?, ?> e : filter.entrySet()) {
                    checkFilterField(String.valueOf(e.getKey()), e.getValue(), byKey, eff, normalizer);
                }
                continue;
            }
            checkFilterField(key, where.get(key), byKey, eff, normalizer);
        }
    }

    private static void checkFilterField(String key, Object value, Map<String, FieldDescriptor> byKey,
                                         ProfileDefaults.EffectiveProfile eff, ResultNormalizer normalizer) {
        FieldDescriptor f = byKey.get(key);
        if (f == null) {
            throw bad("where", "过滤字段不在目标描述符中: " + key, "field", key);
        }
        if (!f.filterable()) {
            throw bad("where", "字段不可过滤: " + key, "field", key);
        }
        if (value == null) {
            return;
        }
        if ("ref".equals(f.datatype()) || "iri".equals(f.datatype())) {
            String expanded = normalizer.expand(String.valueOf(value));
            if (!normalizer.allowedIri(expanded)) {
                throw bad("where." + key, "引用过滤值不在命名空间白名单内: " + value, "field", key);
            }
        }
    }

    private static void validateOrderBy(QueryRequest req, TargetDef target) {
        if (req.orderBy() == null || req.orderBy().isEmpty()) {
            return;
        }
        Map<String, FieldDescriptor> byKey = new LinkedHashMap<>();
        for (FieldDescriptor f : target.fields()) {
            byKey.put(f.key(), f);
        }
        for (QueryRequest.OrderBy ob : req.orderBy()) {
            FieldDescriptor f = byKey.get(ob.field());
            if (f == null) {
                throw bad("orderBy", "排序字段不在目标描述符中: " + ob.field(), "field", ob.field());
            }
            if (!f.sortable()) {
                throw bad("orderBy", "字段不可排序: " + ob.field(), "field", ob.field());
            }
        }
    }

    private static TargetDef resolveTarget(QueryRequest req, ProfileDefaults.EffectiveProfile eff) {
        if (req.target() != null) {
            return eff.target(req.target());
        }
        List<TargetDef> layerTargets = LayerCatalog.targetsOfLayer(req.layer(), eff);
        return layerTargets.isEmpty() ? null : layerTargets.get(0);
    }

    private static Set<String> fieldKeys(TargetDef target) {
        Set<String> keys = new LinkedHashSet<>();
        for (FieldDescriptor f : target.fields()) {
            keys.add(f.key());
        }
        return keys;
    }

    private static List<FieldDescriptor> selectFields(TargetDef target, List<String> select) {
        if (select == null || select.isEmpty()) {
            return target.fields();
        }
        Map<String, FieldDescriptor> byKey = new LinkedHashMap<>();
        for (FieldDescriptor f : target.fields()) {
            byKey.put(f.key(), f);
        }
        List<FieldDescriptor> out = new ArrayList<>();
        for (String key : select) {
            FieldDescriptor f = byKey.get(key);
            if (f != null && !out.contains(f)) {
                out.add(f);
            }
        }
        return out;
    }

    private QueryResponse list(QueryRequest req, ProfileDefaults.EffectiveProfile eff,
                               RepositoryConnection conn, ResultNormalizer normalizer) {
        TargetDef target = resolveTarget(req, eff);
        if (target == null) {
            return new QueryResponse(
                    normalizer.schema(req.layer(), null, List.of()),
                    List.of(), 0L, Map.of(), false,
                    Map.of("layer", req.layer(), "enabled", false, "targets", List.of()));
        }
        List<FieldDescriptor> fields = selectFields(target, req.select());
        AtomicBoolean truncated = new AtomicBoolean(false);
        List<String> candidates = candidateIris(target, eff, conn, normalizer, truncated);

        List<FieldDescriptor> fetchFields = new ArrayList<>(target.fields());
        fetchFields.add(new FieldDescriptor("__label",
                target.labelProperty() != null ? target.labelProperty() : RDFS_LABEL,
                "标签", "string", null, "one", null, false));
        Map<String, Map<String, List<Value>>> fetched =
                TripleFetcher.fetch(conn, candidates, fetchFields, eff.prefixes());

        List<String> filtered = filter(candidates, fetched, req.where(), target, normalizer);
        List<String> sorted = sort(filtered, fetched, req.orderBy(), target, normalizer);
        long total = sorted.size();
        int from = Math.min(req.pageFrom(), sorted.size());
        int size = req.pageSize() == null ? eff.pageSize() : req.pageSize();
        int to = Math.min(from + size, sorted.size());
        List<String> pageIris = sorted.subList(from, to);
        List<Map<String, Object>> rows = normalizer.normalize(pageIris, fields, fetched, conn);

        return new QueryResponse(
                normalizer.schema(req.layer(), target.key(), fields),
                rows, total, Map.of(), truncated.get(), null);
    }

    private QueryResponse get(QueryRequest req, ProfileDefaults.EffectiveProfile eff,
                              RepositoryConnection conn, ResultNormalizer normalizer) {
        TargetDef target = resolveTarget(req, eff);
        if (target == null) {
            throw new ApiException(ErrorCode.TARGET_NOT_FOUND,
                    "Profile 未声明该层目标: " + req.layer(), Map.of("layer", req.layer()));
        }
        String iri = normalizer.expand(req.id());
        if (!ask(conn, iri, null)) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND, "资源不存在: " + req.id(),
                    Map.of("field", "id", "id", req.id()));
        }
        String typeIri = normalizer.expand(target.type());
        if (typeIri != null && !ask(conn, iri, typeIri)) {
            throw new ApiException(ErrorCode.RESOURCE_NOT_FOUND,
                    "资源不属于目标类型 " + target.key() + ": " + req.id(),
                    Map.of("field", "id", "id", req.id(), "target", target.key()));
        }
        List<FieldDescriptor> fields = selectFields(target, req.select());
        Map<String, Map<String, List<Value>>> fetched =
                TripleFetcher.fetch(conn, List.of(iri), target.fields(), eff.prefixes());
        List<Map<String, Object>> rows = normalizer.normalize(List.of(iri), fields, fetched, conn);
        return new QueryResponse(
                normalizer.schema(req.layer(), target.key(), fields),
                rows, 1L, Map.of(), false, null);
    }

    /** 模板绑定优先（仅 SELECT 且首列为 IRI），否则参数化构造器。 */
    private List<String> candidateIris(TargetDef target, ProfileDefaults.EffectiveProfile eff,
                                       RepositoryConnection conn, ResultNormalizer normalizer,
                                       AtomicBoolean truncated) {
        String typeIri = normalizer.expand(target.type());
        TemplateRegistry.Template tpl = templates.resolve("list", target.key());
        if (tpl != null && "SELECT".equals(tpl.queryType())) {
            List<String> fromTemplate = tryTemplate(tpl, typeIri, conn, truncated);
            if (fromTemplate != null) {
                return fromTemplate;
            }
        }
        String sparql = "SELECT DISTINCT ?s WHERE { ?s a " + TripleFetcher.iri(typeIri) + " } LIMIT "
                + (MAX_SCAN + 1);
        List<String> out = new ArrayList<>();
        TupleQuery tq = conn.prepareTupleQuery(sparql);
        try (TupleQueryResult result = tq.evaluate()) {
            while (result.hasNext()) {
                BindingSet bs = result.next();
                if (bs.getValue("s") instanceof IRI iri) {
                    out.add(iri.stringValue());
                }
            }
        }
        if (out.size() > MAX_SCAN) {
            truncated.set(true);
            return out.subList(0, MAX_SCAN);
        }
        return out;
    }

    private List<String> tryTemplate(TemplateRegistry.Template tpl, String typeIri,
                                     RepositoryConnection conn, AtomicBoolean truncated) {
        String sparql = tpl.text().replace("{target}", TripleFetcher.iri(typeIri));
        List<String> out = new ArrayList<>();
        try {
            TupleQuery tq = conn.prepareTupleQuery(sparql);
            try (TupleQueryResult result = tq.evaluate()) {
                while (result.hasNext()) {
                    BindingSet bs = result.next();
                    Value first = bs.getBindingNames().isEmpty()
                            ? null : bs.getValue(bs.getBindingNames().iterator().next());
                    if (!(first instanceof IRI iri)) {
                        log.debug("模板 {} 首列非 IRI，回退参数化构造器", tpl.name());
                        return null;
                    }
                    out.add(iri.stringValue());
                    if (out.size() > MAX_SCAN) {
                        truncated.set(true);
                        return out.subList(0, MAX_SCAN);
                    }
                }
            }
            return out;
        } catch (RuntimeException e) {
            log.debug("模板 {} 执行失败，回退参数化构造器: {}", tpl.name(), e.getMessage());
            return null;
        }
    }

    private List<String> filter(List<String> candidates, Map<String, Map<String, List<Value>>> fetched,
                                Map<String, Object> where, TargetDef target, ResultNormalizer normalizer) {
        if (where == null || where.isEmpty()) {
            return candidates;
        }
        Object textObj = where.get("text");
        String text = textObj == null ? null : String.valueOf(textObj).toLowerCase(Locale.ROOT);
        Map<String, Object> conditions = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : where.entrySet()) {
            if (!"text".equals(e.getKey()) && !"filter".equals(e.getKey()) && e.getValue() != null) {
                conditions.put(e.getKey(), e.getValue());
            }
        }
        if (where.get("filter") instanceof Map<?, ?> f) {
            for (Map.Entry<?, ?> e : f.entrySet()) {
                if (e.getValue() != null) {
                    conditions.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
        }
        Map<String, FieldDescriptor> byKey = new LinkedHashMap<>();
        for (FieldDescriptor f : target.fields()) {
            byKey.put(f.key(), f);
        }

        List<String> out = new ArrayList<>();
        for (String iri : candidates) {
            Map<String, List<Value>> row = fetched.getOrDefault(iri, Map.of());
            if (text != null && !text.isBlank() && !matchesText(iri, row, text, normalizer)) {
                continue;
            }
            boolean ok = true;
            for (Map.Entry<String, Object> cond : conditions.entrySet()) {
                FieldDescriptor f = byKey.get(cond.getKey());
                if (f == null || !matchesField(row.getOrDefault(f.key(), List.of()), f, cond.getValue(), normalizer)) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                out.add(iri);
            }
        }
        return out;
    }

    private static boolean matchesText(String iri, Map<String, List<Value>> row,
                                       String text, ResultNormalizer normalizer) {
        String compact = normalizer.compact(iri).toLowerCase(Locale.ROOT);
        if (compact.contains(text)) {
            return true;
        }
        for (Map.Entry<String, List<Value>> e : row.entrySet()) {
            if ("__label".equals(e.getKey())) {
                continue;
            }
            for (Value v : e.getValue()) {
                String raw = ResultNormalizer.rawValue(v);
                if (v instanceof IRI) {
                    raw = normalizer.compact(raw);
                }
                if (raw.toLowerCase(Locale.ROOT).contains(text)) {
                    return true;
                }
            }
        }
        for (Value v : row.getOrDefault("__label", List.of())) {
            if (ResultNormalizer.rawValue(v).toLowerCase(Locale.ROOT).contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesField(List<Value> values, FieldDescriptor field,
                                        Object expected, ResultNormalizer normalizer) {
        String exp = String.valueOf(expected);
        String expFull = ("ref".equals(field.datatype()) || "iri".equals(field.datatype()))
                ? normalizer.expand(exp) : null;
        boolean substring = "string".equals(field.datatype()) || "text".equals(field.datatype());
        String expLower = exp.toLowerCase(Locale.ROOT);
        for (Value v : values) {
            String raw = ResultNormalizer.rawValue(v);
            String compact = v instanceof IRI ? normalizer.compact(raw) : raw;
            if (substring) {
                if (raw.toLowerCase(Locale.ROOT).contains(expLower)
                        || compact.toLowerCase(Locale.ROOT).contains(expLower)) {
                    return true;
                }
            } else if (raw.equals(exp) || compact.equals(exp)
                    || (expFull != null && raw.equals(expFull))) {
                return true;
            }
        }
        return false;
    }

    private List<String> sort(List<String> candidates, Map<String, Map<String, List<Value>>> fetched,
                              List<QueryRequest.OrderBy> orderBy, TargetDef target,
                              ResultNormalizer normalizer) {
        List<QueryRequest.OrderBy> effectiveOrder = new ArrayList<>();
        if (orderBy != null) {
            for (QueryRequest.OrderBy ob : orderBy) {
                String dir = ob.dir() == null ? "asc" : ob.dir().trim().toLowerCase(Locale.ROOT);
                if (!"none".equals(dir)) {
                    effectiveOrder.add(new QueryRequest.OrderBy(ob.field(), dir));
                }
            }
        }
        Map<String, FieldDescriptor> byKey = new LinkedHashMap<>();
        for (FieldDescriptor f : target.fields()) {
            byKey.put(f.key(), f);
        }
        Comparator<String> cmp = (a, b) -> {
            for (QueryRequest.OrderBy ob : effectiveOrder) {
                FieldDescriptor f = byKey.get(ob.field());
                String va = firstValue(fetched, a, f, normalizer);
                String vb = firstValue(fetched, b, f, normalizer);
                if (va == null && vb == null) {
                    continue;
                }
                if (va == null) {
                    return 1;
                }
                if (vb == null) {
                    return -1;
                }
                int c = compareValues(va, vb, f == null ? "string" : f.datatype());
                if (c != 0) {
                    return "desc".equals(ob.dir()) ? -c : c;
                }
            }
            return normalizer.compact(a).compareTo(normalizer.compact(b));
        };
        List<String> out = new ArrayList<>(candidates);
        out.sort(cmp);
        return out;
    }

    private static String firstValue(Map<String, Map<String, List<Value>>> fetched, String iri,
                                     FieldDescriptor field, ResultNormalizer normalizer) {
        if (field == null) {
            return null;
        }
        List<Value> values = fetched.getOrDefault(iri, Map.of()).getOrDefault(field.key(), List.of());
        if (values.isEmpty()) {
            return null;
        }
        Value v = values.get(0);
        String raw = ResultNormalizer.rawValue(v);
        return v instanceof IRI ? normalizer.compact(raw) : raw;
    }

    private static int compareValues(String a, String b, String datatype) {
        if ("integer".equals(datatype) || "decimal".equals(datatype)) {
            try {
                return new BigDecimal(a).compareTo(new BigDecimal(b));
            } catch (NumberFormatException ignored) {
                // 非法数值退化为字符串序
            }
        }
        return a.compareTo(b);
    }

    private static boolean ask(RepositoryConnection conn, String subject, String typeIri) {
        String sparql = typeIri == null
                ? "ASK { " + TripleFetcher.iri(subject) + " ?p ?o }"
                : "ASK { " + TripleFetcher.iri(subject) + " a " + TripleFetcher.iri(typeIri) + " }";
        BooleanQuery bq = conn.prepareBooleanQuery(sparql);
        return bq.evaluate();
    }

    private Map<String, Object> withMeta(QueryResponse response,
                                         ProfileDefaults.EffectiveProfile eff, long startNanos) {
        TtlStore.StatusSnapshot status = store.status();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("source", "ttl");
        meta.put("fingerprint", store.fingerprint());
        meta.put("worktreeDirty", status.worktreeDirty());
        meta.put("stale", status.stale());
        meta.put("truncated", response.truncated());
        meta.put("itemsTruncated", false);
        meta.put("elapsedMs", Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)));
        meta.put("profile", eff.explicit().name());
        meta.put("generatedAt", OffsetDateTime.now(ZoneId.systemDefault()).toString());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema", response.schema());
        out.put("rows", response.rows());
        out.put("total", response.total());
        out.put("meta", meta);
        if (response.catalog() != null) {
            out.put("catalog", response.catalog());
        }
        return out;
    }

    private static ApiException bad(String field, String message) {
        return new ApiException(ErrorCode.BAD_REQUEST, message, Map.of("field", field));
    }

    private static ApiException bad(String field, String message, String extraKey, Object extraValue) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("field", field);
        details.put(extraKey, extraValue);
        return new ApiException(ErrorCode.BAD_REQUEST, message, details);
    }
}
