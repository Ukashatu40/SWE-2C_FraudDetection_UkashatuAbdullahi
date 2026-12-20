package com.shieldpay.fraud.graphanalysis.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.CaseDisposition;
import com.shieldpay.fraud.events.v1.CaseEvent;
import com.shieldpay.fraud.events.v1.CaseEventType;
import com.shieldpay.fraud.events.v1.EntityRef;
import com.shieldpay.fraud.graph.GraphPolicy;
import com.shieldpay.fraud.graph.GraphReader;
import com.shieldpay.fraud.graph.GraphScorer;
import com.shieldpay.fraud.graph.GraphScorer.Findings;
import com.shieldpay.fraud.graph.GraphWriter.Labelled;
import com.shieldpay.fraud.graph.Neighbour;
import com.shieldpay.fraud.graph.Neighbour.Label;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class UseCaseTest {

    private static final GraphScorer SCORER = new GraphScorer(GraphPolicy.load(Path.of(System.getProperty("repo.root"), "configs")));

    private record FakeGraph(boolean lookupFails, boolean templatesFail) implements GraphReader {

        @Override
        public List<Neighbour> neighbours(EnrichedTransaction tx) {
            if (lookupFails) {
                throw new IllegalStateException("down");
            }
            return List.of(new Neighbour("Device", "d", "SHARED_DEVICE", true, false, Label.CONFIRMED, 1, 0, 0, 0, "", 0, 0));
        }

        @Override
        public List<Match> templates(EnrichedTransaction tx) {
            if (templatesFail) {
                throw new IllegalStateException("too slow");
            }
            return List.of(new Match("GT-04", 7));
        }

        @Override
        public Optional<Instant> asOf() {
            return Optional.empty();
        }
    }

    private static AnalyseRelationships useCase(GraphReader graph) {
        GraphObserver silent = new GraphObserver() {
            @Override public void analysed(Findings findings, boolean degraded) {}
            @Override public void updated(String topic, int events, Duration lag) {}
            @Override public void rejected(String topic) {}
            @Override public void refreshed(double modularity, int communities, int suspicious) {}
            @Override public void pruned(long edges) {}
            @Override public void repaired(int checked, int incomplete) {}
        };
        return new AnalyseRelationships(graph, SCORER, silent, Runnable::run);
    }

    @Test
    void bothReadsFormTheAnswer() {
        var r = useCase(new FakeGraph(false, false)).analyse(EnrichedTransaction.getDefaultInstance());
        assertThat(r.degraded()).isFalse();
        assertThat(r.findings().score()).isEqualTo(940);
    }

    @Test
    void withoutThePatternsTheAnswerIsMarkedAndWithoutTheLookupThereIsNone() {
        var r = useCase(new FakeGraph(false, true)).analyse(EnrichedTransaction.getDefaultInstance());
        assertThat(r.degraded()).isTrue();
        assertThat(r.findings().score()).isEqualTo(800);
        assertThatThrownBy(() -> useCase(new FakeGraph(true, false)).analyse(EnrichedTransaction.getDefaultInstance())).hasMessage("down");
    }

    @Test
    void aClosedCaseMarksTheFraudsterAndNotTheVictim() {
        CaseEvent closed = CaseEvent.newBuilder().setEventType(CaseEventType.CASE_EVENT_TYPE_RESOLVED).setDisposition(CaseDisposition.CASE_DISPOSITION_CONFIRMED_FRAUD).setCardNumberHash("victim")
                .addFraudEntities(EntityRef.newBuilder().setType("Device").setRefHash("thief")).build();
        assertThat(FraudLabels.of(closed)).extracting(Labelled::type, Labelled::ref, Labelled::label).containsExactly(org.assertj.core.groups.Tuple.tuple("Card", "victim", Label.COMPROMISED),
                org.assertj.core.groups.Tuple.tuple("Device", "thief", Label.CONFIRMED));
        assertThat(FraudLabels.of(closed.toBuilder().setDisposition(CaseDisposition.CASE_DISPOSITION_FALSE_POSITIVE).build())).isEmpty();
        assertThat(FraudLabels.of(closed.toBuilder().setEventType(CaseEventType.CASE_EVENT_TYPE_ASSIGNED).build())).isEmpty();
    }
}
