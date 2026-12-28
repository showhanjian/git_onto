package org.onto.instances;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import it.unibz.inf.ontop.injection.OntopSQLOWLAPIConfiguration;
import it.unibz.inf.ontop.rdf4j.repository.OntopRepository;
import org.eclipse.rdf4j.model.BNode;
import org.eclipse.rdf4j.model.IRI;
import org.eclipse.rdf4j.model.Literal;
import org.eclipse.rdf4j.model.Value;
import org.eclipse.rdf4j.query.BindingSet;
import org.eclipse.rdf4j.query.MalformedQueryException;
import org.eclipse.rdf4j.query.QueryEvaluationException;
import org.eclipse.rdf4j.query.TupleQuery;
import org.eclipse.rdf4j.query.TupleQueryResult;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.onto.common.ApiException;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * T2 内嵌虚拟知识图（ontop-rdf4j 5.5.0，RDF4J Repository API）。
 *
 * <p>替代原独立 Ontop CLI :8080 进程：由 onto_instances 在同一 JVM 内加载
 * conf/vkg.properties.local + conf/vkg.obda + conf/pmg-ontology-v4.ttl，
 * 通过 :7302/sparql 对外提供与原端点等价的 SPARQL 1.1 JSON 查询接口。
 * 判据源（:3030 定义库）、SparqlGuard 守卫与 400/406/500 → 502 rewrite_unavailable
 * 错误语义均保持不变（不变量 I1–I3）。
 *
 * <p>惰性初始化：启动不因数据库暂不可达而失败；首次查询时加载 OBDA 规格并以信号量串行化。
 */
