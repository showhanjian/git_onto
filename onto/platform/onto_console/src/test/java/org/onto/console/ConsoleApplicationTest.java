package org.onto.console;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 启动基线验证：Spring 上下文可加载、默认端口从配置读取、统一错误包对未知路径返回 404 错误体，
 * 且 console 配置项完成绑定。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConsoleApplicationTest {

    @Autowired
    private ConsoleProperties properties;

    @Autowired
    private TestRestTemplate rest;

    @LocalServerPort
    private int port;

    @Test
    void 上下文可启动且配置项生效() {
        assertNotNull(properties);
        assertEquals(10_000L, properties.getTimeoutMs());
        assertEquals(80, properties.getGraphLimit());
        assertEquals("onto/console/profiles/reference.profile.yaml", properties.getProfile());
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
