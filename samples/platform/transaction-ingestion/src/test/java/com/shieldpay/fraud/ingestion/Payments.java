package com.shieldpay.fraud.ingestion;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.card.Keyring;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.DecisionAction;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.MerchantRef;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.events.v1.RiskDecision;
import com.shieldpay.fraud.ingestion.application.Client;
import com.shieldpay.fraud.services.v1.PostalAddress;
import com.shieldpay.fraud.services.v1.SubmitTransactionRequest;
import com.shieldpay.fraud.services.v1.UpiPayload;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

/** Requests and keys for the tests. The card numbers are published test numbers. */
final class Payments {

    static final String CARD = "4111111111111111";
    static final String TOKEN = "4895370012003478";
    static final String PAR = "V0010013022298169667504231315";
    static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    static final Client ACQUIRER = new Client("acquirer-1", Set.of(Client.SUBMIT, Client.SEND_CARD_NUMBERS, Client.READ_SCORE), Set.of("IN", "DE"));
    static final Client TOKENS_ONLY = new Client("shop-1", Set.of(Client.SUBMIT), Set.of("IN"));

    private Payments() {}

    /** The first version is the current one. */
    static Keyring keys(int... versions) {
        Map<Integer, byte[]> keys = new java.util.HashMap<>();
        for (int v : versions) {
            byte[] key = new byte[32];
            Arrays.fill(key, (byte) v);
            keys.put(v, key);
        }
        return new Keyring(versions[0], keys);
    }

    /** A complete online order with every kind of personal value. */
    static SubmitTransactionRequest.Builder order(String reference) {
        return SubmitTransactionRequest.newBuilder().setChannelReference(reference).setPan(CARD).setAmount(Money.newBuilder().setAmountMinor(250_000).setCurrency("INR")).setChannel(Channel.CHANNEL_ECOMMERCE)
                .setMerchant(MerchantRef.newBuilder().setMerchantId("m-1").setName("Shop").setMcc("5732").setCountry("IN").setCity("Pune")).setTransactionTime(Timestamp.newBuilder().setSeconds(NOW.getEpochSecond())).setMarket("IN")
                .setDeviceFingerprintId("device-77-plain").setIpAddress("203.0.113.77").setUpi(UpiPayload.newBuilder().setPayerVpa("asha.plain@okbank").setPayeeVpa("shop.plain@okbank"))
                .setShippingAddress(PostalAddress.newBuilder().setLine1("12 Plainstreet").setLine2("Flat 4").setCity("Pune").setState("MH").setCountry("IN").setPostalCode("411001"));
    }

    static RiskDecision decision(EnrichedTransaction tx, DecisionAction action, int score) {
        return RiskDecision.newBuilder().setTransactionId(tx.getCore().getTransactionId()).setAction(action).setRiskScore(score).setDecidedAt(Timestamp.newBuilder().setSeconds(NOW.getEpochSecond() + 1).setNanos(123_456_789)).build(); // nanoseconds, as a Linux clock gives them
    }
}
