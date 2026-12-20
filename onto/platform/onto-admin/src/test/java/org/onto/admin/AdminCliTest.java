package org.onto.admin;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** T3-7：onto-admin 子命令（help/splitSql/health/load/reload）冒烟。 */
class AdminCliTest {

    private static final Path SEED_FILE = Path.of("..", "..", "db", "seed", "01-business.sql");
    private static final Path ONTOLOGY = Path.of("..", "..", "..", "graphdb", "import", "pmg-ontology-v4.ttl");

    @Test
    void helpAndUnknownCommands() {
        assertEquals(0, AdminCli.run(new String[]{"help"}));
        assertEquals(2, AdminCli.run(new String[]{}) );
        assertEquals(2, AdminCli.run(new String[]{"no-such-cmd"}));
    }

    @Test
    void splitSqlParsesSeedFile() throws Exception {
        assertTrue(Files.isRegularFile(SEED_FILE), "seed file missing: " + SEED_FILE.toAbsolutePath());
        String raw = Files.readString(SEED_FILE, StandardCharsets.UTF_8);
        List<String> stmts = AdminCli.splitSql(raw);
        assertEquals(7, stmts.size(), "1 USE + 6 INSERT");
        assertEquals("USE onto", stmts.get(0));
        assertTrue(stmts.get(1).startsWith("INSERT INTO onto.t_project"));
        assertTrue(stmts.get(6).startsWith("INSERT INTO onto.bkn_project_test"));
        // 注释行不得混入语句
        for (String s : stmts) assertFalse(s.contains("--"), "comment leaked into statement");
    }

    @Test
    void healthCoreOk() {
        // 前置：Fuseki :3030 与 Ontop :8080 在跑（与其它模块测试同前置）
        assertEquals(0, AdminCli.run(new String[]{"health"}));
    }

    @Test
    void loadAndReloadOntology() throws Exception {
        assertTrue(Files.isRegularFile(ONTOLOGY), "ontology missing: " + ONTOLOGY.toAbsolutePath());
        assertEquals(0, AdminCli.run(new String[]{"load", "--file", ONTOLOGY.toString()}));
        assertEquals(0, AdminCli.run(new String[]{"reload", "--file", ONTOLOGY.toString()}));
        // 重载后为旧栈显式三元组基线 1356
        long triples = countOntoDef();
        assertEquals(1356, triples);
    }

    private static long countOntoDef() throws Exception {
        String body = "query=" + java.net.URLEncoder.encode(
                "SELECT (COUNT(*) AS ?c) WHERE {?s ?p ?o}", StandardCharsets.UTF_8);
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                "http://127.0.0.1:3030/onto-def/sparql").openConnection(java.net.Proxy.NO_PROXY);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
        c.setRequestProperty("Accept", "application/sparql-results+json");
        c.setDoOutput(true);
        c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8));
        String resp = new String(c.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        c.disconnect();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"value\"\\s*:\\s*\"([0-9]+)\"").matcher(resp);
        return m.find() ? Long.parseLong(m.group(1)) : -1;
    }
}
