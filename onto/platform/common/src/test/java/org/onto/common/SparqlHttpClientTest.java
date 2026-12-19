package org.onto.common;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/** T3-1a：SparqlHttpClient 三类上游异常映射 + 守卫。 */
class SparqlHttpClientTest {
    private HttpServer server;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + port + "/sparql";
    }

    @Test
    void fuseki400MapsToQueryInvalid() {
        server.createContext("/sparql", ex -> {
            byte[] b = "bad query".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(400, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        SparqlHttpClient c = new SparqlHttpClient(url(), SparqlHttpClient.EndpointKind.FUSEKI, 3000);
        ApiException e = assertThrows(ApiException.class, () -> c.query("SELECT ?s WHERE {"));
        assertEquals(ErrorCode.QUERY_INVALID, e.error());
        assertEquals(400, e.httpStatus());
    }

    @Test
    void ontop400MapsToRewriteUnavailable() {
        server.createContext("/sparql", ex -> {
            byte[] b = "unsupported construct".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(400, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        SparqlHttpClient c = new SparqlHttpClient(url(), SparqlHttpClient.EndpointKind.ONTOP, 3000);
        ApiException e = assertThrows(ApiException.class, () -> c.query("SELECT ?s WHERE {?s ?p ?o}"));
        assertEquals(ErrorCode.REWRITE_UNAVAILABLE, e.error());
        assertEquals(502, e.httpStatus());
    }

    @Test
    void upstreamTimeoutMapsToTimeout() {
        // server 接受连接但不响应，读超时 → 504 timeout（design §6.3）
        server.createContext("/sparql", ex -> {
            try {
                Thread.sleep(3000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            ex.close();
        });
        server.start();
        SparqlHttpClient c = new SparqlHttpClient(url(), SparqlHttpClient.EndpointKind.FUSEKI, 500);
        ApiException e = assertThrows(ApiException.class, () -> c.query("SELECT * WHERE {?s ?p ?o}"));
        assertEquals(ErrorCode.TIMEOUT, e.error());
        assertEquals(504, e.httpStatus());
    }

    @Test
    void connectionRefusedMapsToDependencyUnavailable() {
        // 端口 1 为特权端口，测试环境无服务监听 → ConnectException → 503
        SparqlHttpClient c = new SparqlHttpClient(
                "http://127.0.0.1:1/sparql", SparqlHttpClient.EndpointKind.FUSEKI, 1000);
        ApiException e = assertThrows(ApiException.class, () -> c.query("SELECT * WHERE {?s ?p ?o}"));
        assertEquals(ErrorCode.DEPENDENCY_UNAVAILABLE, e.error());
        assertEquals(503, e.httpStatus());
    }

    @Test
    void guardRejectsUpdateAndMulti() {
        assertThrows(ApiException.class, () -> SparqlGuard.guard("INSERT DATA { <a> <b> <c> }"));
        assertThrows(ApiException.class, () -> SparqlGuard.guard("SELECT * WHERE {?s ?p ?o}; SELECT * WHERE {?a ?b ?c}"));
        assertThrows(ApiException.class, () -> SparqlGuard.guard(""));
        assertDoesNotThrow(() -> SparqlGuard.guard("PREFIX pm: <http://example.org/pmg#> SELECT * WHERE {?s a pm:Project}"));
    }

    @Test
    void sqlErrorMapping() {
        assertEquals(ErrorCode.IDEMPOTENT_CONFLICT, ErrorCode.fromSqlError(1062));
        assertEquals(ErrorCode.DEPENDENCY_UNAVAILABLE, ErrorCode.fromSqlError(1142));
        assertEquals(ErrorCode.AUDIT_REJECTED, ErrorCode.fromSqlError(1644));
        assertEquals(ErrorCode.INTERNAL, ErrorCode.fromSqlError(9999));
    }
}
