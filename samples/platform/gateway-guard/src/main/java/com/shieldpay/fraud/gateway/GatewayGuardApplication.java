package com.shieldpay.fraud.gateway;

import com.shieldpay.fraud.gateway.adapter.in.grpc.AnswerCacheGrpcService;
import com.shieldpay.fraud.gateway.adapter.in.grpc.AuthorizationGrpcService;
import com.shieldpay.fraud.gateway.adapter.out.identity.IdentityProviderTokens;
import com.shieldpay.fraud.gateway.adapter.out.observe.MetricsAndSecurityLog;
import com.shieldpay.fraud.gateway.adapter.out.redis.RedisAnswerCache;
import com.shieldpay.fraud.gateway.adapter.out.redis.RedisCounters;
import com.shieldpay.fraud.gateway.adapter.out.schema.OpenApiSchemas;
import com.shieldpay.fraud.gateway.application.AdmitRequest;
import com.shieldpay.fraud.gateway.application.Authenticator;
import com.shieldpay.fraud.gateway.application.Clients;
import com.shieldpay.fraud.gateway.application.LegacyTokens;
import com.shieldpay.fraud.gateway.application.LocalLimiter;
import com.shieldpay.fraud.gateway.application.Observer;
import com.shieldpay.fraud.gateway.application.ResilientLimiter;
import com.shieldpay.fraud.gateway.application.SharedCounters;
import com.shieldpay.fraud.gateway.application.TightenLimits;
import com.shieldpay.fraud.grpc.GrpcServerLifecycle;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.codec.RedisCodec;
import io.lettuce.core.codec.StringCodec;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class GatewayGuardApplication {

    private static final int REFRESH_SECONDS = 5; // looks whether a token is due; asks the identity provider only then

    public static void main(String[] args) {
        SpringApplication.run(GatewayGuardApplication.class, args);
    }

    @Bean
    GatewayConfig gatewayConfig(@Value("${platform.config-dir}") Path configs) {
        return GatewayConfig.load(configs);
    }

    @Bean
    Clients clients(@Value("${gateway-guard.clients}") Path file, GatewayConfig config) {
        return GatewayConfig.clients(file, config.contracts());
    }

    @Bean
    Observer observer(MeterRegistry metrics) {
        return new MetricsAndSecurityLog(metrics);
    }

    /** The password is a setting of its own (REDIS_PASSWORD from Vault), so the address can be logged. Empty: no AUTH, as on a laptop. */
    static RedisURI redisUri(String uri, String password) {
        RedisURI address = RedisURI.create(uri);
        if (!password.isEmpty()) {
            address.setAuthentication(password.toCharArray());
        }
        return address;
    }

    @Bean(destroyMethod = "shutdown")
    RedisClient redisClient(@Value("${gateway-guard.redis-uri}") String uri, @Value("${gateway-guard.redis-password}") String password) {
        RedisClient client = RedisClient.create(redisUri(uri, password));
        // Without a connection a command must fail at once, so that the local counters take over.
        client.setOptions(ClientOptions.builder().disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS).build());
        return client;
    }

    @Bean
    RedisAsyncCommands<String, byte[]> redis(RedisClient client) {
        return client.connect(RedisCodec.of(StringCodec.UTF8, ByteArrayCodec.INSTANCE)).async();
    }

    @Bean
    SharedCounters counters(RedisAsyncCommands<String, byte[]> redis, GatewayConfig config) {
        return new RedisCounters(redis, config.storeTimeout());
    }

    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService scheduler() {
        return Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("tokens").factory());
    }

    @Bean
    LegacyTokens legacyTokens(@Value("${gateway-guard.token-endpoint}") URI endpoint, @Value("${gateway-guard.signing-key}") String keyFile, Clients clients, ScheduledExecutorService scheduler) throws Exception {
        if (keyFile.isBlank()) {
            return client -> Optional.empty();
        }
        String pem = Files.readString(Path.of(keyFile)).replaceAll("-----[A-Z ]+-----|\\s", "");
        var key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)));
        var tokens = new IdentityProviderTokens(endpoint, key, clients.legacy(), Clock.systemUTC());
        scheduler.scheduleWithFixedDelay(tokens::refresh, 0, REFRESH_SECONDS, TimeUnit.SECONDS);
        return tokens;
    }

    @Bean
    TightenLimits tightenLimits(GatewayConfig config, Clients clients, SharedCounters counters, Observer observer) {
        return new TightenLimits(config.contracts(), clients, counters, observer);
    }

    @Bean
    GrpcServerLifecycle grpcServer(@Value("${grpc.port}") int port, @Value("${gateway-guard.openapi}") Path openApi, GatewayConfig config, Clients clients, SharedCounters counters, LegacyTokens tokens,
                                   RedisAsyncCommands<String, byte[]> redis, Observer observer, MeterRegistry metrics) {
        Clock clock = Clock.systemUTC();
        var limiter = new ResilientLimiter(counters, new LocalLimiter(config.pods(), clock), observer);
        var admit = new AdmitRequest(config.routes(), new Authenticator(clients, clock), clients, config.contracts(), limiter, new OpenApiSchemas(openApi, config.operations()), tokens, observer);
        var cache = new RedisAnswerCache(redis, config.storeTimeout(), config.answerAge());
        return new GrpcServerLifecycle(port, metrics, List.of(new AuthorizationGrpcService(admit), new AnswerCacheGrpcService(cache, observer)));
    }
}
