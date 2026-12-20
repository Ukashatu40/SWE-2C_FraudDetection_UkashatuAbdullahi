package com.shieldpay.fraud.rules;

import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EntryMode;
import com.shieldpay.fraud.common.v1.ProfileSummary;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Resolves every field of configs/rules/fields.yaml. Null means missing. */
final class Fields {

    private static final Map<String, Function<Facts, Object>> ALL = new HashMap<>();
    /** Issuing markets of ShieldPay (p.18), with a default for any other. */
    private static final Map<String, ZoneId> ZONES = Map.of("IN", ZoneId.of("Asia/Kolkata"), "SG", ZoneId.of("Asia/Singapore"), "AE", ZoneId.of("Asia/Dubai"));

    static {
        ALL.put("transaction.id", f -> text(f.tx.getCore().getTransactionId()));
        ALL.put("transaction.card", f -> text(f.tx.getCore().getCardNumberHash()));
        ALL.put("transaction.amount_inr", Fields::amount);
        ALL.put("transaction.channel", f -> f.tx.getCore().getChannel() == Channel.CHANNEL_UNSPECIFIED ? null : f.tx.getCore().getChannel().name().substring(8));
        ALL.put("transaction.entry_mode", f -> f.tx.getCore().getEntryMode() == EntryMode.ENTRY_MODE_UNSPECIFIED ? null : f.tx.getCore().getEntryMode().name().substring(11));
        ALL.put("transaction.market", f -> text(f.tx.getCore().getMarket()));
        ALL.put("transaction.mcc", f -> text(f.tx.getCore().getMerchant().getMcc()));
        ALL.put("transaction.merchant_id", f -> text(f.tx.getCore().getMerchant().getMerchantId()));
        ALL.put("transaction.merchant_country", f -> text(f.tx.getCore().getMerchant().getCountry()));
        ALL.put("transaction.terminal_id", f -> text(f.tx.getCore().getMerchant().getTerminalId()));
        ALL.put("transaction.is_card_on_file", f -> f.tx.getCore().getIsCardOnFile());
        ALL.put("transaction.is_upi_collect", f -> f.tx.getCore().hasUpi() ? f.tx.getCore().getUpi().getIsCollectRequest() : null);

        ALL.put("profile.home_country", f -> known(f) ? text(f.tx.getProfile().getHomeCountry()) : null);
        ALL.put("profile.risk_tier", f -> text(f.tx.getProfile().getRiskTier()));
        ALL.put("profile.card_age_days", f -> known(f) ? (double) f.tx.getProfile().getCardAgeDays() : null);

        ALL.put("device.is_new", f -> device(f) ? f.tx.getDevice().getIsNewDevice() : null);
        ALL.put("device.is_rooted", f -> device(f) ? f.tx.getDevice().getIsRootedOrJailbroken() : null);
        ALL.put("device.match_score", f -> device(f) ? (double) f.tx.getDevice().getFingerprintMatchScore() : null);
        ALL.put("device.browser", f -> device(f) ? text(f.tx.getDevice().getBrowser()) : null);
        ALL.put("device.fingerprint", f -> text(f.tx.getCore().getDeviceFingerprintHash()));
        ALL.put("ip.address", f -> text(f.tx.getIp().getIpHash()));
        ALL.put("ip.country", f -> text(f.tx.getIp().getCountry()));
        ALL.put("card.product_type", f -> text(f.tx.getCard().getProductType()));
        ALL.put("card.network", f -> text(f.tx.getCard().getNetwork()));
        ALL.put("card.is_international", f -> f.tx.hasCard() ? f.tx.getCard().getIsInternational() : null);

        ALL.put("derived.amount_zscore_90d", f -> {
            ProfileSummary p = f.tx.getProfile();
            Double amount = amount(f);
            return amount == null || !known(f) || p.getStddevAmount90DMinor() <= 0 ? null : (amount * 100 - p.getAvgAmount90DMinor()) / p.getStddevAmount90DMinor();
        });
        ALL.put("derived.amount_ratio_90d", f -> {
            Double amount = amount(f);
            return amount == null || !known(f) || f.tx.getProfile().getAvgAmount90DMinor() <= 0 ? null : amount * 100 / f.tx.getProfile().getAvgAmount90DMinor();
        });
        ALL.put("derived.local_hour", f -> (double) localHour(f));
        ALL.put("derived.is_unusual_hour", f -> !known(f) || f.tx.getProfile().getUsualHoursCount() == 0 ? null : !f.tx.getProfile().getUsualHoursList().contains(localHour(f)));
        ALL.put("derived.is_anonymous_ip", f -> f.tx.hasIp() ? f.tx.getIp().getIsVpn() || f.tx.getIp().getIsProxy() || f.tx.getIp().getIsTor() : null);
        ALL.put("derived.implied_speed_kmh", Fields::impliedSpeed);

        ALL.put("reference.merchant_country_risk", f -> {
            ReferenceData.Country c = f.reference.countries().get(f.tx.getCore().getMerchant().getCountry());
            return c == null ? null : (double) c.risk();
        });
        ALL.put("reference.card_status", f -> f.reference.cardStatus().getOrDefault(f.tx.getCore().getCardNumberHash(), "NONE"));
        ALL.put("reference.merchant_listed", f -> f.reference.merchants().contains(f.tx.getCore().getMerchant().getMerchantId()));
        ALL.put("reference.ip_listed", f -> f.tx.hasIp() ? f.reference.ips().contains(f.tx.getIp().getIpHash()) : null);

        for (String name : new String[] {"is_new_country", "is_new_mcc", "ecom_share_90d"}) {
            ALL.put("feature." + name, f -> f.features.get(name));
        }
    }

    private Fields() {}

    static Function<Facts, Object> get(String path) {
        Function<Facts, Object> resolver = ALL.get(path);
        if (resolver == null) {
            throw new IllegalArgumentException("unknown field " + path);
        }
        return resolver;
    }

    static Set<String> paths() {
        return ALL.keySet();
    }

    private static String text(String value) {
        return value.isEmpty() ? null : value;
    }

    private static boolean known(Facts f) {
        return f.tx.hasProfile() && !f.tx.getProfile().getIsDefaultProfile();
    }

    private static boolean device(Facts f) {
        return f.tx.hasDevice() && !f.tx.getDevice().getLookupSkipped();
    }

    private static Double amount(Facts f) {
        return f.tx.hasBaseAmount() ? f.tx.getBaseAmount().getAmountMinor() / 100.0 : null;
    }

    private static int localHour(Facts f) {
        ZoneId zone = ZONES.getOrDefault(f.tx.getCore().getMarket(), ZoneId.of("UTC"));
        return Instant.ofEpochSecond(f.tx.getCore().getTransactionTime().getSeconds()).atZone(zone).getHour();
    }

    /** Missing without an earlier card-present transaction: there is nothing to compare with. */
    private static Double impliedSpeed(Facts f) {
        Object country = f.features.get("prev_present_country");
        Object age = f.features.get("prev_present_age_s");
        if (country == null || age == null) {
            return null;
        }
        Double km = f.reference.distanceKm((String) country, f.tx.getCore().getMerchant().getCountry());
        return km == null ? null : km == 0 ? 0.0 : km / (Math.max((Double) age, 1) / 3600);
    }
}
