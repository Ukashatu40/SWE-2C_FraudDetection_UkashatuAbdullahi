package com.shieldpay.fraud.features;

import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import java.util.List;

/**
 * What a window remembers about one transaction. {@code at} is the platform's receive time in epoch milliseconds.
 * {@code amountMinor} is in paise, and null when the amount could not be converted to INR.
 */
public record WindowEntry(String id, long at, Long amountMinor, String merchant, String country, String card) {

    static final char SEPARATOR = '\u001f';

    public static WindowEntry of(EnrichedTransaction tx) {
        TransactionCore core = tx.getCore();
        long at = core.getReceivedAt().getSeconds() * 1000 + core.getReceivedAt().getNanos() / 1_000_000;
        return new WindowEntry(core.getTransactionId(), at, tx.hasBaseAmount() ? tx.getBaseAmount().getAmountMinor() : null,
                core.getMerchant().getMerchantId(), core.getMerchant().getCountry(), core.getCardNumberHash());
    }

    /** The same transaction always encodes to the same text, which makes recording it twice harmless. */
    public String encode() {
        for (String part : List.of(id, merchant, country, card)) {
            if (part.indexOf(SEPARATOR) >= 0) {
                throw new IllegalArgumentException("control character in a transaction field");
            }
        }
        return String.join(String.valueOf(SEPARATOR), id, amountMinor == null ? "" : amountMinor.toString(), merchant, country, card);
    }

    static String channelName(Channel channel) {
        return channel.name().substring("CHANNEL_".length());
    }
}
