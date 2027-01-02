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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** T5 统一查询协议：describe / list / get、五条响应不变式、校验与 404/400。 */
@SpringBootTest
@AutoConfigureMockMvc
class QueryControllerTest {

    private static final String TTL = """
            @prefix ex: <http://example.org/onto#> .
            @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
            @prefix xsd: <http://www.w3.org/2001/XMLSchema#> .
            ex:Fact-01 a ex:FactType ; rdfs:label "事实一" ; ex:code "F001" ;
              ex:relatesTo ex:Fact-02 , ex:Fact-03 ;
              ex:count "3"^^xsd:integer ; ex:amount "12.5"^^xsd:decimal ; ex:status "active" .
            ex:Fact-02 a ex:FactType ; rdfs:label "事实二" ; ex:code "F002" ; ex:status "closed" .
            ex:Fact-03 a ex:FactType ; rdfs:label "事实三" ; ex:code "F003" .
            ex:Rule-01 a ex:RuleType ; rdfs:label "判据一" ; ex:criterion "amount > 0" .
            """;

    private static final String PROFILE = """
            profile: query-test
            version: 1
            read: { source: ttl, format: turtle, strict: true }
            targets:
              - key: fact
                layer: L3
                type: "ex:FactType"
                labelProperty: rdfs:label
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: label, path: rdfs:label, datatype: string }
                  - { key: code, path: ex:code, datatype: string }
                  - { key: relations, path: ex:relatesTo, datatype: ref, ref: fact, cardinality: many }
                  - { key: score, path: ex:count, datatype: integer }
                  - { key: amount, path: ex:amount, datatype: decimal }
                  - { key: status, path: ex:status, datatype: enum, facet: enum }
                  - { key: criterionText, path: ex:criterion, datatype: text }
                relations: [ex:relatesTo]
              - key: rule
                layer: L4
                type: "ex:RuleType"
                labelProperty: rdfs:label
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: label, path: rdfs:label, datatype: string }
                  - { key: criterion, path: ex:criterion, datatype: text }
            edit: { targets: [], commit: false }
            source: { file: sample.ttl }
            """;

    private static final Path TEMP;

    static {
        try {
            TEMP = Files.createTempDirectory("onto-console-query-test");
            Files.writeString(TEMP.resolve("sample.ttl"), TTL, StandardCharsets.UTF_8);
            Files.writeString(TEMP.resolve("test.profile.yaml"), PROFILE, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("console.profile", () -> TEMP.resolve("test.profile.yaml").toString());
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

    private JsonNode error(String body, int expectedStatus, String expectedCode) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        JsonNode err = mapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .path("error");
        assertEquals(expectedCode, err.path("code").asText());
        return err;
    }

    private static void assertInvariants(JsonNode response) {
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
                "truncated", "elapsedMs", "profile", "generatedAt")) {
            assertTrue(meta.has(k), "meta 缺少字段: " + k);
        }
        assertEquals("ttl", meta.path("source").asText());
        assertTrue(meta.path("fingerprint").asText().startsWith("sha256:"));
        assertEquals("query-test", meta.path("profile").asText());
    }

    @Test
    void describe返回层目录计数与可编辑标记() throws Exception {
        JsonNode res = query("{\"layer\":\"L3\",\"verb\":\"describe\"}");
        assertInvariants(res);
        assertEquals("事实层", res.path("schema").path("layerName").asText());
        assertEquals(1, res.path("catalog").path("targets").size());
        JsonNode fact = res.path("catalog").path("targets").get(0);
        assertEquals("fact", fact.path("key").asText());
        assertEquals(3, fact.path("count").asInt());
        assertEquals("false", fact.path("editable").asText());
        assertTrue(fact.path("relations").toString().contains("ex:relatesTo"));
        assertEquals(8, fact.path("fields").size());
    }

    @Test
    void describe未绑定层返回空集与未启用标记而非错误() throws Exception {
        for (String layer : List.of("L1", "L2", "L5", "L6")) {
            JsonNode res = query("{\"layer\":\"" + layer + "\",\"verb\":\"describe\"}");
            assertInvariants(res);
            assertFalse(res.path("catalog").path("enabled").asBoolean());
            assertEquals(0, res.path("rows").size());
            assertEquals(0, res.path("total").asInt());
        }
    }

