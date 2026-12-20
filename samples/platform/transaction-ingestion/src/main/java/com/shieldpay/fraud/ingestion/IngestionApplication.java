package com.shieldpay.fraud.ingestion;

import com.shieldpay.fraud.card.Keyring;
import com.shieldpay.fraud.client.GuardedCall;
import com.shieldpay.fraud.client.ServicePolicies;
import com.shieldpay.fraud.grpc.GrpcServerLifecycle;
import com.shieldpay.fraud.ingestion.adapter.in.grpc.ClientInterceptor;
import com.shieldpay.fraud.ingestion.adapter.in.grpc.IngestionGrpcService;
import com.shieldpay.fraud.ingestion.adapter.out.enrichment.Lookups;
import com.shieldpay.fraud.ingestion.adapter.out.grpc.ScoringClient;
import com.shieldpay.fraud.ingestion.adapter.out.kafka.OutboxRelay;
import com.shieldpay.fraud.ingestion.adapter.out.metrics.MicrometerSubmissionObserver;
import com.shieldpay.fraud.ingestion.adapter.out.postgres.PostgresLedger;
import com.shieldpay.fraud.ingestion.application.Cells;
import com.shieldpay.fraud.ingestion.application.Protection;
import com.shieldpay.fraud.ingestion.application.SubmitTransaction;
import com.shieldpay.fraud.ingestion.application.Validator;
import com.shieldpay.fraud.services.v1.CustomerProfileServiceGrpc;
import com.shieldpay.fraud.services.v1.RiskScoringServiceGrpc;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class IngestionApplication {

    public static void main(String[] args) {
        SpringApplication.run(IngestionApplication.class, args);
    }

    /** Creates or updates the tables before the first connection is used. */
    @Bean(destroyMethod = "close")
    HikariDataSource database(@Value("${ingestion.postgres-uri}") String uri, @Value("${ingestion.postgres-user}") String user, @Value("${ingestion.postgres-password}") String password,
                              @Value("${ingestion.connections}") int connections, @Value("${ingestion.statement-timeout}") Duration timeout, MeterRegistry metrics) {
        Flyway.configure().dataSource(uri, user, password).load().migrate();
        return pool(uri, user, password, connections, timeout, metrics);
    }

    static HikariDataSource pool(String uri, String user, String password, int connections, Duration timeout, MeterRegistry metrics) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(uri);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(connections);
        config.setAutoCommit(false);
        config.setConnectionTimeout(250); // the smallest value that the pool accepts
        config.addDataSourceProperty("options", "-c statement_timeout=" + timeout.toMillis());
        config.addDataSourceProperty("socketTimeout", "2"); // seconds, for a database that does not answer at all
        config.addDataSourceProperty("logServerErrorDetail", "false"); // details quote the row
        config.setMetricRegistry(metrics);
        return new HikariDataSource(config);
    }

    @Bean(destroyMethod = "close")
    Producer<String, byte[]> kafka(@Value("${ingestion.kafka-servers}") String servers) {
        return kafkaProducer(servers);
    }

    static Producer<String, byte[]> kafkaProducer(String servers) {
        return new KafkaProducer<>(Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, servers, ProducerConfig.ACKS_CONFIG, "all", ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true, ProducerConfig.LINGER_MS_CONFIG, 0,
                ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5_000, ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 10_000, ProducerConfig.MAX_BLOCK_MS_CONFIG, 5_000), new StringSerializer(), new ByteArraySerializer());
    }

    @Bean
    OutboxRelay outboxRelay(HikariDataSource database, Producer<String, byte[]> kafka, MeterRegistry metrics) {
        return new OutboxRelay(database, kafka, metrics);
    }

    @Bean
    ServicePolicies servicePolicies(@Value("${platform.config-dir}") Path configs) {
        return ServicePolicies.load(configs);
    }

    @Bean(destroyMethod = "shutdown")
    ManagedChannel riskScoring(@Value("${ingestion.risk-scoring-target}") String target, ServicePolicies policies) {
        return GuardedCall.channel(target, RiskScoringServiceGrpc.getComputeScoreMethod(), policies);
    }

    @Bean(destroyMethod = "shutdown")
    ManagedChannel customerProfile(@Value("${ingestion.customer-profile-target}") String target, ServicePolicies policies) {
        return GuardedCall.channel(target, CustomerProfileServiceGrpc.getGetProfileMethod(), policies);
    }

    @Bean(destroyMethod = "shutdown")
    ExecutorService lookupExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    /** A missing or short key stops the start. */
    @Bean
    Protection protection(@Value("${ingestion.key-dir}") Path keys) {
        return new Protection(Keyring.read(keys.resolve("card.json")), Keyring.read(keys.resolve("person.json")));
    }

    @Bean
    GrpcServerLifecycle grpcServer(@Value("${grpc.port}") int port, @Value("${platform.config-dir}") Path configs, @Value("${ingestion.cell}") String cell, Protection protection, HikariDataSource database, ServicePolicies policies,
                                   ManagedChannel riskScoring, ManagedChannel customerProfile, ExecutorService lookupExecutor, MeterRegistry metrics) {
        var observer = new MicrometerSubmissionObserver(metrics);
        // The context carries the deadline of the caller into the lookups.
        SubmitTransaction useCase = new SubmitTransaction(new Validator(Cells.markets(configs, cell)), protection, new PostgresLedger(database, observer), new Lookups(customerProfile, policies, metrics),
                new ScoringClient(riskScoring, policies, metrics), observer, Context.currentContextExecutor(lookupExecutor), Clock.systemUTC());
        return new GrpcServerLifecycle(port, metrics, new IngestionGrpcService(useCase), new ClientInterceptor());
    }
}
