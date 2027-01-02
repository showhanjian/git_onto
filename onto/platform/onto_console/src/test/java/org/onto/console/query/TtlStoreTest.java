package org.onto.console.query;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.onto.console.ConsoleProperties;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TtlStoreTest {

    private static final String TTL_A = """
            @prefix ex: <http://example.org/onto#> .
            ex:A ex:p ex:B .
            """;

    private static final String TTL_B = """
            @prefix ex: <http://example.org/onto#> .
            ex:A ex:p ex:B .
            ex:B ex:p ex:C .
            """;

    private static final String TTL_BAD = """
            @prefix ex: <http://example.org/onto#> .
            ex:A ex:p [ ex:q ] .
            """;

    @TempDir
    Path temp;

    private ConsoleProperties properties(Path root) {
        ConsoleProperties p = new ConsoleProperties();
        p.setRepoRoot(root.toString());
        p.setSourceRoot(root.toString());
        return p;
    }

    private TtlStore.TtlSourceSpec spec(Path file) {
        return new TtlStore.TtlSourceSpec(List.of(file), "demo", true);
    }

    private void git(String... args) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(args).directory(temp.toFile()).redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, p.waitFor(), () -> "git 命令失败: " + out);
    }

    @Test
    void 正常脏与已变更未重载四态判定() throws Exception {
        git("git", "init", "-q");
        git("git", "config", "user.email", "console@example.org");
        git("git", "config", "user.name", "console-test");
        Path ttl = temp.resolve("sample.ttl");
        Path profile = temp.resolve("demo.profile.yaml");
        Files.writeString(ttl, TTL_A, StandardCharsets.UTF_8);
        Files.writeString(profile, "profile: demo\nread: { source: ttl, strict: true }\nsource: { file: sample.ttl }\n", StandardCharsets.UTF_8);
        git("git", "add", "sample.ttl", "demo.profile.yaml");
        git("git", "commit", "-q", "-m", "init");

        ConsoleProperties props = properties(temp);
        props.setProfile(profile.toString());
        TtlStore store = new TtlStore(org.onto.console.profile.ProfileLoader.loadSpec(props), props);
        TtlStore.LoadResult first = store.load();
        assertTrue(first.fingerprint().startsWith("sha256:"));
        assertEquals(1, first.tripleCount());

        TtlStore.StatusSnapshot normal = store.status();
        assertEquals(first.fingerprint(), normal.fingerprint());
        assertFalse(normal.worktreeDirty());
        assertFalse(normal.stale());
        assertNull(normal.parseError());
        assertEquals("demo", normal.profile());
        assertNotNull(normal.loadedAt());

        // 修改工作区 TTL：工作区脏 + 已变更未重载；内存仓仍返回旧指纹
        Files.writeString(ttl, TTL_B, StandardCharsets.UTF_8);
        TtlStore.StatusSnapshot changed = store.status();
        assertTrue(changed.worktreeDirty());
        assertTrue(changed.stale());
        assertEquals(first.fingerprint(), changed.fingerprint());
        assertNull(changed.parseError());

        TtlStore.LoadResult second = store.reload();
        assertNotEquals(first.fingerprint(), second.fingerprint());
        assertEquals(2, second.tripleCount());
        TtlStore.StatusSnapshot reloaded = store.status();
        assertFalse(reloaded.stale());
        assertTrue(reloaded.worktreeDirty());

        git("git", "add", "sample.ttl");
        git("git", "commit", "-q", "-m", "update");
        assertFalse(store.status().worktreeDirty());
        store.close();
    }

    @Test
    void 重载解析失败保留旧指纹与旧仓并定位行列() throws Exception {
        Path ttl = temp.resolve("sample.ttl");
        Files.writeString(ttl, TTL_A, StandardCharsets.UTF_8);
        ConsoleProperties props = properties(temp);
        TtlStore store = new TtlStore(spec(ttl), props);
        String oldFingerprint = store.load().fingerprint();

        Files.writeString(ttl, TTL_BAD, StandardCharsets.UTF_8);
        ApiException ex = assertThrows(ApiException.class, store::reload);
        assertEquals(ErrorCode.TTL_PARSE_FAILED, ex.error());
        assertTrue(ex.details().containsKey("line"));
        assertTrue(((Number) ex.details().get("line")).longValue() > 0);
        assertTrue(((Number) ex.details().get("column")).longValue() >= 0);

        TtlStore.StatusSnapshot failed = store.status();
        assertEquals(oldFingerprint, failed.fingerprint());
        assertTrue(failed.stale());
        assertNotNull(failed.parseError());
        assertTrue(failed.parseError().line() > 0);
        assertTrue(failed.parseError().message() != null && !failed.parseError().message().isBlank());
        assertEquals(Map.of("line", failed.parseError().line(),
                        "column", failed.parseError().column(),
                        "message", failed.parseError().message()),
                failed.toMap().get("parseError"));

        // 旧内存仓仍可查询旧三元组
        try (var conn = store.repository().getConnection()) {
            assertTrue(conn.hasStatement(null, null, null, false));
        }

        Files.writeString(ttl, TTL_A, StandardCharsets.UTF_8);
        assertEquals(oldFingerprint, store.reload().fingerprint());
        assertFalse(store.status().stale());
        assertNull(store.status().parseError());
        store.close();
    }

    @Test
    void 启动时坏语法与缺失文件按统一错误包拒绝() throws Exception {
        Path ttl = temp.resolve("sample.ttl");
        Files.writeString(ttl, TTL_BAD, StandardCharsets.UTF_8);
        ConsoleProperties props = properties(temp);
        TtlStore bad = new TtlStore(spec(ttl), props);
        ApiException ex = assertThrows(ApiException.class, bad::load);
        assertEquals(ErrorCode.TTL_PARSE_FAILED, ex.error());
        assertEquals(2L, ((Number) ex.details().get("line")).longValue());
        bad.close();

        TtlStore missing = new TtlStore(spec(temp.resolve("not-exists.ttl")), props);
        ApiException missingEx = assertThrows(ApiException.class, missing::load);
        assertEquals(ErrorCode.TTL_PARSE_FAILED, missingEx.error());
        assertTrue(String.valueOf(missingEx.details().get("file")).contains("not-exists.ttl"));
        missing.close();
    }

    @Test
    void 最小Profile仅含sourcefile可解析且非法readsource被拒() throws Exception {
        Path ttl = temp.resolve("sample.ttl");
        Files.writeString(ttl, TTL_A, StandardCharsets.UTF_8);
        Path profile = temp.resolve("min.profile.yaml");
        Files.writeString(profile, "source:\n  file: sample.ttl\n", StandardCharsets.UTF_8);
        ConsoleProperties props = properties(temp);
        props.setProfile(profile.toString());
        TtlStore.TtlSourceSpec minimal = org.onto.console.profile.ProfileLoader.loadSpec(props);
        assertEquals(List.of(ttl), minimal.files());
        assertEquals("min", minimal.profile());
        assertTrue(minimal.strict());

        Files.writeString(profile, "read: { source: endpoint }\nsource: { file: sample.ttl }\n", StandardCharsets.UTF_8);
        ApiException ex = assertThrows(ApiException.class, () -> org.onto.console.profile.ProfileLoader.loadSpec(props));
        assertEquals(ErrorCode.PROFILE_INVALID, ex.error());
        assertEquals("read.source", ex.details().get("key"));

        Files.writeString(profile, "profile: empty\n", StandardCharsets.UTF_8);
        ApiException missing = assertThrows(ApiException.class, () -> org.onto.console.profile.ProfileLoader.loadSpec(props));
        assertEquals(ErrorCode.PROFILE_INVALID, missing.error());
        assertEquals("source.file", missing.details().get("key"));
    }
}
