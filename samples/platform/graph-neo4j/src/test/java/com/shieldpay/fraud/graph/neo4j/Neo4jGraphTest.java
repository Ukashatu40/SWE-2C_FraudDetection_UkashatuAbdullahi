package com.shieldpay.fraud.graph.neo4j;

import static com.shieldpay.fraud.graph.neo4j.TestGraph.NOW;
import static com.shieldpay.fraud.graph.neo4j.TestGraph.batch;
import static com.shieldpay.fraud.graph.neo4j.TestGraph.identity;
import static com.shieldpay.fraud.graph.neo4j.TestGraph.payment;
import static com.shieldpay.fraud.graph.neo4j.TestGraph.transfer;
import static org.assertj.core.api.Assertions.assertThat;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.CustomerProfileUpdated;
import com.shieldpay.fraud.graph.CommunityRules;
import com.shieldpay.fraud.graph.GraphMaintenance.Edge;
import com.shieldpay.fraud.graph.GraphPolicy;
import com.shieldpay.fraud.graph.GraphReader.Match;
import com.shieldpay.fraud.graph.GraphWriter.Labelled;
import com.shieldpay.fraud.graph.Neighbour;
import com.shieldpay.fraud.graph.Neighbour.Label;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The Cypher files against a real database. */
class Neo4jGraphTest {

    private static final GraphPolicy POLICY = GraphPolicy.load(TestGraph.CONFIGS);
    private static TestGraph db;
    private static Neo4jGraph graph;
    private static Neo4jMaintenance maintenance;

    @BeforeAll
    static void start() {
        db = new TestGraph();
        graph = new Neo4jGraph(db.driver, POLICY, TestGraph.CONFIGS, Duration.ofSeconds(20));
        maintenance = new Neo4jMaintenance(db.driver, db.driver, POLICY, TestGraph.CONFIGS);
    }

    @AfterAll
    static void stop() {
        db.close();
    }

    @BeforeEach
    void clean() {
        db.clear();
    }

    private long offset;

    private void write(EnrichedTransaction... txs) {
        graph.transactions("tx-0", batch(offset, List.of(txs)));
        offset += txs.length;
    }

    private static Neighbour node(List<Neighbour> all, String ref) {
        return all.stream().filter(n -> n.ref().equals(ref)).findFirst().orElseThrow(() -> new AssertionError(ref + " is not in " + all));
    }

    private static void label(String type, String ref, Label label) {
        graph.labels("cases-" + type + ref, batch(0, List.of(List.of(new Labelled(type, ref, label, NOW)))));
    }

    @Test
    void theLookupSeesWhoElseUsesTheDeviceEvenForANewCard() {
        write(payment(1, "m1", "dev", "", NOW).build(), payment(2, "m1", "dev", "", NOW).build(), payment(3, "m1", "dev", "", NOW.minus(Duration.ofDays(30))).build());
        label("Card", "card-1", Label.COMPROMISED);
        label("Card", "card-2", Label.CONFIRMED);
        Neighbour device = node(graph.neighbours(payment(99, "m9", "dev", "", NOW.plusSeconds(5)).build()), "dev");
        assertThat(device).extracting(Neighbour::others, Neighbour::confirmedOthers, Neighbour::compromisedOthers, Neighbour::newOthers, Neighbour::isPublic).containsExactly(3, 1, 1, 2, false);
        assertThat(node(graph.neighbours(payment(1, "m1", "dev", "", NOW).build()), "dev").others()).as("the card does not count itself").isEqualTo(2);
    }

    @Test
    void publicPlacesAreNotFollowedAndDeliveriesDoNotMakeAHomePublic() {
        write(IntStream.range(0, 21).mapToObj(i -> payment(i, "m1", "d" + i, "locker", NOW).build()).toArray(EnrichedTransaction[]::new));
        write(IntStream.range(0, 40).mapToObj(i -> payment(50, "shop-" + i, "d50", "home-50", NOW).build()).toArray(EnrichedTransaction[]::new));
        label("PhysicalAddress", "locker", Label.CONFIRMED);
        assertThat(node(graph.neighbours(payment(99, "m1", "d99", "locker", NOW).build()), "locker")).extracting(Neighbour::isPublic, Neighbour::others).containsExactly(true, 0);
        assertThat(node(graph.neighbours(payment(99, "m1", "d99", "home-50", NOW).build()), "home-50")).extracting(Neighbour::isPublic, Neighbour::others).containsExactly(false, 1);
    }

