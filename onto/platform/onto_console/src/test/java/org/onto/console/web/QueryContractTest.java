package org.onto.console.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T6 契约：六层 × 六能力 36 组、跨层 search、分层 validate 正反例。 */
@SpringBootTest
@AutoConfigureMockMvc
class QueryContractTest {

    private static final String TTL = """
            @prefix ex: <http://example.org/t6#> .
            @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
            @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
            ex:Meta-OK a ex:MetaType ; rdfs:label "元类型定义" ; ex:metaPred "装配谓词" .
            ex:Meta-Bad a ex:MetaType ; ex:metaPred "缺少标签" .
            ex:Concept-OK a ex:ConceptType ; rdfs:label "概念定义" ; ex:cardinality "1"^^xsd:integer .
            ex:Concept-Bad a ex:ConceptType ; rdfs:label "概念定义二" ; ex:cardinality "not-a-number" .
            ex:Fact-OK a ex:FactType ; rdfs:label "事实甲" ; ex:note "描述字段包含关键词" ;
              ex:amount "10"^^xsd:decimal ; ex:relatesTo ex:Fact-OK2 .
            ex:Fact-OK2 a ex:FactType ; rdfs:label "事实乙" ; ex:note "普通事实" .
            ex:Fact-Bad a ex:FactType ; rdfs:label "事实丙" ; ex:relatesTo ex:MissingFact .
            ex:Rule-OK a ex:RuleType ; rdfs:label "判据甲" ; ex:criterion "金额必须大于零" ;
              ex:targets ex:Fact-OK .
            ex:Rule-Bad a ex:RuleType ; rdfs:label "判据乙" ; ex:criterion "状态必须为生效" ;
              ex:targets ex:MissingFact .
            ex:Action-OK a ex:ActionType ; rdfs:label "动作甲" ; ex:appliesTo ex:Fact-OK ;
              ex:guardedBy ex:Rule-OK .
            ex:Action-Bad a ex:ActionType ; rdfs:label "动作乙" ; ex:guardedBy ex:MissingRule .
            ex:Event-OK a ex:EventType ; rdfs:label "事件甲" ; ex:producedBy ex:Action-OK .
            ex:Event-Bad a ex:EventType ; rdfs:label "事件乙" ; ex:producedBy ex:MissingAction .
            """;

    private static final String PROFILE = """
            profile: t6-contract
            version: 1
            read: { source: ttl, format: turtle, strict: true }
            targets:
              - key: meta
                layer: L1
                type: "ex:MetaType"
                labelProperty: rdfs:label
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: label, path: rdfs:label, datatype: string }
                  - { key: metaPred, path: ex:metaPred, datatype: string }
              - key: concept
                layer: L2
                type: "ex:ConceptType"
                labelProperty: rdfs:label
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: label, path: rdfs:label, datatype: string }
                  - { key: cardinality, path: ex:cardinality, datatype: integer }
              - key: fact
                layer: L3
                type: "ex:FactType"
                labelProperty: rdfs:label
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: label, path: rdfs:label, datatype: string }
                  - { key: note, path: ex:note, datatype: text }
                  - { key: amount, path: ex:amount, datatype: decimal }
                  - { key: relations, path: ex:relatesTo, datatype: ref, ref: fact, cardinality: many }
              - key: rule
                layer: L4
                type: "ex:RuleType"
                labelProperty: rdfs:label
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: label, path: rdfs:label, datatype: string }
                  - { key: criterion, path: ex:criterion, datatype: text, facet: criterion }
                  - { key: targets, path: ex:targets, datatype: ref, ref: fact }
              - key: action
                layer: L5
                type: "ex:ActionType"
                labelProperty: rdfs:label
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: label, path: rdfs:label, datatype: string }
                  - { key: appliesTo, path: ex:appliesTo, datatype: ref, ref: fact }
                  - { key: guards, path: ex:guardedBy, datatype: ref, ref: rule }
              - key: event
                layer: L6
                type: "ex:EventType"
                labelProperty: rdfs:label
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: label, path: rdfs:label, datatype: string }
                  - { key: producedBy, path: ex:producedBy, datatype: ref, ref: action }
            edit: { targets: [], commit: false }
            source: { file: sample.ttl }
            """;

    private static final List<String> LAYERS = List.of("L1", "L2", "L3", "L4", "L5", "L6");
    private static final List<String> VERBS = List.of(
            "describe", "list", "get", "neighbors", "search", "validate");

    private static final Path TEMP;

