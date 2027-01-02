package org.onto.console.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.onto.console.profile.ProfileRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ProfileControllerTest {

    private static final String TTL = """
            @prefix ex: <http://example.org/onto#> .
            @prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .
            ex:Fact1 a ex:FactType ; rdfs:label "事实1" ; ex:relatesTo ex:Fact2 .
            ex:Fact2 a ex:FactType ; rdfs:label "事实2" .
            """;

    private static final String PROFILE = """
            profile: controller-test
            version: 1
            # 保留的注释
            targets:
              - key: fact
                layer: L3
                type: "ex:FactType"
                fields:
                  - { key: id, path: "@id", datatype: iri }
                  - { key: relation, path: ex:relatesTo, datatype: ref, ref: fact }
            graph: { budget: { factHops: 1, fanout: 24, nodes: 80 } }
            edit: { targets: [], commit: false }
            source: { file: sample.ttl }
            """;

    private static final Path TEMP;

    static {
        try {
            TEMP = Files.createTempDirectory("onto-console-profile-test");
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
    private ProfileRegistry registry;

    @BeforeEach
    void reset() throws Exception {
        Files.writeString(TEMP.resolve("test.profile.yaml"), PROFILE, StandardCharsets.UTF_8);
        registry.reload();
    }

    @Test
    void config接口返回来源与默认值() throws Exception {
        mvc.perform(get("/api/v1/profile/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.key=='read.source')].source", org.hamcrest.Matchers.contains("default")))
                .andExpect(jsonPath("$[?(@.key=='namespace.prefixes')].source", org.hamcrest.Matchers.contains("derived")))
                .andExpect(jsonPath("$[?(@.key=='edit.targets')].default",
                        org.hamcrest.Matchers.contains(org.hamcrest.Matchers.empty())))
                .andExpect(jsonPath("$[?(@.key=='edit.targets')].editable", org.hamcrest.Matchers.contains(true)));
    }

    @Test
    void discover只读返回候选目标与字段() throws Exception {
        byte[] before = Files.readAllBytes(TEMP.resolve("test.profile.yaml"));
        mvc.perform(post("/api/v1/profile/discover"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primaryPrefix").value("http://example.org/onto#"))
                .andExpect(jsonPath("$.targets").isArray())
                .andExpect(jsonPath("$.factRelations").isArray());
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(TEMP.resolve("test.profile.yaml"))));
    }

    @Test
    void 配置保存校验意图头与对账失败定位键() throws Exception {
        mvc.perform(put("/api/v1/profile/config").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"view.pageSize\":20}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));

        mvc.perform(put("/api/v1/profile/config").header("X-Console-Intent", "apply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"edit.targets\":[\"ghost\"]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("PROFILE_TTL_MISMATCH"))
                .andExpect(jsonPath("$.error.details.key").value("edit.targets[0]"));

        mvc.perform(put("/api/v1/profile/config").header("X-Console-Intent", "apply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targets\":[{\"key\":\"bad\",\"layer\":\"L3\",\"type\":\"ex:NoSuch\",\"fields\":[]}]}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("PROFILE_TTL_MISMATCH"))
                .andExpect(jsonPath("$.error.details.key").value("targets[0].type"));

        assertEquals(PROFILE, Files.readString(TEMP.resolve("test.profile.yaml"), StandardCharsets.UTF_8));
    }

    @Test
    void 配置保存热加载并支持恢复默认() throws Exception {
        mvc.perform(put("/api/v1/profile/config").header("X-Console-Intent", "apply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"edit.targets\":[\"fact\"],\"graph.budget.factHops\":2,\"view.pageSize\":20}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.fingerprint").isString());

        String text = Files.readString(TEMP.resolve("test.profile.yaml"), StandardCharsets.UTF_8);
        assertTrue(text.contains("# 保留的注释"));
        assertTrue(text.contains("targets: [fact]"));
        assertTrue(text.contains("factHops: 2"));
        assertEquals(java.util.List.of("fact"), registry.effective().editTargets());
        assertEquals(2, registry.effective().factHops());
        assertEquals(20, registry.effective().pageSize());

        mvc.perform(put("/api/v1/profile/config").header("X-Console-Intent", "apply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"edit.targets\":null,\"graph.budget.factHops\":null,\"view.pageSize\":null}"))
                .andExpect(status().isOk());
        assertEquals(java.util.List.of(), registry.effective().editTargets());
        assertEquals(1, registry.effective().factHops());
        assertEquals(50, registry.effective().pageSize());
    }
}