    @Test
    void aBatchThatArrivesTwiceCountsOnceAndALateTransactionDoesNotOverwrite() {
        List<EnrichedTransaction> txs = List.of(payment(1, "m1", "dev", "", NOW).build(), payment(1, "m1", "dev", "", NOW.minusSeconds(600)).build());
        assertThat(graph.transactions("tx-0", batch(0, txs))).isEqualTo(2);
        assertThat(graph.transactions("tx-0", batch(0, txs))).isZero();
        assertThat(graph.transactions("tx-0", batch(1, List.of(txs.get(1), payment(2, "m1", "dev", "", NOW).build())))).as("half of it is new").isEqualTo(1);
        assertThat(graph.position("tx-0")).isEqualTo(3);
        assertThat(graph.asOf()).contains(NOW);
        assertThat(db.count("MATCH (:Card {card_hash: 'card-1'})-[t:TRANSACTED_WITH]->() RETURN t.transactions")).isEqualTo(2);
        assertThat(db.count("MATCH (:Card {card_hash: 'card-1'})-[t:TRANSACTED_WITH]->() RETURN t.timestamp.epochSeconds")).isEqualTo(NOW.getEpochSecond());
    }

    @Test
    void everyQueryOfADecisionIsPlannedInAdvance() {
        // The lookup, and the 11 sets of templates that device, address (only with a device), customer and payee allow.
        assertThat(graph.prepare()).isEqualTo(12);
    }

    @Test
    void aLabelThatArrivesBeforeThePaymentIsNotLost() {
        label("Device", "dev", Label.CONFIRMED);
        write(payment(1, "m1", "dev", "", NOW).build());
        assertThat(node(graph.neighbours(payment(2, "m1", "dev", "", NOW).build()), "dev")).extracting(Neighbour::label, Neighbour::others).containsExactly(Label.CONFIRMED, 1);
    }

    @Test
    void aFailedProfileLookupDoesNotConnectStrangers() {
        EnrichedTransaction.Builder tx = payment(1, "m1", "", "", NOW);
        tx.getProfileBuilder().setIsDefaultProfile(true);
        write(tx.build());
        assertThat(db.count("MATCH (n:Customer|Account) RETURN count(n)")).isZero();
    }

    @Test
    void contactDataIsReplacedByTheNewestList() {
        graph.identities("p-0", batch(0, List.of(identity(1, "old", "mail", "home", NOW))));
        write(payment(1, "m1", "dev", "gift", NOW).build());
        graph.identities("p-0", batch(1, List.of(identity(1, "new", "mail", "home", NOW))));
        List<Neighbour> all = graph.neighbours(payment(1, "m1", "", "", NOW).build());
        assertThat(all).extracting(Neighbour::ref).contains("new", "mail", "home", "gift", "dev").doesNotContain("old");
        assertThat(all).filteredOn(Neighbour::now).as("what this payment uses or the customer registered").extracting(Neighbour::ref).containsExactlyInAnyOrder("card-1", "cust-1", "new", "mail", "home");
        assertThat(graph.neighbours(payment(1, "m1", "dev", "", NOW).build())).filteredOn(n -> n.ref().equals("dev")).as("used now and before: one row").singleElement().extracting(Neighbour::now).isEqualTo(true);
    }

    @Test
    void triangulationNeedsStrangers() {
        // A family: one tablet, one home, two cards, two shops. The template of p.12 as written would match.
        graph.identities("p-0", batch(0, List.of(identity(1, "ph", "e1", "home", NOW), identity(2, "ph", "e2", "home", NOW))));
        write(payment(1, "m1", "tablet", "home", NOW).build());
        assertThat(graph.templates(payment(2, "m2", "tablet", "home", NOW).build())).isEmpty();
        write(payment(3, "m1", "thief", "drop", NOW).build());
        assertThat(graph.templates(payment(4, "m2", "thief", "drop", NOW).build())).containsExactly(new Match("GT-01", 1));
        assertThat(graph.templates(payment(4, "m1", "thief", "drop", NOW).build())).as("the same shop is no triangle").isEmpty();
    }

    @Test
    void newCustomersWithTheSameContactDataAreARing() {
        for (int n = 1; n <= 6; n++) {
            boolean family = n > 3; // the same data, but old accounts
            graph.identities("p-" + n, batch(0, List.of(identity(n, family ? "ph-f" : "ph-r", "e" + n, family ? "home-f" : "home-r", NOW))));
            EnrichedTransaction.Builder tx = payment(n, "m1", "", "", NOW);
            tx.getProfileBuilder().setCardAgeDays(family ? 2000 : 90);
            write(tx.build());
        }
        EnrichedTransaction.Builder ring = payment(1, "m1", "", "", NOW);
        assertThat(graph.templates(ring.build())).containsExactly(new Match("GT-02", 3));
        assertThat(graph.templates(payment(4, "m1", "", "", NOW).build())).isEmpty();
    }

    @Test
    void aMuleCollectsAndPassesOn() {
        for (int i = 0; i < 5; i++) {
            write(transfer("payer-" + i, "mule", NOW.minus(Duration.ofHours(2))), transfer("payer-" + i, "shop", NOW.minus(Duration.ofHours(2))));
        }
        assertThat(graph.templates(transfer("mule", "boss", NOW))).containsExactly(new Match("GT-03", 5));
        assertThat(graph.templates(transfer("payer-9", "shop", NOW))).as("a shop keeps the money").isEmpty();
        assertThat(graph.templates(transfer("mule", "boss", NOW.plus(Duration.ofDays(3))))).as("old payments do not count").isEmpty();
    }

