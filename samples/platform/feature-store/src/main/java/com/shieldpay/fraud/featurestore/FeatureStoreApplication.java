package com.shieldpay.fraud.featurestore;

import com.shieldpay.fraud.features.FeatureRegistry;
import com.shieldpay.fraud.featurestore.adapter.in.grpc.FeatureStoreGrpcService;
import com.shieldpay.fraud.featurestore.adapter.out.redis.RedisFeatureRepository;
import com.shieldpay.fraud.featurestore.application.ReadFeatures;
import com.shieldpay.fraud.grpc.GrpcServerLifecycle;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.cluster.ClusterClientOptions;
import io.lettuce.core.cluster.ClusterTopologyRefreshOptions;
import io.lettuce.core.cluster.RedisClusterClient;
import io.lettuce.core.cluster.api.async.RedisClusterAsyncCommands;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class FeatureStoreApplication {

    /** Without a connection a command must fail at once. Queued commands would only answer after the deadline. */
    private static final ClientOptions.DisconnectedBehavior FAIL_FAST = ClientOptions.DisconnectedBehavior.REJECT_COMMANDS;

    public static void main(String[] args) {
        SpringApplication.run(FeatureStoreApplication.class, args);
    }

    /** The password is a setting of its own (REDIS_PASSWORD from Vault), so the address can be logged. Empty: no AUTH, as on a laptop. */
    static RedisURI redisUri(String uri, String password) {
        RedisURI address = RedisURI.create(uri);
        if (!password.isEmpty()) {
            address.setAuthentication(password.toCharArray());
        }
        return address;
    }

    @Bean
    FeatureRegistry featureRegistry(@Value("${platform.config-dir}") Path configDir) {
        return FeatureRegistry.load(configDir.resolve("features/windows.yaml"));
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "feature-store.redis-cluster", havingValue = "false")
    RedisClient redisClient(@Value("${feature-store.redis-uri}") String uri, @Value("${feature-store.redis-password}") String password) {
        RedisClient client = RedisClient.create(redisUri(uri, password));
        client.setOptions(ClientOptions.builder().disconnectedBehavior(FAIL_FAST).build());
        return client;
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "feature-store.redis-cluster", havingValue = "true")
    RedisClusterClient redisClusterClient(@Value("${feature-store.redis-uri}") String uri, @Value("${feature-store.redis-password}") String password) {
        RedisClusterClient client = RedisClusterClient.create(redisUri(uri, password));
        ClusterTopologyRefreshOptions refresh = ClusterTopologyRefreshOptions.builder().enablePeriodicRefresh(Duration.ofSeconds(30)).enableAllAdaptiveRefreshTriggers().build();
        client.setOptions(ClusterClientOptions.builder().disconnectedBehavior(FAIL_FAST).topologyRefreshOptions(refresh).build());
        return client;
    }

    @Bean
    @ConditionalOnProperty(name = "feature-store.redis-cluster", havingValue = "false")
    RedisClusterAsyncCommands<String, String> redis(RedisClient client) {
        return client.connect().async();
    }

    @Bean
    @ConditionalOnProperty(name = "feature-store.redis-cluster", havingValue = "true")
    RedisClusterAsyncCommands<String, String> redisCluster(RedisClusterClient client) {
        return client.connect().async();
    }

    @Bean
    GrpcServerLifecycle grpcServer(@Value("${grpc.port}") int port, @Value("${feature-store.redis-timeout}") Duration timeout, FeatureRegistry registry,
                                   RedisClusterAsyncCommands<String, String> redis, MeterRegistry metrics) {
        ReadFeatures useCase = new ReadFeatures(registry, new RedisFeatureRepository(registry, redis, timeout));
        return new GrpcServerLifecycle(port, metrics, new FeatureStoreGrpcService(useCase, metrics));
    }
}
