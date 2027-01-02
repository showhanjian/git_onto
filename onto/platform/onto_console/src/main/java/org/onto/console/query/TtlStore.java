package org.onto.console.query;

import org.eclipse.rdf4j.model.Model;
import org.eclipse.rdf4j.model.Statement;
import org.eclipse.rdf4j.model.impl.LinkedHashModel;
import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.repository.RepositoryConnection;
import org.eclipse.rdf4j.repository.sail.SailRepository;
import org.eclipse.rdf4j.rio.RDFFormat;
import org.eclipse.rdf4j.rio.RDFParseException;
import org.eclipse.rdf4j.rio.Rio;
import org.eclipse.rdf4j.sail.memory.MemoryStore;
import org.onto.console.ConsoleProperties;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 唯一 TTL 源内存仓（设计 §5.5、§2）。
 *
 * <p>解析 Profile 声明的 TTL 文件为 RDF4J 内存仓，按规范化 N-Triples 计算 SHA-256 指纹；
 * 维护加载时间、磁盘变更（stale）、Git 工作区脏标记与解析错误。重载先解析到临时仓，
 * 成功才原子切换；失败保留旧仓、旧指纹并记录行列。</p>
 */
public class TtlStore implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(TtlStore.class);
    private static final long WATCH_INTERVAL_MS = 1000L;
    private static final long GIT_TIMEOUT_SECONDS = 5L;

    private final Object lock = new Object();
    private final ConsoleProperties properties;

    private volatile TtlSourceSpec spec;
    private volatile SailRepository repository;
    private volatile String fingerprint;
    private volatile String loadedAt;
    private volatile ParseError parseError;

    /** 上次成功加载/探测时的磁盘原始字节哈希，用于未变更时跳过重复解析。 */
    private volatile String diskRawHash;
    private volatile String diskFingerprint;
    private volatile ParseError diskParseError;

    private ScheduledExecutorService watcher;

    public TtlStore(TtlSourceSpec spec, ConsoleProperties properties) {
        if (spec == null || spec.files() == null || spec.files().isEmpty()) {
            throw new IllegalArgumentException("TTL 源至少需要一个文件");
        }
        this.spec = spec;
        this.properties = properties;
    }

    /** 启动时加载，失败抛出统一错误包异常（strict 语义）。 */
    public LoadResult load() {
        synchronized (lock) {
            long start = System.nanoTime();
            TtlSourceSpec current = this.spec;
            SailRepository next = new SailRepository(new MemoryStore());
            next.init();
            try {
                for (Path file : current.files()) {
                    if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
                        throw new IOException("TTL 文件不存在或不可读: " + file.toAbsolutePath());
                    }
                    try (InputStream in = Files.newInputStream(file);
                         RepositoryConnection conn = next.getConnection()) {
                        conn.add(in, file.toAbsolutePath().toUri().toString(), RDFFormat.TURTLE);
                    }
                }
                String fp;
                long triples;
                try (RepositoryConnection conn = next.getConnection()) {
                    List<Statement> statements = new ArrayList<>();
                    conn.getStatements(null, null, null, false).forEach(statements::add);
                    fp = CanonicalNTriples.fingerprint(statements);
                    triples = statements.size();
                }
                this.repository = next;
                this.fingerprint = fp;
                this.loadedAt = OffsetDateTime.now(ZoneId.systemDefault()).toString();
                this.parseError = null;
                this.diskRawHash = rawHash(current.files());
                this.diskFingerprint = fp;
                this.diskParseError = null;
                log.info("TTL 已加载: profile={}, files={}, triples={}, fingerprint={}",
                        current.profile(), current.files().size(), triples, fp);
                return new LoadResult(fp, this.loadedAt, elapsedMs(start), triples);
            } catch (RDFParseException e) {
                closeQuietly(next);
                ParseError pe = new ParseError(Math.max(0, e.getLineNumber()),
                        Math.max(0, e.getColumnNumber()), e.getMessage());
                this.parseError = pe;
                throw parseFailure(current, pe);
            } catch (Exception e) {
                closeQuietly(next);
                ParseError pe = new ParseError(0, 0, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                this.parseError = pe;
                throw parseFailure(current, pe);
            }
        }
    }

    /** 显式重载；失败时旧仓与旧指纹不变。 */
    public LoadResult reload() {
        return load();
    }

    /** 切换 TTL 源并重载；供 Profile 热加载（T3）使用。 */
    public LoadResult updateSpec(TtlSourceSpec newSpec) {
        synchronized (lock) {
            this.spec = newSpec;
            return load();
        }
    }

    public Repository repository() {
        Repository current = this.repository;
        if (current == null) {
            throw new ApiException(ErrorCode.TTL_PARSE_FAILED, "TTL 内存仓尚未加载");
        }
        return current;
    }

    public String fingerprint() {
        return this.fingerprint;
    }

    public TtlSourceSpec spec() {
        return this.spec;
    }

    /** 文件状态四元组：fingerprint / worktreeDirty / loadedAt / stale / parseError / profile。 */
    public StatusSnapshot status() {
        DiskProbe probe = probeDisk();
        ParseError effectiveError = this.parseError != null ? this.parseError : probe.parseError();
        boolean stale = probe.parseError() != null
                || probe.fingerprint() == null
                || !probe.fingerprint().equals(this.fingerprint);
        return new StatusSnapshot(
                this.fingerprint,
                gitWorktreeDirty(),
                this.loadedAt,
                stale,
                effectiveError,
                this.spec.profile()
        );
    }

    /** 当 CONSOLE_RELOAD_ON_CHANGE=true 时启动轮询监听；重复调用无副作用。 */
    public synchronized void startWatching() {
        if (this.watcher != null) {
            return;
        }
        this.watcher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "onto-console-ttl-watch");
            t.setDaemon(true);
            return t;
        });
        this.watcher.scheduleWithFixedDelay(() -> {
            try {
                if (status().stale()) {
                    LoadResult r = load();
                    log.info("TTL 变更自动重载完成: fingerprint={}", r.fingerprint());
                }
            } catch (ApiException e) {
                log.warn("TTL 自动重载失败，保留旧内存仓: {}", e.message());
            } catch (Exception e) {
                log.warn("TTL 监听异常", e);
            }
        }, WATCH_INTERVAL_MS, WATCH_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void close() {
        if (this.watcher != null) {
            this.watcher.shutdownNow();
            this.watcher = null;
        }
        if (this.repository != null) {
            this.repository.shutDown();
            this.repository = null;
        }
    }

    private DiskProbe probeDisk() {
        TtlSourceSpec current = this.spec;
        String raw = rawHash(current.files());
        if (raw == null) {
            return new DiskProbe(null, new ParseError(0, 0, "TTL 文件不存在或不可读"));
        }
        if (raw.equals(this.diskRawHash)) {
            return new DiskProbe(this.diskFingerprint, this.diskParseError);
        }
        Model model = new LinkedHashModel();
        try {
            for (Path file : current.files()) {
                try (InputStream in = Files.newInputStream(file)) {
                    model.addAll(Rio.parse(in, file.toAbsolutePath().toUri().toString(), RDFFormat.TURTLE));
                }
            }
            String fp = CanonicalNTriples.fingerprint(model);
            this.diskRawHash = raw;
            this.diskFingerprint = fp;
            this.diskParseError = null;
            return new DiskProbe(fp, null);
        } catch (RDFParseException e) {
            return cacheDiskError(raw, new ParseError(Math.max(0, e.getLineNumber()),
                    Math.max(0, e.getColumnNumber()), e.getMessage()));
        } catch (IOException e) {
            return cacheDiskError(raw, new ParseError(0, 0, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    private DiskProbe cacheDiskError(String raw, ParseError error) {
        this.diskRawHash = raw;
        this.diskFingerprint = null;
        this.diskParseError = error;
        return new DiskProbe(null, error);
    }

    private boolean gitWorktreeDirty() {
        Path root = this.properties == null ? null : this.properties.resolvedRepoRoot();
        if (root == null || !Files.exists(root.resolve(".git"))) {
            return false;
        }
        List<String> cmd = new ArrayList<>(List.of("git", "status", "--porcelain", "-z"));
        List<String> files = new ArrayList<>();
        for (Path f : this.spec.files()) {
            Path abs = f.toAbsolutePath().normalize();
            if (abs.startsWith(root)) {
                files.add(root.relativize(abs).toString().replace('\\', '/'));
            }
        }
        if (!files.isEmpty()) {
            cmd.add("--");
            cmd.addAll(files);
        }
        ProcessBuilder pb = new ProcessBuilder(cmd)
                .directory(root.toFile())
                .redirectErrorStream(true);
        try {
            Process p = pb.start();
            boolean done = p.waitFor(GIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                return false;
            }
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return !out.isEmpty();
        } catch (Exception e) {
            log.debug("git status 不可用，worktreeDirty 按 false 处理: {}", e.getMessage());
            return false;
        }
    }

    private static String rawHash(List<Path> files) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            for (Path f : files) {
                if (!Files.isRegularFile(f) || !Files.isReadable(f)) {
                    return null;
                }
                md.update(f.toAbsolutePath().toString().getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
                md.update(Files.readAllBytes(f));
            }
            return toHex(md.digest());
        } catch (Exception e) {
            return null;
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(Character.forDigit((b >>> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static ApiException parseFailure(TtlSourceSpec spec, ParseError pe) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("line", pe.line());
        details.put("column", pe.column());
        details.put("file", spec.files().get(0).toAbsolutePath().toString());
        log.warn("TTL 解析失败: {} (line={}, column={})", pe.message(), pe.line(), pe.column());
        return new ApiException(ErrorCode.TTL_PARSE_FAILED, pe.message(), details);
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
    }

    private static void closeQuietly(SailRepository repo) {
        try {
            repo.shutDown();
        } catch (Exception ignored) {
            // 保留原始解析异常
        }
    }

    public record TtlSourceSpec(List<Path> files, String profile, boolean strict) {
        public TtlSourceSpec {
            files = List.copyOf(files);
            if (profile == null || profile.isBlank()) {
                profile = "default";
            }
        }
    }

    public record ParseError(long line, long column, String message) {
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("line", line);
            map.put("column", column);
            map.put("message", message);
            return map;
        }
    }

    public record StatusSnapshot(
            String fingerprint,
            boolean worktreeDirty,
            String loadedAt,
            boolean stale,
            ParseError parseError,
            String profile
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("fingerprint", fingerprint);
            map.put("worktreeDirty", worktreeDirty);
            map.put("loadedAt", loadedAt);
            map.put("stale", stale);
            map.put("parseError", parseError == null ? null : parseError.toMap());
            map.put("profile", profile);
            return map;
        }
    }

    public record LoadResult(String fingerprint, String loadedAt, long elapsedMs, long tripleCount) {
    }

    private record DiskProbe(String fingerprint, ParseError parseError) {
    }
}
