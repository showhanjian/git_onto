package org.onto.console.query;

import org.eclipse.rdf4j.query.MalformedQueryException;
import org.eclipse.rdf4j.query.algebra.Service;
import org.eclipse.rdf4j.query.algebra.helpers.AbstractQueryModelVisitor;
import org.eclipse.rdf4j.query.parser.ParsedGraphQuery;
import org.eclipse.rdf4j.query.parser.ParsedQuery;
import org.eclipse.rdf4j.query.parser.ParsedTupleQuery;
import org.eclipse.rdf4j.query.parser.sparql.SPARQLParser;
import org.onto.console.ConsoleProperties;
import org.onto.console.profile.ProfileDefaults;
import org.onto.console.profile.ProfileLoader;
import org.onto.console.profile.ProfileModel;
import org.onto.console.profile.ProfileRegistry;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 只读 SPARQL 模板注册表（设计 §4.3、§4.4、§9.1 T4）。
 *
 * <p>按 std/&lt;verb&gt;-&lt;target&gt;.rq 约定加载模板，启动时做 SPARQL 语法树校验，
 * 仅允许 SELECT / DESCRIBE / CONSTRUCT；拒绝 INSERT / DELETE / LOAD / ASK 与 SERVICE 外连。
 * 目录缺失时仅用内置模板（参数化构造器），不报错。模板文本按签名缓存并计算集合指纹。</p>
 */
@Component
public class TemplateRegistry {

    private static final Logger log = LoggerFactory.getLogger(TemplateRegistry.class);

