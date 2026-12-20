package com.shieldpay.fraud.graph;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.events.v1.CustomerProfileUpdated;
import java.time.Instant;
import java.util.List;

/** Port for changes. A batch and its position are stored in one transaction, so a repeated batch has no effect. */
public interface GraphWriter {

    /** The database is down or busy. The same call can succeed later. Any other exception means that the data is wrong. */
    final class Unavailable extends RuntimeException {
        public Unavailable(Throwable cause) {
            super(cause);
        }
    }

    /** One event at its position in a partition. */
    record At<T>(long offset, Instant eventTime, T value) {}

    /** {@code type} and {@code ref} name a node. */
    record Labelled(String type, String ref, Neighbour.Label label, Instant at) {}

    /** {@code source} is the topic and partition. Events before the saved position are skipped. Returns how many were new. */
    int transactions(String source, List<At<EnrichedTransaction>> batch);

    int identities(String source, List<At<CustomerProfileUpdated>> batch);

    int labels(String source, List<At<List<Labelled>>> batch);

    /** The offset that comes next for a source. 0 when nothing was read yet. */
    long position(String source);
}
