package com.shieldpay.fraud.graph;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Port for the nightly work. */
public interface GraphMaintenance {

    /** {@code members} are node ids of the database, valid for this run only. Empty when the community has neither new accounts nor known fraudsters. */
    record Community(String name, List<String> members, int customers, int accounts, int youngAccounts, int confirmedCustomers, int confirmed, double conductance) {}

    record Communities(double modularity, List<Community> list) {}

    record Rated(Community community, double suspicion) {}

    record Edge(String id, String fromType, String fromRef, String type, String toType, String toRef, Map<String, Object> properties) {}

    /** Reads from the replica. */
    Communities communities(Instant now);

    /** Replaces last night's communities and ranks on the primary. */
    void store(List<Rated> communities);

    /** Removes edges whose last event is older than {@code before}. The archive gets every batch first. */
    long prune(Instant before, Consumer<List<Edge>> archive);

    /** Adds whatever the graph is missing from these transactions. Returns how many were incomplete. */
    int repair(List<EnrichedTransaction> ledger);
}
