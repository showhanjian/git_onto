package org.onto.console.query;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.onto.console.ConsoleProperties;
import org.onto.console.profile.ProfileDefaults;
import org.onto.console.profile.ProfileModel;
import org.onto.console.profile.ProfileRegistry;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T4：只读 SPARQL 模板白名单、语法树校验、缓存与目录缺失降级。 */
class TemplateRegistryTest {

    @TempDir
    Path temp;

    private static final String SELECT_TPL = """
            # 列表模板
            PREFIX ex: <http://example.org/onto#>
            SELECT ?s ?label WHERE {
              ?s a {target} ;
                 ex:label ?label .
            }
            """;
    private static final String DESCRIBE_TPL = """
            PREFIX ex: <http://example.org/onto#>
            DESCRIBE ?s WHERE { ?s a ex:Fact . }
            """;
    private static final String CONSTRUCT_TPL = """
            PREFIX ex: <http://example.org/onto#>
            CONSTRUCT { ?s ex:mirror ?o } WHERE { ?s ex:source ?o }
            """;

    private Path std(String name, String text) throws IOException {
        Path dir = temp.resolve("std");
        Files.createDirectories(dir);
        Path file = dir.resolve(name);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void 合法模板可加载缓存且具备指纹() throws IOException {
        std("list-fact.rq", SELECT_TPL);
        std("get.rq", DESCRIBE_TPL);
        std("validate.rq", CONSTRUCT_TPL);

        TemplateRegistry.Registry first = TemplateRegistry.scan(temp, Map.of(), "queries.templatesDir");
        TemplateRegistry.Registry second = TemplateRegistry.scan(temp, Map.of(), "queries.templatesDir");
        assertEquals(3, first.templates().size());
        assertEquals(first.fingerprint(), second.fingerprint(), "指纹稳定可缓存");
        assertTrue(first.fingerprint().startsWith("sha256:"));
        assertEquals("SELECT", first.templates().get("list-fact.rq").queryType());
        assertEquals("DESCRIBE", first.templates().get("get.rq").queryType());
        assertEquals("CONSTRUCT", first.templates().get("validate.rq").queryType());
        assertEquals("fact", first.templates().get("list-fact.rq").target());
        assertNull(first.templates().get("get.rq").target());
        assertTrue(first.templates().get("list-fact.rq").text().contains("{target}"),
                "缓存原始文本，占位符不提前展开");

        String before = first.fingerprint();
        std("list-fact.rq", SELECT_TPL + "\n# 变更\n");
        assertFalse(before.equals(TemplateRegistry.scan(temp, Map.of(), "queries.templatesDir").fingerprint()),
                "模板内容变化须改变指纹");
    }

    @Test
    void 非查询模板被拒绝并定位文件() throws IOException {
        Map<String, String> illegal = new LinkedHashMap<>();
        illegal.put("insert.rq", "PREFIX ex: <http://example.org/onto#>\nINSERT DATA { ex:A ex:p ex:B }");
        illegal.put("delete.rq", "PREFIX ex: <http://example.org/onto#>\nDELETE WHERE { ?s ?p ?o }");
        illegal.put("load.rq", "LOAD <http://example.org/data.ttl>");
        illegal.put("ask.rq", "ASK { ?s ?p ?o }");
        illegal.put("clear.rq", "CLEAR ALL");

        for (Map.Entry<String, String> e : illegal.entrySet()) {
            Path f = std("list-" + e.getKey(), e.getValue());
            ApiException ex = assertThrows(ApiException.class,
                    () -> TemplateRegistry.scan(temp, Map.of(), "queries.templatesDir"), e.getKey());
            assertEquals(ErrorCode.PROFILE_INVALID, ex.error());
            assertEquals("queries.templatesDir", ex.details().get("key"));
            assertEquals(f.getFileName().toString(), ex.details().get("file"));
            Files.delete(f);
        }
    }

    @Test
    void 禁止SERVICE外连与非法文件名() throws IOException {
        std("list-fact.rq", """
                SELECT ?s WHERE {
                  SERVICE <http://remote.example.org/sparql> { ?s ?p ?o }
                }
                """);
        ApiException ex = assertThrows(ApiException.class,
                () -> TemplateRegistry.scan(temp, Map.of(), "queries.templatesDir"));
        assertEquals(ErrorCode.PROFILE_INVALID, ex.error());
        assertTrue(String.valueOf(ex.details().get("reason")).contains("SERVICE"));
        Files.delete(temp.resolve("std/list-fact.rq"));

        std("drop-table.rq", SELECT_TPL);
        ApiException nameEx = assertThrows(ApiException.class,
                () -> TemplateRegistry.scan(temp, Map.of(), "queries.templatesDir"));
        assertEquals(ErrorCode.PROFILE_INVALID, nameEx.error());
        assertTrue(String.valueOf(nameEx.details().get("reason")).contains("std/<verb>"));
    }

    @Test
    void 目录缺失仅用内置模板不报错() {
        TemplateRegistry.Registry missing = TemplateRegistry.scan(temp.resolve("none"), Map.of(), "queries.templatesDir");
        assertTrue(missing.templates().isEmpty());
        assertTrue(missing.bindings().isEmpty());
        assertTrue(missing.fingerprint().startsWith("sha256:"));
    }

    @Test
    void 绑定解析与占位符展开() throws IOException {
        std("list-fact.rq", SELECT_TPL);
        std("list.rq", DESCRIBE_TPL);
        TemplateRegistry.Registry reg = TemplateRegistry.scan(temp, Map.of("get", "list-fact.rq"), "queries");
        assertEquals("list-fact.rq", reg.bindings().get("get"));

        Path std2 = temp.resolve("std2");
        Files.createDirectories(std2.resolve("std"));
        Files.writeString(std2.resolve("std/list.rq"), SELECT_TPL, StandardCharsets.UTF_8);
        TemplateRegistry.Registry bound = TemplateRegistry.scan(std2, Map.of("list", "list.rq"), "queries");
        assertEquals("list.rq", bound.bindings().get("list"));

        ApiException badBind = assertThrows(ApiException.class,
                () -> TemplateRegistry.scan(std2, Map.of("list", "missing.rq"), "queries"));
        assertEquals(ErrorCode.PROFILE_INVALID, badBind.error());
        assertEquals("queries.standard.list", badBind.details().get("key"));
    }

    @Test
    void 注册表按verb与target解析模板(@TempDir Path dir) throws IOException {
        Path std = dir.resolve("std");
        Files.createDirectories(std);
        Files.writeString(std.resolve("list-fact.rq"), SELECT_TPL, StandardCharsets.UTF_8);
        Files.writeString(std.resolve("list.rq"), DESCRIBE_TPL, StandardCharsets.UTF_8);

        ConsoleProperties props = new ConsoleProperties();
        props.setSourceRoot(dir.toString());
        ProfileRegistry profileRegistry = org.mockito.Mockito.mock(ProfileRegistry.class);
        ProfileDefaults.EffectiveProfile eff = org.mockito.Mockito.mock(ProfileDefaults.EffectiveProfile.class);
        org.mockito.Mockito.when(profileRegistry.effective()).thenReturn(eff);
        org.mockito.Mockito.when(eff.templatesDir()).thenReturn(".");
        org.mockito.Mockito.when(eff.explicit()).thenReturn(
                new ProfileModel("t", 1, null, null, null, null, null, null, null, null, null, null,
                        java.util.List.of(), "hash-1"));

        TemplateRegistry registry = new TemplateRegistry(props, profileRegistry);
        assertNotNull(registry.resolve("list", "fact"));
        assertEquals("list-fact.rq", registry.resolve("list", "fact").name());
        assertEquals("list.rq", registry.resolve("list", "other").name());
        assertEquals("SELECT", registry.resolve("list", "fact").queryType());
        assertEquals(2, registry.describe().size());
        assertFalse(registry.isEmpty());
    }
}
