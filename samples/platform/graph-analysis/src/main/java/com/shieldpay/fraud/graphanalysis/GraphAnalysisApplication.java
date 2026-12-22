package com.shieldpay.fraud.graphanalysis;

import com.shieldpay.fraud.events.v1.CaseEvent;
import com.shieldpay.fraud.events.v1.CustomerProfileUpdated;
import com.shieldpay.fraud.events.v1.EnrichedTransactionEvent;
import com.shieldpay.fraud.graph.GraphPolicy;
import com.shieldpay.fraud.graph.GraphScorer;
import com.shieldpay.fraud.graph.neo4j.Neo4jGraph;
import com.shieldpay.fraud.graph.neo4j.Neo4jMaintenance;
import com.shieldpay.fraud.graphanalysis.adapter.in.grpc.GraphAnalysisGrpcService;
import com.shieldpay.fraud.graphanalysis.adapter.in.kafka.GraphConsumer;
import com.shieldpay.fraud.graphanalysis.adapter.in.kafka.GraphConsumers;
import com.shieldpay.fraud.graphanalysis.adapter.in.schedule.UpkeepJob;
import com.shieldpay.fraud.graphanalysis.adapter.in.schedule.UpkeepSchedule;
import com.shieldpay.fraud.graphanalysis.adapter.out.archive.FileArchive;
import com.shieldpay.fraud.graphanalysis.adapter.out.metrics.MicrometerGraphObserver;
import com.shieldpay.fraud.graphanalysis.application.AnalyseRelationships;
import com.shieldpay.fraud.graphanalysis.application.FraudLabels;
import com.shieldpay.fraud.graphanalysis.application.GraphObserver;
import com.shieldpay.fraud.graphanalysis.application.GraphUpkeep;
import com.shieldpay.fraud.grpc.GrpcServerLifecycle;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Config;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.NotificationConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@SpringBootApplication
@EnableScheduling
public class GraphAnalysisApplication {

    private final AtomicReference<Optional<Instant>> asOf = new AtomicReference<>(Optional.empty());

    /** The profile upkeep runs one task of the graph upkeep and ends (a CronJob, Day 14); without it, the service. */
    public static final String UPKEEP = "upkeep";

    public static void main(String[] args) {
        ConfigurableApplicationContext context = SpringApplication.run(GraphAnalysisApplication.class, args);
        if (context.getEnvironment().matchesProfiles(UPKEEP)) {
            System.exit(SpringApplication.exit(context));
        }
    }

    @Bean
    GraphPolicy graphPolicy(@Value("${platform.config-dir}") Path configs) {
        return GraphPolicy.load(configs);
    }

    @Bean(destroyMethod = "close")
    Driver primary(@Value("${graph-analysis.neo4j-uri}") String uri, @Value("${graph-analysis.neo4j-user}") String user, @Value("${graph-analysis.neo4j-password}") String password, @Value("${graph-analysis.connections}") int connections) {
        return driver(uri, user, password, connections);
    }

    @Bean(destroyMethod = "close")
    Driver replica(@Value("${graph-analysis.neo4j-analytics-uri}") String uri, @Value("${graph-analysis.neo4j-user}") String user, @Value("${graph-analysis.neo4j-password}") String password) {
        return driver(uri, user, password, 2);
    }

    private static Driver driver(String uri, String user, String password, int connections) {
        // A request that gets no connection in time must fail, not wait: the caller has only 35 ms.
        return GraphDatabase.driver(uri, AuthTokens.basic(user, password), Config.builder().withMaxConnectionPoolSize(connections).withConnectionAcquisitionTimeout(2, TimeUnit.SECONDS)
                .withNotificationConfig(NotificationConfig.disableAllConfig()).build());
    }

    @Bean
    @Profile("!" + UPKEEP)
    Neo4jGraph graph(Driver primary, GraphPolicy policy, @Value("${platform.config-dir}") Path configs, @Value("${graph-analysis.read-timeout}") Duration timeout) {
        // Not a static field: a logger made before SpringApplication.run starts logback in plain text, and the agent writes into it.
        Logger log = LoggerFactory.getLogger(GraphAnalysisApplication.class);
        Neo4jGraph.awaitConnection(primary, Duration.ofSeconds(60), problem -> log.warn("Neo4j does not answer yet: {}", problem));
        Neo4jGraph.createSchema(primary, configs);
        Neo4jGraph graph = new Neo4jGraph(primary, policy, configs, timeout);
        graph.prepare(); // before the service reports that it is ready
        return graph;
    }

