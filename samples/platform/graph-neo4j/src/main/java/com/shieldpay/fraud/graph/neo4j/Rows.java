package com.shieldpay.fraud.graph.neo4j;

import com.google.protobuf.Timestamp;
import com.shieldpay.fraud.common.v1.AddressRef;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.TransactionCore;
import com.shieldpay.fraud.events.v1.CustomerProfileUpdated;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Messages as parameters for Cypher. An empty field becomes null, so that no node is created for it. */
final class Rows {

    private Rows() {}

    static Map<String, Object> transaction(EnrichedTransaction tx) {
        TransactionCore core = tx.getCore();
        ZonedDateTime at = time(core.getReceivedAt());
        Map<String, Object> row = new HashMap<>();
        row.put("card", core.getCardNumberHash());
        row.put("card_created_at", tx.getProfile().getIsDefaultProfile() ? null : at.truncatedTo(ChronoUnit.DAYS).minusDays(tx.getProfile().getCardAgeDays()));
        row.put("bin", text(core.getCardBin()));
        row.put("issuer", text(tx.getCard().getIssuer()));
        row.put("product", text(tx.getCard().getProductType()));
        row.put("merchant", core.getMerchant().getMerchantId());
        row.put("merchant_name", text(core.getMerchant().getName()));
        row.put("mcc", text(core.getMerchant().getMcc()));
        row.put("at", at);
        row.put("amount", tx.hasBaseAmount() ? tx.getBaseAmount().getAmountMinor() / 100.0 : null);
        row.put("channel", core.getChannel().name().replace("CHANNEL_", ""));
        row.put("device", text(core.getDeviceFingerprintHash()));
        row.put("os", text(tx.getDevice().getOs()));
        row.put("browser", text(tx.getDevice().getBrowser()));
        row.put("ip", text(tx.getIp().getIpHash()));
        row.put("ip_country", text(tx.getIp().getCountry()));
        row.put("ip_city", text(tx.getIp().getCity()));
        row.put("is_vpn", tx.getIp().getIsVpn());
        row.put("is_proxy", tx.getIp().getIsProxy());
        row.put("is_tor", tx.getIp().getIsTor());
        AddressRef address = core.getShippingAddress();
        row.put("address", text(address.getAddressHash()));
        row.put("city", text(address.getCity()));
        row.put("state", text(address.getState()));
        row.put("address_country", text(address.getCountry()));
        row.put("zip", text(address.getPostalCode()));
        // The default profile of a failed lookup has no customer. One shared "unknown" customer would connect strangers.
        boolean known = !tx.getProfile().getIsDefaultProfile() && !tx.getProfile().getCustomerHash().isEmpty() && !tx.getProfile().getAccountHash().isEmpty();
        row.put("customer", known ? tx.getProfile().getCustomerHash() : null);
        row.put("account", known ? tx.getProfile().getAccountHash() : null);
        row.put("risk_tier", text(tx.getProfile().getRiskTier()));
        row.put("payer", text(core.getUpi().getPayerVpaHash()));
        row.put("payee", text(core.getUpi().getPayeeVpaHash()));
        return row;
    }

    static Map<String, Object> identity(CustomerProfileUpdated event) {
        var c = event.getContacts();
        List<Map<String, Object>> phones = c.getPhonesList().stream().map(p -> Map.<String, Object>of("ref", p.getPhoneHash(), "carrier", p.getCarrier(), "country", p.getCountry())).toList();
        List<Map<String, Object>> emails = c.getEmailsList().stream().map(e -> Map.<String, Object>of("ref", e.getEmailHash(), "domain", e.getDomain(), "disposable", e.getDisposable())).toList();
        List<Map<String, Object>> addresses = c.getHomeAddressesList().stream().map(a -> Map.<String, Object>of("ref", a.getAddressHash(), "city", a.getCity(), "state", a.getState(), "country", a.getCountry(), "zip", a.getPostalCode())).toList();
        return Map.of("customer", event.getCustomerHash(), "at", time(event.getHeader().getOccurredAt()), "phones", phones, "emails", emails, "addresses", addresses);
    }

    static ZonedDateTime time(Instant i) {
        return i.atZone(ZoneOffset.UTC);
    }

    static ZonedDateTime time(Timestamp t) {
        return time(Instant.ofEpochSecond(t.getSeconds(), t.getNanos()));
    }

    static String text(String s) {
        return s.isEmpty() ? null : s;
    }
}
