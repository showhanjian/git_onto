package org.onto.console.query;

import org.eclipse.rdf4j.repository.Repository;
import org.eclipse.rdf4j.repository.sail.SailRepository;
import org.eclipse.rdf4j.sail.memory.MemoryStore;
import org.junit.jupiter.api.Test;
import org.onto.console.ConsoleProperties;
import org.onto.console.profile.ProfileDefaults;
import org.onto.console.profile.ProfileModel;
import org.onto.console.profile.ProfileRegistry;
import org.onto.console.profile.TtlInspector;
import org.onto.console.web.ApiException;
import org.onto.console.web.ErrorCode;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** T5 超时路径：查询超时返回 504 QUERY_TIMEOUT，且并发许可正确释放。 */
class QueryPlannerTimeoutTest {

    @Test
    void 查询超时返回QUERY_TIMEOUT并释放并发许可() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Repository repo = new SailRepository(new MemoryStore());
        repo.init();

        TtlStore store = mock(TtlStore.class);
        when(store.repository()).thenAnswer(inv -> {
            entered.countDown();
            release.await(5, TimeUnit.SECONDS);
            return repo;
        });
        when(store.fingerprint()).thenReturn("sha256:test");
        when(store.status()).thenReturn(new TtlStore.StatusSnapshot(
                "sha256:test", false, "2027-01-02T00:00:00+08:00", false, null, "timeout-test"));

        ProfileRegistry registry = mock(ProfileRegistry.class);
        ConsoleProperties props = new ConsoleProperties();
        ProfileModel model = new ProfileModel("timeout-test", 1,
                null, null, null, null, null, null, null,
                new ProfileModel.SourceModel(null, "sample.ttl", null, null),
                null, null, java.util.List.of(), "sha256:test");
        when(registry.effective()).thenReturn(ProfileDefaults.compose(
                model, props, TtlInspector.scan(repo)));

        TemplateRegistry templates = mock(TemplateRegistry.class);
        when(templates.resolve(anyString(), any())).thenReturn(null);

        QueryPlanner planner = new QueryPlanner(registry, store, templates, props);
        try {
            QueryRequest req = new QueryRequest("L3", null, "list", null, null, null,
                    null, null, null, null, null, null, null);
            ApiException ex = assertThrows(ApiException.class, () -> planner.execute(req, 80L));
            assertEquals(ErrorCode.QUERY_TIMEOUT, ex.error());
            // 许可已释放：后续请求可正常进入并再次超时，而非 409 BUSY
            ApiException second = assertThrows(ApiException.class, () -> planner.execute(req, 30L));
            assertEquals(ErrorCode.QUERY_TIMEOUT, second.error());
        } finally {
            release.countDown();
            planner.shutdown();
            repo.shutDown();
        }
    }
}