    @Test
    void oneDeviceWithManyNewCardsIsAFarm() {
        write(IntStream.range(0, 5).mapToObj(i -> payment(i, "m1", "farm", "", NOW.minus(Duration.ofDays(i))).build()).toArray(EnrichedTransaction[]::new));
        assertThat(graph.templates(payment(9, "m1", "farm", "", NOW).build())).containsExactly(new Match("GT-04", 5));
        assertThat(graph.templates(payment(9, "m1", "farm", "", NOW.plus(Duration.ofDays(6))).build())).isEmpty();
    }

    @Test
    void theNightlyAnalysisFindsTheRingAndReplacesItsOldResult() {
        for (int n = 1; n <= 12; n++) {
            int group = (n - 1) / 4; // group 0 is new, the others are families
            graph.identities("p-" + n, batch(0, List.of(identity(n, "ph-" + group, "e" + n, "home-" + group, NOW))));
            EnrichedTransaction.Builder tx = payment(n, "m1", "", "", NOW);
            tx.getProfileBuilder().setCardAgeDays(group == 0 ? 90 : 2000);
            write(tx.build());
        }
        for (int run = 0; run < 2; run++) {
            var found = maintenance.communities(NOW);
            assertThat(found.list()).hasSize(3);
            maintenance.store(new CommunityRules(POLICY).rate(found).orElseThrow());
            assertThat(node(graph.neighbours(payment(1, "m1", "", "", NOW).build()), "card-1").communitySuspicion()).isEqualTo(0.8);
            assertThat(node(graph.neighbours(payment(5, "m1", "", "", NOW).build()), "card-5").communityId()).isEmpty();
        }
        assertThat(db.count("MATCH (n) WHERE n.centrality_rank = 1 RETURN count(n)")).isEqualTo(1);

        // The ring falls apart. No group is large enough any more, and the old suspicion must go.
        db.driver.executableQuery("MATCH (:Customer)-[r:REGISTERED_PHONE|SHARED_ADDRESS]->() DELETE r").execute();
        maintenance.store(new CommunityRules(POLICY).rate(maintenance.communities(NOW)).orElseThrow());
        assertThat(db.count("MATCH (n) WHERE n.community_id IS NOT NULL RETURN count(n)")).isZero();
        assertThat(db.count("CALL gds.graph.list() YIELD graphName RETURN count(*)")).as("nothing stays in memory").isZero();
    }

    @Test
    void oldEdgesAreArchivedAndRemovedButNotHomesAndKnownDevices() {
        var old = NOW.minus(Duration.ofDays(200));
        graph.identities("p-0", batch(0, List.of(identity(1, "ph", "e1", "home", old))));
        write(payment(1, "m1", "bad", "gift", old).build(), payment(2, "m1", "plain", "", old).build(), payment(1, "m2", "fresh", "", NOW).build());
        label("Device", "bad", Label.CONFIRMED);
        List<Edge> archive = new ArrayList<>();
        assertThat(maintenance.prune(NOW.minus(Duration.ofDays(180)), archive::addAll)).isEqualTo(6).isEqualTo(archive.size());
        assertThat(db.count("MATCH (:Card)-[r:SHARED_DEVICE]->() RETURN count(r)")).isEqualTo(1);
        assertThat(db.count("MATCH (:Customer)-[r:SHARED_ADDRESS]->(:PhysicalAddress {address_hash: 'home'}) RETURN count(r)")).isEqualTo(1);
        assertThat(db.count("MATCH (d:Device) WHERE d.device_fingerprint IN ['bad', 'plain'] RETURN count(d)")).as("only the labelled one stays").isEqualTo(1);
        assertThat(archive).anySatisfy(e -> assertThat(e.fromRef() + e.type() + e.toRef()).isEqualTo("card-1SHARED_DEVICEbad"));
    }

    @Test
    void reconciliationAddsWhatIsMissingAndCountsNothingTwice() {
        List<EnrichedTransaction> ledger = List.of(payment(1, "m1", "dev", "gift", NOW).build(), payment(2, "m2", "", "", NOW).build(), transfer("a", "b", NOW), payment(3, "m3", "dev", "", NOW).build());
        write(ledger.get(0), ledger.get(1), ledger.get(2));
        assertThat(maintenance.repair(ledger)).as("card 3 was never written").isEqualTo(1);
        db.driver.executableQuery("MATCH (:Card {card_hash: 'card-1'})-[r:SHARED_DEVICE]->() DELETE r").execute();
        assertThat(maintenance.repair(ledger)).isEqualTo(1);
        assertThat(maintenance.repair(ledger)).isZero();
        assertThat(db.count("MATCH ()-[t:TRANSACTED_WITH]->() RETURN sum(t.transactions)")).isEqualTo(4);
    }
}
