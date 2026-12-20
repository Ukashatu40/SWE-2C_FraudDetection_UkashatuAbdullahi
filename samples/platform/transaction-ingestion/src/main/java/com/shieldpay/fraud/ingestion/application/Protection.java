package com.shieldpay.fraud.ingestion.application;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.card.CardIdentity;
import com.shieldpay.fraud.card.CardNumber;
import com.shieldpay.fraud.card.Keyring;
import com.shieldpay.fraud.card.PersonalValues;
import com.shieldpay.fraud.common.v1.AddressRef;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.common.v1.UpiDetails;
import com.shieldpay.fraud.ingestion.application.Refused.Reason;
import com.shieldpay.fraud.services.v1.SubmitTransactionRequest;
import com.shieldpay.fraud.services.v1.SubmitTransactionRequest.CardCase;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The boundary of the card data (ADR-018). The request goes in with a card number, names and addresses. What comes out
 * has only keyed hashes and can be stored and sent on.
 */
public final class Protection {

    private final Keyring cardKeys;
    private final CardIdentity cards;
    private final PersonalValues persons;

    public Protection(Keyring cardKeys, Keyring personKeys) {
        this.cardKeys = cardKeys;
        this.cards = new CardIdentity(cardKeys);
        this.persons = new PersonalValues(personKeys);
    }

    public Ledger.Intake protect(SubmitTransactionRequest r, CardNumber card, Client client, Instant now) {
        boolean token = r.getCardCase() != CardCase.PAN;
        TransactionCore.Builder core = TransactionCore.newBuilder().setTransactionId(UUID.randomUUID().toString()).setChannelReference(r.getChannelReference()).setCardBin(card.bin()).setAmount(r.getAmount())
                .setChannel(r.getChannel()).setEntryMode(r.getEntryMode()).setMerchant(r.getMerchant()).setTransactionTime(r.getTransactionTime())
                .setReceivedAt(Timestamp.newBuilder().setSeconds(now.getEpochSecond()).setNanos(now.getNano())).setMarket(r.getMarket()).setIsCardOnFile(r.getIsCardOnFile());
        if (!token) {
            core.setCardLast4(card.lastFour()); // the last digits of a token are not those on the card
        }
        if (!r.getDeviceFingerprintId().isBlank()) {
            core.setDeviceFingerprintHash(persons.device(r.getDeviceFingerprintId()));
        }
        if (r.hasUpi()) {
            core.setUpi(UpiDetails.newBuilder().setPayerVpaHash(hashedVpa(r.getUpi().getPayerVpa())).setPayeeVpaHash(hashedVpa(r.getUpi().getPayeeVpa())).setIsCollectRequest(r.getUpi().getIsCollectRequest()));
        }
        if (r.hasShippingAddress()) {
            var a = r.getShippingAddress();
            core.setShippingAddress(AddressRef.newBuilder().setAddressHash(persons.address(a.getLine1(), a.getLine2(), a.getPostalCode(), a.getCountry())).setCity(a.getCity()).setState(a.getState())
                    .setCountry(a.getCountry()).setPostalCode(a.getPostalCode()));
        }
        Optional<String> accountReference = Optional.of(r.getPaymentAccountReference()).filter(s -> !s.isEmpty());
        return new Ledger.Intake(client.id(), contentHashes(r), core.build(), r.getIpAddress(), cards.candidates(card, token, accountReference));
    }

    public String ipHash(String address) {
        try {
            return persons.ip(address);
        } catch (IllegalArgumentException e) {
            throw new Refused(Reason.INVALID, "ip_address is missing or not valid");
        }
    }

    private String hashedVpa(String vpa) {
        return vpa.isBlank() ? "" : persons.vpa(vpa);
    }

    /** Keyed like the card: a plain digest of the request would let anyone find the card number by trying. */
    private List<String> contentHashes(SubmitTransactionRequest r) {
        return cardKeys.hashes("content", Base64.getEncoder().encodeToString(r.toByteArray()));
    }
}
