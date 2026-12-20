package com.shieldpay.fraud.graphanalysis.application;

import com.shieldpay.fraud.events.v1.CaseDisposition;
import com.shieldpay.fraud.events.v1.CaseEvent;
import com.shieldpay.fraud.events.v1.CaseEventType;
import com.shieldpay.fraud.graph.GraphWriter.Labelled;
import com.shieldpay.fraud.graph.Neighbour.Label;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Which nodes a closed case marks. The card of a case is the card of the victim, unless the analyst listed it among the
 * things of the fraudster. Otherwise the family of every victim would look like a fraud ring.
 */
public final class FraudLabels {

    private FraudLabels() {}

    public static List<Labelled> of(CaseEvent event) {
        boolean closed = event.getEventType() == CaseEventType.CASE_EVENT_TYPE_RESOLVED || event.getEventType() == CaseEventType.CASE_EVENT_TYPE_CHARGEBACK_OUTCOME_RECEIVED;
        if (!closed || event.getDisposition() != CaseDisposition.CASE_DISPOSITION_CONFIRMED_FRAUD) {
            return List.of();
        }
        Instant at = Instant.ofEpochSecond(event.getHeader().getOccurredAt().getSeconds());
        List<Labelled> labels = new ArrayList<>();
        labels.add(new Labelled("Card", event.getCardNumberHash(), Label.COMPROMISED, at));
        event.getFraudEntitiesList().forEach(e -> labels.add(new Labelled(e.getType(), e.getRefHash(), Label.CONFIRMED, at)));
        return labels;
    }
}
