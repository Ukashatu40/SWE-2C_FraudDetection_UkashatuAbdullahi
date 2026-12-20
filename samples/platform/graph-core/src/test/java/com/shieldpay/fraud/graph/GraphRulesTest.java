package com.shieldpay.fraud.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shieldpay.fraud.graph.GraphMaintenance.Communities;
import com.shieldpay.fraud.graph.GraphMaintenance.Community;
import com.shieldpay.fraud.graph.GraphReader.Match;
import com.shieldpay.fraud.graph.GraphScorer.Findings;
import com.shieldpay.fraud.graph.Neighbour.Label;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.dataformat.yaml.YAMLMapper;

class GraphRulesTest {

    private static final Path CONFIGS = Path.of(System.getProperty("repo.root"), "configs");
    private static final GraphPolicy POLICY = GraphPolicy.load(CONFIGS);

    private final GraphScorer scorer = new GraphScorer(POLICY);
    private final CommunityRules rules = new CommunityRules(POLICY);

    private static Neighbour device(boolean isPublic, Label label, int confirmed, int compromised, int growth) {
        return new Neighbour("Device", "d", "SHARED_DEVICE", true, isPublic, label, 5, confirmed, compromised, growth, "", 0, 0);
    }

    private static Community community(int customers, int young, int confirmed, double conductance) {
        return new Community("c", List.of(), customers, customers, young, confirmed, confirmed, conductance);
    }

    @Test
    void nothingKnownIsNoRisk() {
        Findings f = scorer.score(List.of(device(false, Label.NONE, 0, 0, 0)), List.of());
        assertThat(f.score()).isZero();
        assertThat(f.hopsToFraud()).isEmpty();
        assertThat(f.relationships()).isEmpty();
    }

    @Test
    void theRiskFallsWithTheDistance() {
        Neighbour self = new Neighbour("Card", "c", Neighbour.SELF, true, false, Label.CONFIRMED, 0, 0, 0, 0, "", 0, 0);
        assertThat(scorer.score(List.of(self), List.of())).satisfies(f -> assertThat(f.hopsToFraud()).hasValue(0)).extracting(Findings::score).isEqualTo(950);
        assertThat(scorer.score(List.of(device(false, Label.CONFIRMED, 0, 0, 0)), List.of())).satisfies(f -> assertThat(f.hopsToFraud()).hasValue(1)).extracting(Findings::score).isEqualTo(800);
        assertThat(scorer.score(List.of(device(false, Label.NONE, 1, 0, 0)), List.of())).satisfies(f -> assertThat(f.hopsToFraud()).hasValue(2)).extracting(Findings::score).isEqualTo(600);
    }

    @Test
    void aLabelOnAPublicPlaceAccusesNobody() {
        assertThat(scorer.score(List.of(device(true, Label.CONFIRMED, 0, 0, 0)), List.of()).score()).isZero();
    }

    @Test
    void theVictimsOwnCardIsNoReasonForSuspicion() {
        Neighbour self = new Neighbour("Card", "c", Neighbour.SELF, true, false, Label.COMPROMISED, 0, 0, 0, 0, "", 0, 0);
        assertThat(scorer.score(List.of(self, device(false, Label.NONE, 0, 1, 0)), List.of()).score()).isZero();
        assertThat(scorer.score(List.of(device(false, Label.NONE, 0, 2, 0)), List.of())).as("a place with several victims is shown, not scored").satisfies(f -> assertThat(f.relationships()).hasSize(1)).extracting(Findings::score).isEqualTo(0);
    }

    @Test
    void theOwnerIsNotPunishedForWhatAThiefDidWithTheCard() {
        Neighbour left = new Neighbour("Device", "thief", "SHARED_DEVICE", false, false, Label.CONFIRMED, 3, 2, 0, 20, "", 0, 0);
        assertThat(scorer.score(List.of(left), List.of())).satisfies(f -> {
            assertThat(f.score()).isZero();
            assertThat(f.hopsToFraud()).isEmpty();
            assertThat(f.usedByFraudsterBefore()).isTrue();
        });
    }

    @Test
    void growthCountsFromTheEleventhConnection() {
        assertThat(scorer.score(List.of(device(false, Label.NONE, 0, 0, 10)), List.of()).score()).isZero();
        assertThat(scorer.score(List.of(device(false, Label.NONE, 0, 0, 11)), List.of()).score()).isEqualTo(300);
    }

    @Test
    void findingsAddUpAndNeverReachCertainty() {
        Findings f = scorer.score(List.of(device(false, Label.CONFIRMED, 3, 3, 20)), List.of(new Match("GT-01", 2), new Match("GT-04", 9)));
        assertThat(f.score()).isBetween(980, 999);
        assertThat(f.matches()).extracting(m -> m.getTemplateName()).containsExactly("Triangulation", "Device farm");
    }

    @Test
    void aGroupOfNewAccountsIsSuspiciousWithoutAnyLabel() {
        assertThat(rules.suspicion(community(5, 5, 0, 0))).isEqualTo(0.8);
        assertThat(rules.suspicion(community(5, 3, 0, 0))).isZero();
        assertThat(rules.suspicion(community(2, 2, 2, 0))).as("too small").isZero();
        assertThat(rules.suspicion(community(5, 5, 5, 0.2))).as("well connected to the rest").isZero();
        assertThat(rules.suspicion(community(10, 0, 4, 0))).isEqualTo(0.4);
    }

    @Test
    void aGraphWithoutClearGroupsKeepsTheOldResult() {
        assertThat(rules.rate(new Communities(0.29, List.of(community(5, 5, 0, 0))))).isEmpty();
        assertThat(rules.rate(new Communities(0.3, List.of(community(5, 5, 0, 0), community(5, 0, 0, 0)))).orElseThrow()).hasSize(1);
    }

    @Test
    void aPolicyWithAMistakeIsRefused() throws Exception {
        String yaml = Files.readString(CONFIGS.resolve("graph/policy.yaml"));
        assertThatThrownBy(() -> GraphPolicy.parse(new YAMLMapper().readTree(yaml.replace("hops: [0.95, 0.8, 0.6]", "hops: [0.5, 0.8, 0.6]")))).hasMessageContaining("distance");
        assertThatThrownBy(() -> GraphPolicy.parse(new YAMLMapper().readTree(yaml.replace("growth: 0.3", "growth: 1")))).hasMessageContaining("strength");
    }
}
