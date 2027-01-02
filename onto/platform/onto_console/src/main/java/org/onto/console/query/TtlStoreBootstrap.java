package org.onto.console.query;

import org.onto.console.ConsoleProperties;
import org.onto.console.profile.ProfileLoader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * T2/T3 启动引导：从 Profile 的 {@code source.file}（唯一必填项）构造 {@link TtlStore} 并立即加载。
 * Profile 加载与静态校验统一由 {@link ProfileLoader} 承担；生效配置与对账由 {@code ProfileRegistry} 负责。
 *
 * <p>不引入任何 SPARQL 端点或数据库客户端配置。</p>
 */
@Configuration
public class TtlStoreBootstrap {

    @Bean(destroyMethod = "close")
    public TtlStore ttlStore(ConsoleProperties properties) {
        TtlStore.TtlSourceSpec spec = ProfileLoader.loadSpec(properties);
        TtlStore store = new TtlStore(spec, properties);
        store.load();
        if (properties.isReloadOnChange()) {
            store.startWatching();
        }
        return store;
    }
}
