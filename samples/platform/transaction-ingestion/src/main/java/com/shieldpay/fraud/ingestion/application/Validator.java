package com.shieldpay.fraud.ingestion.application;

import com.shieldpay.fraud.card.CardNumber;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.ingestion.application.Refused.Reason;
import com.shieldpay.fraud.services.v1.SubmitTransactionRequest;
import com.shieldpay.fraud.services.v1.SubmitTransactionRequest.CardCase;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

/**
 * What the service accepts. The gateway checks the same request against the OpenAPI document. It is checked here again,
 * because the gateway is another system with another configuration.
 */
public final class Validator {

    private static final Duration CLOCK_DIFFERENCE = Duration.ofMinutes(5);
    private static final long MAX_AMOUNT_MINOR = 100_000_000_000L; // 1 billion units, against overflow in sums
    private static final String COUNTRY = "[A-Z]{2}";

    private final Set<String> marketsOfCell;

    public Validator(Set<String> marketsOfCell) {
        this.marketsOfCell = Set.copyOf(marketsOfCell);
    }

    /** Returns the card, the only value that needs to be parsed. */
    public CardNumber check(SubmitTransactionRequest r, Client client, Instant now) {
        allowed(client.may(Client.SUBMIT), "the scope " + Client.SUBMIT + " is missing");
        allowed(r.getCardCase() != CardCase.PAN || client.may(Client.SEND_CARD_NUMBERS), "this client may only send network tokens");
        valid(r.getMarket().matches(COUNTRY), "market");
        allowed(client.markets().contains(r.getMarket()), "this client is not registered for the market");
        allowed(marketsOfCell.contains(r.getMarket()), "the market is handled in another region"); // data stays in its jurisdiction
        valid(r.getChannelReference().matches("[A-Za-z0-9._:-]{1,64}"), "channel_reference");
        valid(r.getAmount().getAmountMinor() > 0 && r.getAmount().getAmountMinor() <= MAX_AMOUNT_MINOR && r.getAmount().getCurrency().matches("[A-Z]{3}"), "amount");
        valid(r.getChannel() != Channel.CHANNEL_UNSPECIFIED && r.getChannel() != Channel.UNRECOGNIZED, "channel");
        valid(short64(r.getMerchant().getMerchantId()) && !r.getMerchant().getMerchantId().isBlank() && r.getMerchant().getName().length() <= 128 && r.getMerchant().getMcc().matches("[0-9]{4}")
                && r.getMerchant().getCountry().matches(COUNTRY) && short64(r.getMerchant().getCity()) && short64(r.getMerchant().getTerminalId()), "merchant");
        valid(r.hasTransactionTime() && Instant.ofEpochSecond(r.getTransactionTime().getSeconds()).isBefore(now.plus(CLOCK_DIFFERENCE)), "transaction_time");
        valid(r.getDeviceFingerprintId().length() <= 256, "device_fingerprint_id");
        valid(r.getIpAddress().length() <= 45, "ip_address");
        valid(r.getPaymentAccountReference().matches("|[A-Z0-9]{29}"), "payment_account_reference");
        valid(!r.hasUpi() || (r.getUpi().getPayerVpa().length() <= 255 && r.getUpi().getPayeeVpa().length() <= 255), "upi");
        var a = r.getShippingAddress();
        valid(!r.hasShippingAddress() || (a.getCountry().matches(COUNTRY) && a.getLine1().length() <= 200 && a.getLine2().length() <= 200 && short64(a.getCity()) && short64(a.getState()) && short64(a.getPostalCode())), "shipping_address");
        try {
            return CardNumber.of(r.getCardCase() == CardCase.PAN ? r.getPan() : r.getNetworkToken());
        } catch (IllegalArgumentException e) {
            throw new Refused(Reason.INVALID, "card is missing or not valid");
        }
    }

    private static boolean short64(String s) {
        return s.length() <= 64;
    }

    private static void valid(boolean ok, String field) {
        if (!ok) {
            throw new Refused(Reason.INVALID, field + " is missing or not valid");
        }
    }

    private static void allowed(boolean ok, String message) {
        if (!ok) {
            throw new Refused(Reason.NOT_ALLOWED, message);
        }
    }
}
