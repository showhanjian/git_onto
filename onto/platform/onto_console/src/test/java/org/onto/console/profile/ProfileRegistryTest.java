package org.onto.console.profile;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.onto.console.ConsoleProperties;
import org.onto.console.query.TtlStore;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfileRegistryTest {

    private static final String TTL = """
            @prefix ex: <http://example.org/onto#> .
            @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .

            ex:Fact1 a ex:FactType ; rdfs:label "事实1" ; ex:relatesTo ex:Fact2 .
            ex:Fact2 a ex:FactType ; rdfs:label "事实2" .
            ex:ActionDef a ex:Action ; rdfs:label "动作定义" .
            ex:Occ1 a ex:ActionOccurrence ; ex:onFact ex:Fact1 ; ex:ofAction ex:ActionDef .
            """;

    private static final String MIN_PROFILE = """
            profile: min
            version: 1
            # 最小 Profile：仅 source.file 必填
            source: { file: sample.ttl }
            """;

    @TempDir
    Path temp;

    private ConsoleProperties props(String profileText) throws Exception {
        Files.writeString(temp.resolve("sample.ttl"), TTL, StandardCharsets.UTF_8);
        Files.writeString(temp.resolve("test.profile.yaml"), profileText, StandardCharsets.UTF_8);
        ConsoleProperties p = new ConsoleProperties();
        p.setRepoRoot(temp.toString());
        p.setSourceRoot(temp.toString());
        p.setProfile(temp.resolve("test.profile.yaml").toString());
        return p;
    }

    private TtlStore store(ConsoleProperties p) {
        TtlStore store = new TtlStore(ProfileLoader.loadSpec(p), p);
        store.load();
        return store;
    }

    @Test
    void 最小Profile可启动且生效值按默认与推导合成() throws Exception {
        ConsoleProperties p = props(MIN_PROFILE);
        TtlStore store = store(p);
        ProfileRegistry reg = new ProfileRegistry(p, store);
        ProfileDefaults.EffectiveProfile eff = reg.effective();
        assertEquals("min", eff.explicit().name());
        assertTrue(eff.prefixes().containsKey("ex"));
        assertEquals("http://example.org/onto#", eff.iriBase());
        assertEquals("ttl", eff.readSource());
        assertTrue(eff.readStrict());
        assertEquals(List.of(), eff.targets());
        assertEquals(List.of(), eff.factRelations());
        assertNull(eff.occurredAction());
        assertEquals(9, eff.categories().size());
        assertEquals(20, eff.itemsPerCategory());
        assertEquals(24, eff.fanout());
        assertEquals(80, eff.nodes());
        assertEquals(List.of(), eff.editTargets());
        assertFalse(eff.editCommit());
        assertEquals(50, eff.pageSize());

        Map<String, Map<String, Object>> byKey = new LinkedHashMap<>();
        for (Map<String, Object> item : reg.configItems()) {
            byKey.put(String.valueOf(item.get("key")), item);
        }
        assertEquals("derived", byKey.get("namespace.prefixes").get("source"));
        assertEquals("derived", byKey.get("namespace.iriBase").get("source"));
        assertEquals("default", byKey.get("edit.targets").get("source"));
        assertEquals("ttl", byKey.get("read.source").get("default"));
        assertEquals(false, byKey.get("read.source").get("editable"));
        assertEquals(true, byKey.get("edit.targets").get("editable"));
        assertEquals("explicit", byKey.get("source.file").get("source"));
        store.close();
    }

    @Test
    void 显式声明合法时生效值覆盖推导且忽略流程块() throws Exception {
        String yaml = """
                profile: explicit
                version: 1
                gates: { ignored: true }
                publish: { ignored: true }
                baseline: { ignored: true }
                namespace: { prefixes: { ex: "http://example.org/onto#" } }
                targets:
                  - key: fact
                    layer: L3
                    type: "ex:FactType"
                    fields:
                      - { key: id, path: "@id", label: 标识, datatype: iri }
                      - { key: relation, path: ex:relatesTo, label: 关联, datatype: ref, ref: fact }
                  - key: action
                    layer: L5
                    type: "ex:Action"
                    fields:
                      - { key: id, path: "@id", datatype: iri }
                  - key: action-occurrence
                    layer: L5
                    type: "ex:ActionOccurrence"
                    fields:
                      - { key: onFact, path: ex:onFact, label: 事实, datatype: ref, ref: fact }
                graph:
                  plane1:
                    factRelations: [ex:relatesTo]
                    occurredAction: { target: action-occurrence, onFact: ex:onFact, ofAction: ex:ofAction }
                  budget: { factHops: 2, fanout: 12, nodes: 40 }
                edit: { targets: [action-occurrence], commit: false }
                view: { home: { layer: L3, target: fact }, pageSize: 20 }
                source: { file: sample.ttl }
                """;
        ConsoleProperties p = props(yaml);
        TtlStore store = store(p);
        ProfileRegistry reg = new ProfileRegistry(p, store);
        assertEquals(3, reg.loaded().warnings().size());
        assertEquals(3, reg.effective().targets().size());
        assertEquals(List.of("ex:relatesTo"), reg.effective().factRelations());
        assertNotNull(reg.effective().occurredAction());
        assertEquals(2, reg.effective().factHops());
        assertEquals(12, reg.effective().fanout());
        assertEquals(40, reg.effective().nodes());
        assertEquals(List.of("action-occurrence"), reg.effective().editTargets());
        assertEquals(20, reg.effective().pageSize());
        store.close();
    }

    @Test
    void 显式声明不存在的类型谓词或引用时422并定位键() throws Exception {
        String unknownType = """
                profile: bad
                targets:
                  - key: fact
                    layer: L3
                    type: "ex:NoSuchType"
                    fields: [{ key: id, path: "@id", datatype: iri }]
                source: { file: sample.ttl }
                """;
        ConsoleProperties p = props(unknownType);
        TtlStore store = store(p);
        ApiException ex = assertThrows(ApiException.class, () -> new ProfileRegistry(p, store));
        assertEquals(ErrorCode.PROFILE_TTL_MISMATCH, ex.error());
        assertEquals("targets[0].type", ex.details().get("key"));
        assertTrue(ex.details().containsKey("errors"));

        String unknownPred = """
                profile: bad
                targets:
                  - key: fact
                    layer: L3
                    type: "ex:FactType"
                    fields: [{ key: x, path: ex:noSuchPred, datatype: string }]
                source: { file: sample.ttl }
                """;
        ConsoleProperties p2 = props(unknownPred);
        ApiException ex2 = assertThrows(ApiException.class, () -> new ProfileRegistry(p2, store));
        assertEquals(ErrorCode.PROFILE_TTL_MISMATCH, ex2.error());
        assertEquals("targets[0].fields[0].path", ex2.details().get("key"));

        String badRef = """
                profile: bad
                targets:
                  - key: fact
                    layer: L3
                    type: "ex:FactType"
                    fields: [{ key: x, path: ex:relatesTo, datatype: ref, ref: ghost }]
                source: { file: sample.ttl }
                """;
        ConsoleProperties p3 = props(badRef);
        ApiException ex3 = assertThrows(ApiException.class, () -> new ProfileRegistry(p3, store));
        assertEquals("targets[0].fields[0].ref", ex3.details().get("key"));

        String badEdit = "profile: bad\nedit: { targets: [ghost] }\nsource: { file: sample.ttl }\n";
        ConsoleProperties p4 = props(badEdit);
        ApiException ex4 = assertThrows(ApiException.class, () -> new ProfileRegistry(p4, store));
        assertEquals("edit.targets[0]", ex4.details().get("key"));
        store.close();
    }

    @Test
    void 配置保存最小改写保留注释并恢复默认() throws Exception {
        String withTarget = """
                profile: min
                version: 1
                # 最小 Profile：仅 source.file 必填
                targets:
                  - key: fact
                    layer: L3
                    type: "ex:FactType"
                    fields:
                      - { key: id, path: "@id", datatype: iri }
                source: { file: sample.ttl }
                """;
        ConsoleProperties p = props(withTarget);
        TtlStore store = store(p);
        ProfileRegistry reg = new ProfileRegistry(p, store);
        Path profilePath = temp.resolve("test.profile.yaml");

        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("edit.targets", List.of("fact"));
        changes.put("graph.budget.factHops", 2);
        reg.updateConfig(changes);

        String text = Files.readString(profilePath, StandardCharsets.UTF_8);
        assertTrue(text.contains("# 最小 Profile：仅 source.file 必填"), "注释必须保留");
        assertTrue(text.contains("targets: [fact]"));
        assertTrue(text.contains("factHops: 2"));
        assertEquals(24, reg.effective().fanout());
        assertEquals(List.of("fact"), reg.effective().editTargets());
        assertEquals(2, reg.effective().factHops());

        Map<String, Object> reset = new LinkedHashMap<>();
        reset.put("edit.targets", null);
        reset.put("graph.budget.factHops", null);
        reg.updateConfig(reset);
        String restored = Files.readString(profilePath, StandardCharsets.UTF_8);
        assertTrue(restored.contains("# 最小 Profile：仅 source.file 必填"));
        assertEquals(List.of(), reg.effective().editTargets());
        assertEquals(1, reg.effective().factHops());
        store.close();
    }

    @Test
    void 从TTL发现为只读且给出候选目标与字段() throws Exception {
        ConsoleProperties p = props(MIN_PROFILE);
        TtlStore store = store(p);
        ProfileRegistry reg = new ProfileRegistry(p, store);
        Path profilePath = temp.resolve("test.profile.yaml");
        byte[] before = Files.readAllBytes(profilePath);

        Map<String, Object> discovered = reg.discover();
        assertEquals("http://example.org/onto#", discovered.get("primaryPrefix"));
        assertTrue(((Number) discovered.get("tripleCount")).intValue() >= 8);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> targets = (List<Map<String, Object>>) discovered.get("targets");
        assertFalse(targets.isEmpty());
        assertTrue(targets.stream().anyMatch(t -> "ex:FactType".equals(t.get("type"))));
        assertFalse(((List<?>) discovered.get("factRelations")).isEmpty());
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(profilePath)), "discover 不得写文件");
        store.close();
    }
}
