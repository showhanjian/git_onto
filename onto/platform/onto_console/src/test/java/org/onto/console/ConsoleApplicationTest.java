package org.onto.console;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动基线验证：Spring 上下文可加载、默认端口从配置读取、统一错误包对未知路径返回 404 错误体，
 * 且 console 配置项完成绑定。测试使用隔离的最小 Profile + TTL，不依赖仓库具体领域文件。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConsoleApplicationTest {

    @DynamicPropertySource
    static void testSource(DynamicPropertyRegistry registry) {
        Path base = Paths.get("src/test/resources/t2").toAbsolutePath().normalize();
        registry.add("console.profile", () -> base.resolve("profile.yaml").toString());
        registry.add("console.source-root", () -> base.toString());
        registry.add("console.repo-root", () -> base.toString());
    }

    @Autowired
    private ConsoleProperties properties;

    @Autowired
    private org.onto.console.query.TtlStore store;

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    @Test
    void 上下文可启动且配置项生效() {
        assertNotNull(properties);
        assertEquals(10_000L, properties.getTimeoutMs());
        assertEquals(80, properties.getGraphLimit());
        assertTrue(properties.getProfile().endsWith("profile.yaml"));
        assertEquals("console-test", store.status().profile());
        assertNotNull(store.fingerprint());
    }

    @Test
    void 未映射路径返回统一错误包而非白页() {
        ResponseEntity<String> resp = rest.getForEntity("/api/v1/not-exists", String.class);
        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode());
        assertNotNull(resp.getBody());
        org.junit.jupiter.api.Assertions.assertTrue(resp.getBody().contains("\"error\""));
        org.junit.jupiter.api.Assertions.assertTrue(resp.getBody().contains("\"code\""));
    }
}