    static {
        try {
            TEMP = Files.createTempDirectory("onto-console-t6-contract");
            Files.writeString(TEMP.resolve("sample.ttl"), TTL, StandardCharsets.UTF_8);
            Files.writeString(TEMP.resolve("contract.profile.yaml"), PROFILE, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("console.profile", () -> TEMP.resolve("contract.profile.yaml").toString());
        registry.add("console.source-root", () -> TEMP.toString());
        registry.add("console.repo-root", () -> TEMP.toString());
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper mapper;

    private JsonNode query(String body) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return mapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private static void assertInvariants(JsonNode response) {
        assertNotNull(response.path("schema").path("fields"));
        Set<String> schemaKeys = new LinkedHashSet<>();
        for (JsonNode f : response.path("schema").path("fields")) {
            schemaKeys.add(f.path("key").asText());
        }
        assertTrue(response.has("rows") && response.path("rows").isArray(), "rows 须为数组");
        for (JsonNode row : response.path("rows")) {
            Set<String> rowKeys = new LinkedHashSet<>();
            row.fieldNames().forEachRemaining(rowKeys::add);
            assertEquals(schemaKeys, rowKeys, "rows 键集合须等于 schema.fields[].key");
            for (JsonNode f : response.path("schema").path("fields")) {
                String key = f.path("key").asText();
                if ("many".equals(f.path("cardinality").asText())) {
                    assertTrue(row.path(key).isArray(), "多值字段恒为数组: " + key);
                }
                if ("ref".equals(f.path("datatype").asText()) && !row.path(key).isNull()) {
                    JsonNode ref = row.path(key).isArray()
                            ? (row.path(key).isEmpty() ? null : row.path(key).get(0)) : row.path(key);
                    if (ref != null) {
                        assertTrue(ref.has("id") && ref.has("label"), "ref 须为 {id,label}: " + key);
                    }
                }
            }
        }
        JsonNode meta = response.path("meta");
        for (String k : List.of("source", "fingerprint", "worktreeDirty", "stale",
                "truncated", "itemsTruncated", "elapsedMs", "profile", "generatedAt")) {
            assertTrue(meta.has(k), "meta 缺少字段: " + k);
        }
        assertEquals("ttl", meta.path("source").asText());
        assertTrue(meta.path("fingerprint").asText().startsWith("sha256:"));
        assertEquals("t6-contract", meta.path("profile").asText());
    }

    @Test
    void 六层乘六能力36组契约响应结构一致() throws Exception {
        int checked = 0;
        for (String layer : LAYERS) {
            String firstId = firstIdOf(layer);
            assertNotNull(firstId, "每层须有至少一个实例: " + layer);
            for (String verb : VERBS) {
                String body = "{\"layer\":\"" + layer + "\",\"verb\":\"" + verb + "\""
                        + ("get".equals(verb) ? ",\"id\":\"" + firstId + "\"" : "") + "}";
                JsonNode res = query(body);
                assertInvariants(res);
                assertEquals(layer, res.path("schema").path("layer").asText());
                checked++;
            }
        }
        assertEquals(36, checked);
    }

    @Test
    void search限定标签描述与判据文本并支持结构化过滤() throws Exception {
        JsonNode byLabel = query("{\"layer\":\"L3\",\"verb\":\"search\",\"where\":{\"text\":\"事实甲\"}}");
        assertInvariants(byLabel);
        assertEquals(1, byLabel.path("total").asInt());
        assertEquals("ex:Fact-OK", byLabel.path("rows").get(0).path("id").asText());

        JsonNode byDesc = query("{\"layer\":\"L3\",\"verb\":\"search\",\"where\":{\"text\":\"描述字段\"}}");
        assertEquals("ex:Fact-OK", byDesc.path("rows").get(0).path("id").asText());

        JsonNode byCriterion = query("{\"layer\":\"L4\",\"verb\":\"search\",\"where\":{\"text\":\"金额必须大于零\"}}");
        assertInvariants(byCriterion);
        assertEquals(1, byCriterion.path("total").asInt());
        assertEquals("ex:Rule-OK", byCriterion.path("rows").get(0).path("id").asText());

        JsonNode byId = query("{\"layer\":\"L3\",\"verb\":\"search\",\"where\":{\"text\":\"Fact-OK2\"}}");
        assertEquals("ex:Fact-OK2", byId.path("rows").get(0).path("id").asText());

        // 非检索字段（integer 字面量）不应被 search 文本命中
        JsonNode nonSearchable = query("{\"layer\":\"L2\",\"verb\":\"search\",\"where\":{\"text\":\"not-a-number\"}}");
        assertEquals(0, nonSearchable.path("total").asInt());

        JsonNode byField = query("{\"layer\":\"L3\",\"verb\":\"search\",\"where\":{\"filter\":{\"amount\":\"10\"}}}");
        assertInvariants(byField);
        assertEquals("ex:Fact-OK", byField.path("rows").get(0).path("id").asText());

        JsonNode empty = query("{\"layer\":\"L3\",\"verb\":\"search\",\"where\":{\"text\":\"不存在的关键词\"}}");
        assertInvariants(empty);
        assertEquals(0, empty.path("total").asInt());
        assertTrue(empty.path("rows").isEmpty());
    }

    @Test
    void 跨层search按层分组并返回统一投影() throws Exception {
        JsonNode res = query("{\"verb\":\"search\",\"where\":{\"text\":\"甲\"}}");
        assertInvariants(res);
        assertEquals(4, res.path("total").asInt());

        JsonNode groups = res.path("catalog").path("groups");
        assertTrue(groups.isArray());
        assertEquals(6, groups.size());
        List<String> groupLayers = new ArrayList<>();
        for (JsonNode g : groups) {
            groupLayers.add(g.path("layer").asText());
        }
        assertEquals(LAYERS, groupLayers);

        Set<String> hitLayers = new LinkedHashSet<>();
        for (JsonNode row : res.path("rows")) {
            hitLayers.add(row.path("layer").asText());
        }
        assertEquals(Set.of("L3", "L4", "L5", "L6"), hitLayers);

        JsonNode l4 = groups.get(3).path("targets").get(0);
        assertEquals("rule", l4.path("target").asText());
        assertEquals(1, l4.path("total").asInt());
        assertEquals("ex:Rule-OK", l4.path("rows").get(0).path("id").asText());
        assertInvariantsChild(l4);
    }

    @Test
    void 跨层search空结果不报错且仍按层分组() throws Exception {
        JsonNode res = query("{\"verb\":\"search\",\"where\":{\"text\":\"绝无此词\"}}");
        assertInvariants(res);
        assertEquals(0, res.path("total").asInt());
        assertTrue(res.path("rows").isEmpty());
        assertEquals(6, res.path("catalog").path("groups").size());
        assertFalse(res.path("meta").path("truncated").asBoolean());
    }

    @Test
    void validate六层正反例给出成立不成立与不可判定() throws Exception {
        assertEquals("成立", statusOf("L1", "ex:Meta-OK"));
        assertEquals("不成立", statusOf("L1", "ex:Meta-Bad"));

        assertEquals("成立", statusOf("L2", "ex:Concept-OK"));
        assertEquals("不成立", statusOf("L2", "ex:Concept-Bad"));

        assertEquals("成立", statusOf("L3", "ex:Fact-OK"));
        assertEquals("不成立", statusOf("L3", "ex:Fact-Bad"));

        assertEquals("不可判定", statusOf("L4", "ex:Rule-OK"));
        assertTrue(statusMessage("L4", "ex:Rule-OK").contains("判据为文本"));
        assertEquals("不成立", statusOf("L4", "ex:Rule-Bad"));

        assertEquals("成立", statusOf("L5", "ex:Action-OK"));
        assertEquals("不成立", statusOf("L5", "ex:Action-Bad"));

        assertEquals("成立", statusOf("L6", "ex:Event-OK"));
        assertEquals("不成立", statusOf("L6", "ex:Event-Bad"));

        JsonNode all = query("{\"layer\":\"L4\",\"verb\":\"validate\"}");
        assertInvariants(all);
        assertEquals(2, all.path("total").asInt());
        Set<String> allowed = Set.of("成立", "不成立", "不可判定", "—");
        for (JsonNode row : all.path("rows")) {
            assertTrue(allowed.contains(row.path("status").asText()), "校验状态须为四态之一");
        }
    }

    @Test
    void search与validate非法请求走统一错误包() throws Exception {
        mvc.perform(post("/api/v1/query").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"verb\":\"validate\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/query").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"layer\":\"L3\",\"verb\":\"validate\",\"select\":[\"label\"]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/query").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"verb\":\"search\",\"where\":{\"text\":123}}"))
                .andExpect(status().isBadRequest());
    }