    @Test
    void list满足五条不变式与meta与引用标签批量补齐() throws Exception {
        JsonNode res = query("{\"layer\":\"L3\",\"target\":\"fact\",\"verb\":\"list\"}");
        assertInvariants(res);
        assertEquals(3, res.path("total").asInt());
        assertEquals(3, res.path("rows").size());
        JsonNode first = res.path("rows").get(0);
        assertEquals("ex:Fact-01", first.path("id").asText());
        assertEquals("事实一", first.path("label").asText());
        assertEquals(3, first.path("score").asInt());
        assertEquals(12.5, first.path("amount").asDouble(), 0.0001);
        assertTrue(first.path("relations").isArray());
        assertEquals(2, first.path("relations").size());
        Set<String> labels = new LinkedHashSet<>();
        for (JsonNode ref : first.path("relations")) {
            labels.add(ref.path("label").asText());
        }
        assertTrue(labels.contains("事实二") && labels.contains("事实三"), "引用标签须批量补齐");
        assertTrue(res.path("rows").get(1).path("relations").isArray());
        assertTrue(res.path("rows").get(1).path("relations").isEmpty(), "多值缺失须为 []");

        JsonNode status = mapper.readTree(mvc.perform(get("/api/v1/status"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertEquals(status.path("fingerprint").asText(), res.path("meta").path("fingerprint").asText());
    }

    @Test
    void listselect子集与schema对齐() throws Exception {
        JsonNode res = query("{\"layer\":\"L3\",\"verb\":\"list\",\"select\":[\"id\",\"label\"]}");
        assertInvariants(res);
        assertEquals(2, res.path("schema").path("fields").size());
        assertEquals("id", res.path("schema").path("fields").get(0).path("key").asText());
        assertEquals("label", res.path("schema").path("fields").get(1).path("key").asText());
    }

    @Test
    void listwhere结构化过滤与文本检索与filter对象() throws Exception {
        JsonNode byField = query("{\"layer\":\"L3\",\"verb\":\"list\",\"where\":{\"status\":\"active\"}}");
        assertInvariants(byField);
        assertEquals(1, byField.path("total").asInt());
        assertEquals("ex:Fact-01", byField.path("rows").get(0).path("id").asText());

        JsonNode byFilter = query("{\"layer\":\"L3\",\"verb\":\"list\",\"where\":{\"filter\":{\"code\":\"F002\"}}}");
        assertEquals(1, byFilter.path("total").asInt());
        assertEquals("ex:Fact-02", byFilter.path("rows").get(0).path("id").asText());

        JsonNode byText = query("{\"layer\":\"L3\",\"verb\":\"list\",\"where\":{\"text\":\"事实三\"}}");
        assertEquals(1, byText.path("total").asInt());
        assertEquals("ex:Fact-03", byText.path("rows").get(0).path("id").asText());

        JsonNode byRef = query("{\"layer\":\"L3\",\"verb\":\"list\",\"where\":{\"relations\":\"ex:Fact-03\"}}");
        assertEquals(1, byRef.path("total").asInt());
        assertEquals("ex:Fact-01", byRef.path("rows").get(0).path("id").asText());

        JsonNode empty = query("{\"layer\":\"L3\",\"verb\":\"list\",\"where\":{\"text\":\"不存在的关键词\"}}");
        assertInvariants(empty);
        assertEquals(0, empty.path("total").asInt());
        assertEquals(0, empty.path("rows").size());
    }

    @Test
    void listorderBy三态与后端分页() throws Exception {
        JsonNode asc = query("{\"layer\":\"L3\",\"verb\":\"list\",\"orderBy\":[{\"field\":\"code\",\"dir\":\"asc\"}]}");
        assertEquals(List.of("ex:Fact-01", "ex:Fact-02", "ex:Fact-03"), codes(asc));

        JsonNode desc = query("{\"layer\":\"L3\",\"verb\":\"list\",\"orderBy\":[{\"field\":\"code\",\"dir\":\"desc\"}]}");
        assertEquals(List.of("ex:Fact-03", "ex:Fact-02", "ex:Fact-01"), codes(desc));

        JsonNode none = query("{\"layer\":\"L3\",\"verb\":\"list\",\"orderBy\":[{\"field\":\"code\",\"dir\":\"none\"}]}");
        assertEquals(3, none.path("rows").size());
        assertEquals(3, none.path("total").asInt());

        JsonNode paged = query("{\"layer\":\"L3\",\"verb\":\"list\",\"orderBy\":[{\"field\":\"code\",\"dir\":\"asc\"}],\"page\":{\"from\":1,\"size\":1}}");
        assertEquals(3, paged.path("total").asInt());
        assertEquals(1, paged.path("rows").size());
        assertEquals("ex:Fact-02", paged.path("rows").get(0).path("id").asText());

        JsonNode beyond = query("{\"layer\":\"L3\",\"verb\":\"list\",\"page\":{\"from\":99,\"size\":10}}");
        assertEquals(3, beyond.path("total").asInt());
        assertEquals(0, beyond.path("rows").size());
    }

    @Test
    void get单资源全部字段与引用标签() throws Exception {
        JsonNode res = query("{\"layer\":\"L3\",\"target\":\"fact\",\"verb\":\"get\",\"id\":\"ex:Fact-01\"}");
        assertInvariants(res);
        assertEquals(1, res.path("total").asInt());
        assertEquals(1, res.path("rows").size());
        assertEquals("事实一", res.path("rows").get(0).path("label").asText());
        assertEquals(2, res.path("rows").get(0).path("relations").size());
    }

    @Test
    void get不存在资源与越界IRI分别返回404与400() throws Exception {
        JsonNode notFound = error("{\"layer\":\"L3\",\"verb\":\"get\",\"id\":\"ex:Missing\"}",
                404, "RESOURCE_NOT_FOUND");
        assertEquals("id", notFound.path("details").path("field").asText());

        JsonNode wrongType = error("{\"layer\":\"L4\",\"verb\":\"get\",\"id\":\"ex:Fact-01\"}",
                404, "RESOURCE_NOT_FOUND");
        assertTrue(wrongType.has("details"));

        JsonNode outside = error("{\"layer\":\"L3\",\"verb\":\"get\",\"id\":\"http://evil.example.org/x\"}",
                400, "BAD_REQUEST");
        assertEquals("id", outside.path("details").path("field").asText());
    }

    @Test
    void 非法请求400与未知target404() throws Exception {
        error("{\"layer\":\"L9\",\"verb\":\"list\"}", 400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"verb\":\"bogus\"}", 400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"target\":\"ghost\",\"verb\":\"list\"}", 404, "TARGET_NOT_FOUND");
        error("{\"layer\":\"L4\",\"target\":\"fact\",\"verb\":\"list\"}", 404, "TARGET_NOT_FOUND");
        error("{\"layer\":\"L3\",\"verb\":\"list\",\"select\":[\"nope\"]}", 400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"verb\":\"list\",\"where\":{\"id\":\"ex:Fact-01\"}}", 400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"verb\":\"list\",\"where\":{\"relations\":\"http://evil.example.org/x\"}}",
                400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"verb\":\"list\",\"orderBy\":[{\"field\":\"criterionText\",\"dir\":\"asc\"}]}",
                400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"verb\":\"list\",\"orderBy\":[{\"field\":\"code\",\"dir\":\"sideways\"}]}",
                400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"verb\":\"list\",\"page\":{\"from\":-1}}", 400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"verb\":\"list\",\"page\":{\"size\":9999}}", 400, "BAD_REQUEST");
        error("{\"layer\":\"L3\",\"verb\":\"list\",\"freeSparql\":\"SELECT * WHERE {?s ?p ?o}\"}",
                400, "BAD_REQUEST");
    }

    @Test
    void 六层乘三能力契约结构一致() throws Exception {
        for (String layer : List.of("L1", "L2", "L3", "L4", "L5", "L6")) {
            for (String verb : List.of("describe", "list", "get")) {
                String id = "L4".equals(layer) ? "ex:Rule-01" : "ex:Fact-01";
                String body = "{\"layer\":\"" + layer + "\",\"verb\":\"" + verb + "\""
                        + ("get".equals(verb) ? ",\"id\":\"" + id + "\"" : "") + "}";
                if ("get".equals(verb) && !"L3".equals(layer) && !"L4".equals(layer)) {
                    continue; // 未绑定层的 get 无合法目标，已由 TARGET_NOT_FOUND 覆盖
                }
                MvcResult result = mvc.perform(post("/api/v1/query")
                                .contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isOk())
                        .andReturn();
                JsonNode res = mapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
                assertInvariants(res);
                assertNotNull(res.path("schema").path("fields"));
            }
        }
    }

    @Test
    void 未绑定层search与validate与neighbors返回空集而非500() throws Exception {
        for (String layer : List.of("L1", "L2", "L5", "L6")) {
            for (String verb : List.of("search", "validate", "neighbors")) {
                JsonNode res = query("{\"layer\":\"" + layer + "\",\"verb\":\"" + verb + "\"}");
                assertInvariants(res);
                assertEquals(0, res.path("total").asInt());
                assertTrue(res.path("rows").isEmpty());
                assertFalse(res.path("catalog").path("enabled").asBoolean());
            }
        }
    }

    private static List<String> codes(JsonNode res) {
        List<String> out = new ArrayList<>();
        for (JsonNode row : res.path("rows")) {
            out.add(row.path("id").asText());
        }
        return out;
    }
}
