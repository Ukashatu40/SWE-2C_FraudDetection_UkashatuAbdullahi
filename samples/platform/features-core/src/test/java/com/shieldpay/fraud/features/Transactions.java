package com.shieldpay.fraud.features;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.IpEnrichment;
import com.shieldpay.fraud.common.v1.MerchantRef;
import com.shieldpay.fraud.common.v1.Money;
import com.shieldpay.fraud.common.v1.TransactionCore;

final class Transactions {

    static final long T0 = 1_797_900_000_000L;

    private Transactions() {}

    static EnrichedTransaction tx(String id, String card, long second, double inr, Channel channel, String merchant, String country) {
        long at = T0 + second * 1000;
        Timestamp time = Timestamp.newBuilder().setSeconds(at / 1000).build();
        return EnrichedTransaction.newBuilder()
                .setCore(TransactionCore.newBuilder().setTransactionId(id).setCardNumberHash(card).setChannel(channel).setReceivedAt(time).setTransactionTime(time)
                        .setDeviceFingerprintHash("dev-" + card)
                        .setMerchant(MerchantRef.newBuilder().setMerchantId(merchant).setCountry(country).setMcc("5411")))
                .setIp(IpEnrichment.newBuilder().setIpHash("ip-1"))
                .setBaseAmount(Money.newBuilder().setAmountMinor(Math.round(inr * 100)).setCurrency("INR"))
                .build();
    }
}