    @Bean
    GraphObserver graphObserver(MeterRegistry metrics) {
        return new MicrometerGraphObserver(metrics);
    }

    @Bean(destroyMethod = "shutdown")
    ExecutorService lookups() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    @Bean
    @Profile("!" + UPKEEP)
    GrpcServerLifecycle grpcServer(@Value("${grpc.port}") int port, Neo4jGraph graph, GraphPolicy policy, GraphObserver observer, ExecutorService lookups, MeterRegistry metrics) {
        AnalyseRelationships useCase = new AnalyseRelationships(graph, new GraphScorer(policy), observer, lookups);
        return new GrpcServerLifecycle(port, metrics, new GraphAnalysisGrpcService(useCase, asOf::get));
    }

    @Bean
    GraphUpkeep upkeep(Driver primary, Driver replica, GraphPolicy policy, GraphObserver observer, @Value("${platform.config-dir}") Path configs) {
        return new GraphUpkeep(new Neo4jMaintenance(primary, replica, policy, configs), policy, observer, Clock.systemUTC());
    }

    /** In the service on a laptop and in the smoke test; in a cluster the CronJobs run the upkeep (upkeep.in-service false). */
    @Bean
    @Profile("!" + UPKEEP)
    @ConditionalOnBooleanProperty(name = "graph-analysis.upkeep.in-service", matchIfMissing = true)
    UpkeepSchedule upkeepSchedule(GraphUpkeep upkeep, @Value("${graph-analysis.archive-dir}") Path archive) {
        return new UpkeepSchedule(upkeep, new FileArchive(archive));
    }

    @Bean
    @Profile(UPKEEP)
    UpkeepJob upkeepJob(GraphUpkeep upkeep, @Value("${graph-analysis.archive-dir}") Path archive, @Value("${graph-analysis.run-once}") String task) {
        FileArchive files = new FileArchive(archive);
        return new UpkeepJob(Map.of("communities", upkeep::refreshCommunities, "prune", () -> upkeep.prune(files)), task);
    }

    @Bean(destroyMethod = "close")
    @Profile("!" + UPKEEP)
    Producer<String, byte[]> deadLetters(@Value("${graph-analysis.kafka-servers}") String servers) {
        return new KafkaProducer<>(Map.of(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, servers, ProducerConfig.ACKS_CONFIG, "all"), new StringSerializer(), new ByteArraySerializer());
    }

    /** Topics and groups: configs/kafka/topics.yaml. */
    @Bean
    @Profile("!" + UPKEEP)
    GraphConsumers graphConsumers(@Value("${graph-analysis.kafka-servers}") String servers, GraphPolicy policy, Producer<String, byte[]> deadLetters, Neo4jGraph graph, GraphObserver observer) {
        Duration poll = Duration.ofMillis(policy.pollMillis());
        int batch = policy.updateBatch();
        return new GraphConsumers(List.of(
                new GraphConsumer<>(servers, "fraud.transactions.enriched", "graph-analysis.graph-updater", batch, poll, deadLetters, v -> EnrichedTransactionEvent.parseFrom(v).getTransaction(), graph::transactions, graph, observer),
                new GraphConsumer<>(servers, "fraud.profiles.updates", "graph-analysis.identity-updater", batch, poll, deadLetters, CustomerProfileUpdated::parseFrom, graph::identities, graph, observer),
                new GraphConsumer<>(servers, "fraud.cases.events", "graph-analysis.label-updater", batch, poll, deadLetters, v -> FraudLabels.of(CaseEvent.parseFrom(v)), graph::labels, graph, observer)));
    }

    /** Work that the decision path must not wait for. */
    @Bean
    @Profile("!" + UPKEEP)
    Object background(Neo4jGraph graph) {
        return new Object() {
            @Scheduled(fixedDelay = 1000)
            public void read() {
                asOf.set(graph.asOf());
            }

            @Scheduled(initialDelayString = "${graph-analysis.plan-interval}", fixedDelayString = "${graph-analysis.plan-interval}")
            public void plan() {
                graph.prepare();
            }
        };
    }
}
