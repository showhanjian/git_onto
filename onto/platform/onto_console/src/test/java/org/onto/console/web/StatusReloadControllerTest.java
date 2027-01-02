package org.onto.console.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.onto.console.query.TtlStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class StatusReloadControllerTest {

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

    private static final Path TEMP;

    static {
        try {
            TEMP = Files.createTempDirectory("onto-console-status-test");
            Files.writeString(TEMP.resolve("sample.ttl"), TTL_A, StandardCharsets.UTF_8);
            Files.writeString(TEMP.resolve("test.profile.yaml"),
                    "profile: status-test\nread: { source: ttl, strict: true }\nsource: { file: sample.ttl }\n",
                    StandardCharsets.UTF_8);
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
    private TtlStore store;

    @BeforeEach
    void reset() throws Exception {
        Files.writeString(TEMP.resolve("sample.ttl"), TTL_A, StandardCharsets.UTF_8);
        store.reload();
    }

    @Test
    void 状态接口返回完整字段() throws Exception {
        mvc.perform(get("/api/v1/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fingerprint").isString())
                .andExpect(jsonPath("$.worktreeDirty").isBoolean())
                .andExpect(jsonPath("$.loadedAt").isString())
                .andExpect(jsonPath("$.stale").value(false))
                .andExpect(jsonPath("$.parseError").doesNotExist())
                .andExpect(jsonPath("$.profile").value("status-test"));
    }

    @Test
    void 重载缺少意图头或跨源被拒() throws Exception {
        mvc.perform(post("/api/v1/reload"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));

        mvc.perform(post("/api/v1/reload")
                        .header("X-Console-Intent", "apply")
                        .header("Origin", "http://evil.example"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));

        mvc.perform(post("/api/v1/reload")
                        .header("X-Console-Intent", "apply")
                        .header("Sec-Fetch-Site", "cross-site"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"));
    }

    @Test
    void 重载成功更新指纹失败保留旧指纹并带行列() throws Exception {
        String oldFingerprint = store.fingerprint();
        Files.writeString(TEMP.resolve("sample.ttl"), TTL_B, StandardCharsets.UTF_8);

        String ok = mvc.perform(post("/api/v1/reload").header("X-Console-Intent", "apply"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fingerprint").isString())
                .andExpect(jsonPath("$.elapsedMs").isNumber())
                .andReturn().getResponse().getContentAsString();
        assertTrue(ok.contains("\"fingerprint\""));
        String newFingerprint = store.fingerprint();
        assertTrue(!oldFingerprint.equals(newFingerprint));

        Files.writeString(TEMP.resolve("sample.ttl"), TTL_BAD, StandardCharsets.UTF_8);
        mvc.perform(post("/api/v1/reload").header("X-Console-Intent", "apply"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("TTL_PARSE_FAILED"))
                .andExpect(jsonPath("$.error.details.line").isNumber())
                .andExpect(jsonPath("$.error.details.column").isNumber());

        assertEquals(newFingerprint, store.fingerprint());
        mvc.perform(get("/api/v1/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fingerprint").value(newFingerprint))
                .andExpect(jsonPath("$.stale").value(true))
                .andExpect(jsonPath("$.parseError.line").isNumber())
                .andExpect(jsonPath("$.parseError.message").isString());
        assertNotNull(store.status().parseError());
    }
}