    private String firstIdOf(String layer) throws Exception {
        JsonNode res = query("{\"layer\":\"" + layer + "\",\"verb\":\"list\"}");
        return res.path("rows").isEmpty() ? null : res.path("rows").get(0).path("id").asText();
    }

    private String statusOf(String layer, String id) throws Exception {
        JsonNode res = query("{\"layer\":\"" + layer + "\",\"verb\":\"validate\",\"id\":\"" + id + "\"}");
        assertEquals(1, res.path("rows").size(), "validate 单资源应返回一行: " + layer + "/" + id);
        return res.path("rows").get(0).path("status").asText();
    }

    private String statusMessage(String layer, String id) throws Exception {
        JsonNode res = query("{\"layer\":\"" + layer + "\",\"verb\":\"validate\",\"id\":\"" + id + "\"}");
        return res.path("rows").get(0).path("message").asText();
    }

    private static void assertInvariantsChild(JsonNode group) {
        Set<String> keys = new LinkedHashSet<>();
        for (JsonNode f : group.path("schema").path("fields")) {
            keys.add(f.path("key").asText());
        }
        for (JsonNode row : group.path("rows")) {
            Set<String> rowKeys = new LinkedHashSet<>();
            row.fieldNames().forEachRemaining(rowKeys::add);
            assertEquals(keys, rowKeys);
        }
    }
}