public final class EmbeddedVkg {
    private static final ObjectMapper M = new ObjectMapper();
    private static final Semaphore LOCK = new Semaphore(1);
    private static final long LOCK_WAIT_MS = 10_000L;
    private static final long QUERY_TIMEOUT_MS = 20_000L;
    private static final ExecutorService EXEC = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "embedded-vkg-query");
        t.setDaemon(true);
        return t;
    });
    /**
     * Ontop 5.5.0 已知优化器缺陷绕行：无界全三元组模式 + LIMIT 会令
     * SliceNormalizerImpl.simplifyUnion / UnionNormalizerImpl 陷入 CPU 死循环；
     * 去掉 LIMIT 后同查询 0.47s 返回全量，故改写为无 LIMIT 执行 + Java 层截断。
     */
    private static final Pattern UNBOUNDED_LIMIT = Pattern.compile(
            "(?is)^\\s*SELECT\\s+\\?s\\s+\\?p\\s+\\?o\\s+WHERE\\s*\\{\\s*\\?s\\s+\\?p\\s+\\?o\\s*\\}\\s*LIMIT\\s+(\\d+)\\s*$");
    private static volatile OntopRepository repository;

    private EmbeddedVkg() {}

    /** 执行只读 SELECT 查询，返回标准 SPARQL 1.1 JSON 结果节点。 */
    public static ObjectNode query(String sparql) {
        String effective = sparql;
        int truncateTo = -1;
        Matcher m = UNBOUNDED_LIMIT.matcher(sparql);
        if (m.matches()) {
            truncateTo = Math.max(0, Integer.parseInt(m.group(1)));
            effective = "SELECT ?s ?p ?o WHERE { ?s ?p ?o }";
        }
        final String effectiveQuery = effective;
        OntopRepository repo = ensureRepository();
        boolean acquired = false;
        try {
            if (!LOCK.tryAcquire(LOCK_WAIT_MS, TimeUnit.MILLISECONDS)) {
                throw ApiException.timeout("VKG 查询等待超时（锁被前序查询占用）");
            }
            acquired = true;
            Future<ObjectNode> future = EXEC.submit(() -> evaluate(repo, effectiveQuery));
            try {
                ObjectNode root = future.get(QUERY_TIMEOUT_MS, TimeUnit.MILLISECONDS);
                if (truncateTo >= 0) {
                    ArrayNode bindings = (ArrayNode) root.path("results").path("bindings");
                    while (bindings.size() > truncateTo) bindings.remove(bindings.size() - 1);
                }
                return root;
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof ApiException api) throw api;
                throw ApiException.rewriteUnavailable("Ontop 重写失败: " + brief(cause == null ? e.getMessage() : cause.getMessage()));
            } catch (TimeoutException e) {
                future.cancel(true);
                throw ApiException.rewriteUnavailable("Ontop 查询超时（可能的下推限制）");
            } catch (InterruptedException e) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                throw ApiException.timeout("VKG 查询被中断");
            }
        } catch (ApiException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ApiException.timeout("VKG 查询被中断");
        } catch (RuntimeException e) {
            throw ApiException.rewriteUnavailable("Ontop 重写失败: " + brief(e.getMessage()));
        } finally {
            if (acquired) LOCK.release();
        }
    }

    private static ObjectNode evaluate(OntopRepository repo, String sparql) {
        try (RepositoryConnection conn = repo.getConnection();
             TupleQueryResult r = conn.prepareTupleQuery(sparql).evaluate()) {
            ObjectNode root = M.createObjectNode();
            ObjectNode head = root.putObject("head");
            ArrayNode vars = head.putArray("vars");
            List<String> names = r.getBindingNames();
            for (String n : names) vars.add(n);
            ObjectNode results = root.putObject("results");
            ArrayNode bindings = results.putArray("bindings");
            while (r.hasNext()) {
                BindingSet bs = r.next();
                ObjectNode row = bindings.addObject();
                for (String n : names) {
                    if (!bs.hasBinding(n)) continue;
                    row.set(n, toJson(bs.getValue(n)));
                }
            }
            return root;
        } catch (MalformedQueryException e) {
            throw ApiException.rewriteUnavailable("Ontop 查询语法不支持: " + brief(e.getMessage()));
        } catch (QueryEvaluationException e) {
            throw ApiException.rewriteUnavailable("Ontop 重写失败: " + brief(e.getMessage()));
        } catch (RuntimeException e) {
            if (e instanceof ApiException) throw e;
            throw ApiException.rewriteUnavailable("Ontop 重写失败: " + brief(e.getMessage()));
        }
    }

    /** 轻量健康探测：返回业务库项目数，失败抛 ApiException。 */
    public static int projectCount() {
        ObjectNode res = query("PREFIX pm: <http://example.org/pmg#> "
                + "SELECT (COUNT(*) AS ?c) WHERE { ?s a pm:Project }");
        return res.path("results").path("bindings").path(0).path("c").path("value").asInt(-1);
    }

    private static OntopRepository ensureRepository() {
        OntopRepository r = repository;
        if (r != null) return r;
        synchronized (EmbeddedVkg.class) {
            if (repository != null) return repository;
            try {
                Path root = resolveRoot();
                Properties props = new Properties();
                Path propFile = root.resolve("conf").resolve("vkg.properties.local");
                if (!Files.isRegularFile(propFile)) {
                    throw ApiException.dependencyUnavailable("缺少 Ontop 数据源配置: " + propFile);
                }
                try (FileInputStream in = new FileInputStream(propFile.toFile())) {
                    props.load(in);
                }
                File mapping = root.resolve("conf").resolve("vkg.obda").toFile();
                File ontology = root.resolve("conf").resolve("pmg-ontology-v4.ttl").toFile();
                if (!mapping.isFile() || !ontology.isFile()) {
                    throw ApiException.dependencyUnavailable("缺少 OBDA 映射或本体定义文件");
                }
                OntopSQLOWLAPIConfiguration cfg = OntopSQLOWLAPIConfiguration.defaultBuilder()
                        .properties(props)
                        .nativeOntopMappingFile(mapping)
                        .ontologyFile(ontology)
                        .build();
                OntopRepository created = OntopRepository.defaultRepository(cfg);
                created.init();
                repository = created;
                return created;
            } catch (ApiException e) {
                throw e;
            } catch (Exception e) {
                throw ApiException.dependencyUnavailable("T2 内嵌 VKG 初始化失败: " + brief(e.getMessage()));
            }
        }
    }

    private static Path resolveRoot() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isRegularFile(dir.resolve("conf").resolve("vkg.obda"))) return dir;
            if (Files.isRegularFile(dir.resolve("onto").resolve("conf").resolve("vkg.obda"))) {
                return dir.resolve("onto");
            }
        }
        return Path.of(".");
    }

    private static ObjectNode toJson(Value v) {
        ObjectNode n = M.createObjectNode();
        if (v instanceof IRI iri) {
            n.put("type", "uri");
            n.put("value", iri.stringValue());
        } else if (v instanceof BNode bn) {
            n.put("type", "bnode");
            n.put("value", bn.getID());
        } else if (v instanceof Literal lit) {
            n.put("type", "literal");
            n.put("value", lit.getLabel());
            if (lit.getLanguage().isPresent()) n.put("xml:lang", lit.getLanguage().get());
            else n.put("datatype", lit.getDatatype().stringValue());
        } else {
            n.put("type", "literal");
            n.put("value", v.stringValue());
        }
        return n;
    }

    private static String brief(String s) {
        if (s == null) return "";
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}
