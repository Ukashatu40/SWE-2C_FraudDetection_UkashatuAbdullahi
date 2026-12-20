package com.shieldpay.fraud.ml;

import com.shieldpay.fraud.common.v1.Channel;
import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import com.shieldpay.fraud.features.Countries;
import com.shieldpay.fraud.features.Derived;
import com.shieldpay.fraud.features.FeatureRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Builds the model input of configs/ml/features.yaml. Training data is exported with this class too, so a model
 * never sees a feature that was calculated differently.
 */
public final class FeatureAssembler {

    public record Spec(String name, String group, String tier, List<String> needs, boolean watched) {}

    /**
     * {@code values} has one entry per feature. NaN means that the value does not exist, for example the time since
     * the previous transaction of a new card. {@code unavailable} lists features that exist but could not be read.
     */
    public record Input(float[] values, List<String> unavailable) {}

    private record Context(EnrichedTransaction tx, Map<String, Object> store, Countries countries) {}

    @FunctionalInterface
    private interface Resolver {
        Object value(Context c);
    }

    private static final Set<String> CASH_LIKE = Set.of("7995", "4829", "6051", "6050");
    private static final Set<String> ELECTRONICS = Set.of("5732", "5045", "5722");
    private static final Map<String, Resolver> RESOLVERS = new HashMap<>();

    static {
        RESOLVERS.put("amount_inr", c -> Derived.amount(c.tx));
        RESOLVERS.put("is_ecommerce", c -> c.tx.getCore().getChannel() == Channel.CHANNEL_ECOMMERCE);
        RESOLVERS.put("is_atm", c -> c.tx.getCore().getChannel() == Channel.CHANNEL_ATM);
        RESOLVERS.put("is_cash_like_mcc", c -> CASH_LIKE.contains(c.tx.getCore().getMerchant().getMcc()));
        RESOLVERS.put("is_electronics_mcc", c -> ELECTRONICS.contains(c.tx.getCore().getMerchant().getMcc()));
        RESOLVERS.put("local_hour", c -> (double) Derived.localTime(c.tx).getHour());
        RESOLVERS.put("is_weekend", c -> Derived.localTime(c.tx).getDayOfWeek().compareTo(DayOfWeek.SATURDAY) >= 0);
        RESOLVERS.put("is_international", c -> c.tx.getCard().getIsInternational());
        RESOLVERS.put("avg_amount_90d", c -> Derived.hasProfile(c.tx) ? c.tx.getProfile().getAvgAmount90DMinor() / 100.0 : null);
        RESOLVERS.put("stddev_amount_90d", c -> Derived.hasProfile(c.tx) ? c.tx.getProfile().getStddevAmount90DMinor() / 100.0 : null);
        RESOLVERS.put("card_age_days", c -> Derived.hasProfile(c.tx) ? (double) c.tx.getProfile().getCardAgeDays() : null);
        RESOLVERS.put("is_unusual_hour", c -> Derived.unusualHour(c.tx));
        RESOLVERS.put("km_from_home", c -> Derived.hasProfile(c.tx) ? c.countries.distanceKm(c.tx.getProfile().getHomeCountry(), c.tx.getCore().getMerchant().getCountry()) : null);
        RESOLVERS.put("km_from_previous", c -> Derived.kmFromPrevious(c.tx, c.store, c.countries));
        RESOLVERS.put("implied_speed_kmh", c -> Derived.impliedSpeedKmh(c.tx, c.store, c.countries));
        RESOLVERS.put("device_match_score", c -> Derived.hasDevice(c.tx) ? (double) c.tx.getDevice().getFingerprintMatchScore() : null);
        RESOLVERS.put("is_new_device", c -> Derived.hasDevice(c.tx) ? c.tx.getDevice().getIsNewDevice() : null);
        RESOLVERS.put("is_rooted", c -> Derived.hasDevice(c.tx) ? c.tx.getDevice().getIsRootedOrJailbroken() : null);
        RESOLVERS.put("is_anonymous_ip", c -> Derived.anonymousIp(c.tx));
        RESOLVERS.put("amount_zscore_90d", c -> Derived.amountZScore(c.tx));
        RESOLVERS.put("amount_ratio_90d", c -> Derived.amountRatio(c.tx));
    }

    private static final Set<String> FROM_DEVICE = Set.of("device_match_score", "is_new_device", "is_rooted");

    private final List<Spec> specs = new ArrayList<>();
    private final List<Resolver> resolvers = new ArrayList<>();
    private final Countries countries;

    private FeatureAssembler(JsonNode root, FeatureRegistry registry, Countries countries) {
        this.countries = countries;
        for (JsonNode f : root.get("features")) {
            String name = f.get("name").asString();
            String tier = f.get("tier").asString();
            List<String> needs = new ArrayList<>();
            f.path("needs").forEach(n -> needs.add(n.asString()));
            Resolver resolver = RESOLVERS.get(name);
            if (resolver == null) {
                needs.add(name);
                resolver = c -> c.store.get(name);
            }
            for (String need : needs) {
                if (registry.feature(need).isEmpty() && !registry.batchFeatures().contains(need)) {
                    throw new IllegalArgumentException("model feature " + name + " needs " + need + ", which is not registered");
                }
            }
            specs.add(new Spec(name, f.get("group").asString(), tier, List.copyOf(needs), f.path("drift").asBoolean(true)));
            resolvers.add(resolver);
        }
    }

    public static FeatureAssembler load(Path configs, FeatureRegistry registry, Countries countries) {
        try {
            return new FeatureAssembler(new YAMLMapper().readTree(Files.readString(configs.resolve("ml/features.yaml"))), registry, countries);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<String> names() {
        return specs.stream().map(Spec::name).toList();
    }

    /** The features that the drift monitor watches. */
    public Set<String> watched() {
        return specs.stream().filter(Spec::watched).map(Spec::name).collect(Collectors.toUnmodifiableSet());
    }

    /** What has to be read from feature-store. */
    public Set<String> storeFeatures() {
        return specs.stream().flatMap(s -> s.needs().stream()).collect(Collectors.toUnmodifiableSet());
    }

    public Input assemble(EnrichedTransaction tx, Map<String, Object> store, Set<String> unavailableInStore) {
        Context context = new Context(tx, store, countries);
        boolean profileLost = !Derived.hasProfile(tx);
        boolean deviceLost = tx.hasDevice() && !Derived.hasDevice(tx);
        float[] values = new float[specs.size()];
        List<String> unavailable = new ArrayList<>();
        for (int i = 0; i < values.length; i++) {
            Spec spec = specs.get(i);
            Object value = resolvers.get(i).value(context);
            values[i] = switch (value) {
                case null -> Float.NaN;
                case Boolean b -> b ? 1 : 0;
                case Number n -> n.floatValue();
                default -> throw new IllegalStateException(spec.name() + " is not a number");
            };
            if (value == null && (spec.needs().stream().anyMatch(unavailableInStore::contains) || profileLost && spec.tier().equals("profile") || deviceLost && FROM_DEVICE.contains(spec.name())
                    || spec.name().equals("amount_inr"))) {
                unavailable.add(spec.name());
            }
        }
        return new Input(values, unavailable);
    }
}
