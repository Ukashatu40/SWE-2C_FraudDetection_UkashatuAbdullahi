package com.shieldpay.fraud.graph.neo4j;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.exceptions.Neo4jException;

class AwaitConnectionTest {

    @Test
    void retriesUntilThePatienceEndsThenFails() {
        List<String> retries = new ArrayList<>();
        long begin = System.nanoTime();
        try (Driver nowhere = GraphDatabase.driver("bolt://127.0.0.1:1", AuthTokens.none())) {
            assertThatThrownBy(() -> Neo4jGraph.awaitConnection(nowhere, Duration.ofSeconds(2), retries::add)).isInstanceOf(Neo4jException.class);
        }
        assertThat(retries).hasSizeGreaterThanOrEqualTo(2);
        assertThat(Duration.ofNanos(System.nanoTime() - begin)).isGreaterThanOrEqualTo(Duration.ofSeconds(2));
    }
}
