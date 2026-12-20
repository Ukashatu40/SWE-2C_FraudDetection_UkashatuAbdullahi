package com.shieldpay.fraud.features;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.common.v1.ProfileSummary;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

/**
 * Values calculated from a transaction. Rules and models both use this class, so "unusual hour" means the same in both.
 * Null means missing.
 */
public final class Derived {

    /** Issuing markets of ShieldPay (p.18). */
    private static final Map<String, ZoneId> ZONES = Map.of("IN", ZoneId.of("Asia/Kolkata"), "SG", ZoneId.of("Asia/Singapore"), "AE", ZoneId.of("Asia/Dubai"));

    private Derived() {}

    public static boolean hasProfile(EnrichedTransaction tx) {
        return tx.hasProfile() && !tx.getProfile().getIsDefaultProfile();
    }

    public static boolean hasDevice(EnrichedTransaction tx) {
        return tx.hasDevice() && !tx.getDevice().getLookupSkipped();
    }

    /** In rupees. */
    public static Double amount(EnrichedTransaction tx) {
        return tx.hasBaseAmount() ? tx.getBaseAmount().getAmountMinor() / 100.0 : null;
    }

    public static Double amountZScore(EnrichedTransaction tx) {
        ProfileSummary p = tx.getProfile();
        return !tx.hasBaseAmount() || !hasProfile(tx) || p.getStddevAmount90DMinor() <= 0 ? null
                : (double) (tx.getBaseAmount().getAmountMinor() - p.getAvgAmount90DMinor()) / p.getStddevAmount90DMinor();
    }

    public static Double amountRatio(EnrichedTransaction tx) {
        return !tx.hasBaseAmount() || !hasProfile(tx) || tx.getProfile().getAvgAmount90DMinor() <= 0 ? null
                : (double) tx.getBaseAmount().getAmountMinor() / tx.getProfile().getAvgAmount90DMinor();
    }

    public static ZonedDateTime localTime(EnrichedTransaction tx) {
        return Instant.ofEpochSecond(tx.getCore().getTransactionTime().getSeconds()).atZone(ZONES.getOrDefault(tx.getCore().getMarket(), ZoneId.of("UTC")));
    }

    public static Boolean unusualHour(EnrichedTransaction tx) {
        return !hasProfile(tx) || tx.getProfile().getUsualHoursCount() == 0 ? null : !tx.getProfile().getUsualHoursList().contains(localTime(tx).getHour());
    }

    public static Boolean anonymousIp(EnrichedTransaction tx) {
        return tx.hasIp() ? tx.getIp().getIsVpn() || tx.getIp().getIsProxy() || tx.getIp().getIsTor() : null;
    }

    /** Distance to the previous card-present transaction, or null when there is none to compare with. */
    public static Double kmFromPrevious(EnrichedTransaction tx, Map<String, Object> features, Countries countries) {
        Object previous = features.get("prev_present_country");
        return previous == null ? null : countries.distanceKm((String) previous, tx.getCore().getMerchant().getCountry());
    }

    public static Double impliedSpeedKmh(EnrichedTransaction tx, Map<String, Object> features, Countries countries) {
        Double km = kmFromPrevious(tx, features, countries);
        Object age = features.get("prev_present_age_s");
        return km == null || age == null ? null : km == 0 ? 0.0 : km / (Math.max((Double) age, 1) / 3600);
    }
}