    public static final Set<String> VERBS = Set.of(
            "describe", "list", "get", "neighbors", "search", "validate");
    private static final Pattern FILE_NAME = Pattern.compile(
            "^(describe|list|get|neighbors|search|validate)(?:-([A-Za-z0-9_-]+))?\\.rq$");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[A-Za-z][A-Za-z0-9_-]*\\}");
    private static final Pattern LEADING_KEYWORD = Pattern.compile(
            "^(?:(?:PREFIX|BASE)\\s+[^\\n]*|#[^\\n]*|\\s)*([A-Za-z]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Set<String> ALLOWED_TYPES = Set.of("SELECT", "DESCRIBE", "CONSTRUCT");
    private static final Set<String> REJECTED_TYPES = Set.of(
            "INSERT", "DELETE", "LOAD", "CLEAR", "CREATE", "DROP", "COPY", "MOVE", "ADD", "ASK");
    private static final String PLACEHOLDER_IRI = "<urn:console:placeholder:target>";

    public record Template(
            String verb,
            String target,
            String name,
            String text,
            String fingerprint,
            Path path,
            String queryType
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("name", name);
            map.put("verb", verb);
            map.put("target", target);
            map.put("queryType", queryType);
            map.put("fingerprint", fingerprint);
            map.put("path", path == null ? "builtin" : path.toString());
            return map;
        }
    }

    private final ConsoleProperties properties;
    private final ProfileRegistry profileRegistry;
    private final Object lock = new Object();

    private volatile String signature = "";
    private volatile Map<String, Template> templates = Map.of();
    private volatile Map<String, String> bindings = Map.of();
    private volatile String fingerprint = sha256Hex("");

    public TemplateRegistry(ConsoleProperties properties, ProfileRegistry profileRegistry) {
        this.properties = properties;
        this.profileRegistry = profileRegistry;
    }

    /** 启动时执行语法树校验；目录缺失不阻断启动。 */
    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        reload();
    }

    /** 根据当前生效 Profile 重新扫描模板目录；签名未变时复用缓存。 */
    public void reload() {
        synchronized (lock) {
            ProfileDefaults.EffectiveProfile eff = profileRegistry.effective();
            String nextSignature = signatureOf(eff);
            if (nextSignature.equals(signature)) {
                return;
            }
            ProfileModel.QueriesModel queries = eff.explicit().queries();
            Map<String, Object> standard = queries == null || queries.standard() == null
                    ? Map.of() : queries.standard();
            Path dir = resolveDir(eff.templatesDir());
            Registry loaded = scan(dir, standard, eff.templatesDir());
            this.templates = Collections.unmodifiableMap(loaded.templates);
            this.bindings = Collections.unmodifiableMap(loaded.bindings);
            this.fingerprint = loaded.fingerprint;
            this.signature = nextSignature;
            log.info("SPARQL 模板已加载: dir={}, count={}, fingerprint={}",
                    dir.toAbsolutePath(), templates.size(), fingerprint);
        }
    }

    /** 供单测直接扫描指定目录，不依赖 Spring 上下文。 */
    public static Registry scan(Path dir, Map<String, Object> standard, String configKeyBase) {
        Map<String, Template> found = new LinkedHashMap<>();
        if (dir != null && Files.isDirectory(dir)) {
            Path std = dir.resolve("std");
            if (Files.isDirectory(std)) {
                try (Stream<Path> stream = Files.list(std)) {
                    List<Path> files = new ArrayList<>();
                    stream.filter(Files::isRegularFile)
                            .filter(p -> p.getFileName().toString().endsWith(".rq"))
                            .sorted()
                            .forEach(files::add);
                    for (Path file : files) {
                        String fileName = file.getFileName().toString();
                        Matcher m = FILE_NAME.matcher(fileName);
                        if (!m.matches()) {
                            throw invalid(configKeyBase, fileName,
                                    "模板文件名须符合 std/<verb>-<target>.rq 或 std/<verb>.rq，verb ∈ " + VERBS);
                        }
                        String text = read(file, configKeyBase);
                        String queryType = validate(text, configKeyBase, fileName);
                        String fingerprint = sha256Hex(text);
                        found.put(fileName, new Template(
                                m.group(1), m.group(2), fileName, text, fingerprint, file, queryType));
                    }
                } catch (IOException e) {
                    throw invalid(configKeyBase, dir.toString(), "模板目录读取失败: " + e.getMessage());
                }
            } else {
                log.warn("模板目录缺少 std/ 子目录，仅用内置模板: {}", dir.toAbsolutePath());
            }
        } else {
            log.warn("模板目录不存在，仅用内置模板: {}", dir == null ? "(未配置)" : dir.toAbsolutePath());
        }

        Map<String, String> resolvedBindings = new LinkedHashMap<>();
        if (standard != null) {
            for (Map.Entry<String, Object> e : standard.entrySet()) {
                String verb = e.getKey();
                if (!VERBS.contains(verb)) {
                    throw invalid(configKeyBase + ".standard." + verb, null, "未知能力绑定: " + verb);
                }
                if (e.getValue() == null) {
                    continue;
                }
                String name = String.valueOf(e.getValue()).trim();
                if (name.isEmpty()) {
                    continue;
                }
                // 显式绑定须命中已校验模板，避免因拼写错误静默退回默认
                if (!found.containsKey(name)) {
                    throw invalid(configKeyBase + ".standard." + verb, name,
                            "绑定的模板不存在或位于 std/ 目录之外: " + name);
                }
                resolvedBindings.put(verb, name);
            }
        }
        Map<String, Template> sorted = new TreeMap<>(found);
        StringBuilder all = new StringBuilder();
        for (Map.Entry<String, Template> e : sorted.entrySet()) {
            all.append(e.getKey()).append(':').append(e.getValue().fingerprint()).append('\n');
        }
        return new Registry(Collections.unmodifiableMap(found),
                Collections.unmodifiableMap(resolvedBindings), sha256Hex(all.toString()));
    }

    /** 只读语法树校验：仅 SELECT / DESCRIBE / CONSTRUCT，且禁止 SERVICE 外连。 */
    public static String validate(String text, String configKeyBase, String file) {
        if (text == null || text.isBlank()) {
            throw invalid(configKeyBase, file, "模板内容为空");
        }
        Matcher lead = LEADING_KEYWORD.matcher(text);
        String type = lead.find() ? lead.group(1).toUpperCase(Locale.ROOT) : "";
        if (REJECTED_TYPES.contains(type)) {
            throw invalid(configKeyBase, file, "模板只允许 SELECT / DESCRIBE / CONSTRUCT，拒绝 " + type + " 语句");
        }
        if (!ALLOWED_TYPES.contains(type)) {
            throw invalid(configKeyBase, file, "无法识别的查询类型: " + type + "（仅允许 SELECT / DESCRIBE / CONSTRUCT）");
        }
        String probe = PLACEHOLDER.matcher(text).replaceAll(PLACEHOLDER_IRI);
        try {
            ParsedQuery parsed = new SPARQLParser().parseQuery(probe, "http://console.local/query");
            if (!((type.equals("SELECT") && parsed instanceof ParsedTupleQuery)
                    || ((type.equals("CONSTRUCT") || type.equals("DESCRIBE"))
                    && parsed instanceof ParsedGraphQuery))) {
                throw invalid(configKeyBase, file, "查询类型与语法树不一致: " + type);
            }
            rejectService(parsed, configKeyBase, file);
            return type;
        } catch (MalformedQueryException e) {
            throw invalid(configKeyBase, file, "SPARQL 语法树校验失败: " + e.getMessage());
        }
    }

    /** 按 verb + target 解析模板；显式绑定优先（支持 {target} 占位），其次 std/&lt;verb&gt;-&lt;target&gt;.rq，再 std/&lt;verb&gt;.rq。 */
    public Template resolve(String verb, String target) {
        reload();
        String bound = bindings.get(verb);
        if (bound != null) {
            String expanded = bound.replace("{target}", target == null ? "" : target);
            return templates.get(expanded);
        }
        String specific = verb + "-" + target + ".rq";
        Template exact = templates.get(specific);
        if (exact != null) {
            return exact;
        }
        return templates.get(verb + ".rq");
    }

    public String fingerprint() {
        reload();
        return fingerprint;
    }

    public List<Map<String, Object>> describe() {
        reload();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Template t : templates.values()) {
            out.add(t.toMap());
        }
        return out;
    }

    public boolean isEmpty() {
        reload();
        return templates.isEmpty();
    }

    private Path resolveDir(String configured) {
        if (configured == null || configured.isBlank()) {
            return null;
        }
        Path p = Path.of(configured);
        if (p.isAbsolute()) {
            return p.normalize();
        }
        return properties.resolvedSourceRoot().resolve(p).normalize();
    }

    private String signatureOf(ProfileDefaults.EffectiveProfile eff) {
        ProfileModel.QueriesModel q = eff.explicit().queries();
        String standard = q == null || q.standard() == null ? "" : q.standard().toString();
        return eff.templatesDir() + "|" + eff.explicit().contentHash() + "|" + standard;
    }

    private static String read(Path file, String configKeyBase) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw invalid(configKeyBase, file.getFileName().toString(), "模板读取失败: " + e.getMessage());
        }
    }

    private static void rejectService(ParsedQuery parsed, String configKeyBase, String file) {
        if (parsed.getTupleExpr() == null) {
            return;
        }
        AbstractQueryModelVisitor<RuntimeException> visitor = new AbstractQueryModelVisitor<>() {
            @Override
            public void meet(Service node) {
                throw invalid(configKeyBase, file, "模板禁止 SERVICE 外连");
            }
        };
        parsed.getTupleExpr().visit(visitor);
    }

    private static String sha256Hex(String text) {
        return "sha256:" + CanonicalNTriples.sha256(text);
    }

    private static ApiException invalid(String configKeyBase, String file, String reason) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("key", configKeyBase);
        if (file != null) {
            details.put("file", file);
        }
        details.put("reason", reason);
        return new ApiException(ErrorCode.PROFILE_INVALID, "查询模板校验失败: " + reason, details);
    }

    /** 纯扫描结果，供单测与注册表内部使用。 */
    public record Registry(Map<String, Template> templates, Map<String, String> bindings, String fingerprint) {
    }
}
